using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Threading;

namespace Padoru
{
    /// <summary>
    /// Reads the real controllers on its own thread, as a slow one would otherwise stop the window, and asks for a drawing each
    /// time. Never asks again before the last one was drawn, so clicks don't have to wait.
    /// </summary>
    sealed class LiveReader : IDisposable
    {
        const int FastMs = 8, SlowMs = 33, IdleMs = 100, LateMs = 150, AgainMs = 10000;

        readonly ManualResetEvent over = new ManualResetEvent(false);
        readonly Thread thread;
        readonly Dispatcher dispatcher;
        readonly Action<byte[][]> draw;
        volatile int[] places = new int[0];
        volatile bool isOn, isSlow;
        volatile byte[][] latest = new byte[Players.Max][];
        readonly Stopwatch clock = Stopwatch.StartNew();
        int isWaiting;
        long askedMs, saidMs = -AgainMs, startedMs, longestMs; // What the window did last. The last two are only used by its thread.
        string longest = "";
        int jobs;

        /// <param name="draw">Called with what games see of each real controller, by place, or null for the others.</param>
        public LiveReader(Dispatcher dispatcher, Action<byte[][]> draw)
        {
            this.dispatcher = dispatcher;
            this.draw = draw;
            dispatcher.Hooks.OperationStarted += (sender, e) => startedMs = clock.ElapsedMilliseconds;
            dispatcher.Hooks.OperationCompleted += (sender, e) =>
            {
                jobs++;
                long took = clock.ElapsedMilliseconds - startedMs;
                if (took <= longestMs) return;
                longestMs = took;
                longest = NameOf(e.Operation);
            };
            thread = new Thread(Read) { IsBackground = true, Priority = ThreadPriority.AboveNormal }; // It hardly does anything.
            thread.Start();
        }

        /// <param name="real">The places of the controllers that aren't Padoru's.</param>
        /// <param name="slowly">While a game needs the processor more.</param>
        public void Follow(bool isNeeded, IEnumerable<int> real, bool slowly)
        {
            places = real.ToArray();
            isSlow = slowly;
            isOn = isNeeded;
        }

        void Read()
        {
            bool isPrecise = false;
            while (!over.WaitOne(!isOn ? IdleMs : isSlow ? SlowMs : FastMs))
            {
                // Otherwise Windows only looks at the time every 16 ms. That costs a little power, so only while it's seen.
                if (isPrecise != (isOn && !isSlow)) Precise(isPrecise = !isPrecise);
                if (!isOn) continue;
                var now = new byte[Players.Max][];
                foreach (int place in places)
                {
                    long before = clock.ElapsedMilliseconds;
                    now[place - 1] = Controllers.Look(place);
                    Say("Controller " + place + " took {0} ms to say what's pressed.", clock.ElapsedMilliseconds - before);
                }
                latest = now;
                if (Interlocked.Exchange(ref isWaiting, 1) != 0) continue;
                Interlocked.Exchange(ref askedMs, clock.ElapsedMilliseconds);
                dispatcher.BeginInvoke(DispatcherPriority.Input, new Action(Draw));
            }
            if (isPrecise) Precise(false);
        }

        void Draw()
        {
            long late = clock.ElapsedMilliseconds - Interlocked.Read(ref askedMs);
            if (late >= LateMs) Say("The window was busy for {0} ms, so the picture of the controller was late. It did " + jobs + " things, the longest took " + longestMs + " ms: " + longest + ".", late);
            jobs = 0;
            longestMs = 0;
            Interlocked.Exchange(ref isWaiting, 0);
            if (isOn) draw(latest);
        }

        /// <summary>Windows doesn't tell this officially, so it can be missing.</summary>
        static string NameOf(DispatcherOperation job)
        {
            PropertyInfo name = typeof(DispatcherOperation).GetProperty("Name", BindingFlags.NonPublic | BindingFlags.Instance);
            return (name == null ? null : name.GetValue(job, null) as string) ?? job.Priority.ToString();
        }

        /// <summary>For the log, if something took too long, but not all the time.</summary>
        void Say(string what, long ms)
        {
            if (ms < LateMs || clock.ElapsedMilliseconds - Interlocked.Read(ref saidMs) < AgainMs) return;
            Interlocked.Exchange(ref saidMs, clock.ElapsedMilliseconds);
            Log.Write(string.Format(what, ms));
        }

        static void Precise(bool isPrecise)
        {
            if (isPrecise) timeBeginPeriod(1);
            else timeEndPeriod(1);
        }

        public void Dispose()
        {
            isOn = false;
            over.Set();
        }

        [DllImport("winmm.dll")]
        static extern int timeBeginPeriod(int ms);
        [DllImport("winmm.dll")]
        static extern int timeEndPeriod(int ms);
    }
}
