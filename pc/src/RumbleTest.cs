using System;
using System.Diagnostics;
using System.Threading;

namespace Padoru
{
    /// <summary>A game can only say how strongly each of the two motors runs. Everything else is a change over time, such as the last one.</summary>
    enum RumbleKind { Heavy, Light, Both, Pulses }

    /// <summary>Lets a controller rumble for a moment, for the window. On its own thread, as a real controller can be slow to take it.</summary>
    sealed class RumbleTest : IDisposable
    {
        const int LengthMs = 1000, BeatMs = 100, LookMs = 10, EndMs = 500;

        sealed class Order
        {
            public int Place;
            public RumbleKind Kind;
        }

        readonly Action<int, Motors> set;
        readonly AutoResetEvent changed = new AutoResetEvent(false);
        readonly Thread thread;
        volatile Order order;
        volatile bool isOver;

        /// <param name="set">Does it as a game would, for the controller at this place.</param>
        public RumbleTest(Action<int, Motors> set)
        {
            this.set = set;
            thread = new Thread(Run) { IsBackground = true, Name = "Rumble test" };
            thread.Start();
        }

        /// <summary>What the motors do this long after the start.</summary>
        public static Motors At(RumbleKind kind, long ms)
        {
            if (ms >= LengthMs || kind == RumbleKind.Pulses && ms / BeatMs % 2 == 1) return new Motors();
            return new Motors(kind == RumbleKind.Light ? (byte)0 : (byte)255, kind == RumbleKind.Heavy ? (byte)0 : (byte)255);
        }

        /// <summary>Ends the one before, if it's still going on.</summary>
        public void Start(int place, RumbleKind kind) { Change(new Order { Place = place, Kind = kind }); }

        public void Stop() { if (order != null) Change(null); }

        void Change(Order next)
        {
            order = next;
            changed.Set();
        }

        void Run()
        {
            Order last = null;
            while (!isOver)
            {
                Order now = order;
                if (now == null || now == last) changed.WaitOne();
                else Play(last = now);
            }
        }

        void Play(Order now)
        {
            Stopwatch time = Stopwatch.StartNew();
            var said = new Motors();
            while (order == now && time.ElapsedMilliseconds < LengthMs)
            {
                Motors motors = At(now.Kind, time.ElapsedMilliseconds);
                if (motors.Large != said.Large || motors.Small != said.Small) set(now.Place, said = motors);
                changed.WaitOne(LookMs);
            }
            set(now.Place, new Motors());
        }

        public void Dispose()
        {
            isOver = true;
            Change(null);
            thread.Join(EndMs);
        }
    }
}
