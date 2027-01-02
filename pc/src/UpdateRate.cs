using System;
using System.Collections.Generic;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// Measures how often a controller that isn't Padoru's sends something new while a stick moves. Windows counts those updates,
    /// so none are missed between two looks. When a button was touched is something that such a controller doesn't tell.
    /// Safe to call from any thread.
    /// </summary>
    sealed class UpdateRate
    {
        /// <summary>The test is over after this many parts of <see cref="PartMs"/> with the stick moving.</summary>
        public const int Parts = Latency.Presses;
        const double PartMs = 250, RestMs = 100, SlowMs = 12, FastMs = 6;

        /// <summary>No controller sends this many at once, so another one has the place.</summary>
        const uint MaxStep = 2000;

        readonly object gate = new object();
        readonly List<double> times = new List<double>();
        uint? last;
        double changedMs;
        uint first; // With the next one, where this part began.
        double? startMs; // Null while the stick rests.

        /// <summary>The usual time between two updates in each part so far, in milliseconds.</summary>
        public double[] Times { get { lock (gate) return times.ToArray(); } }

        public bool IsDone { get { lock (gate) return times.Count >= Parts; } }

        /// <summary>Only once there's a part.</summary>
        public double PerSecond { get { return 1000 / Latency.Middle(Times); } }

        /// <param name="number">How many updates Windows has counted, or null if the controller is gone.</param>
        /// <param name="now">Milliseconds since any fixed point.</param>
        public void Look(uint? number, double now)
        {
            lock (gate)
            {
                if (times.Count >= Parts) return;
                uint? before = last;
                last = number;
                if (number == null || before == null || unchecked(number.Value - before.Value) > MaxStep)
                {
                    startMs = null;
                    return;
                }
                if (number == before)
                {
                    if (now - changedMs >= RestMs) startMs = null;
                    return;
                }
                changedMs = now;
                if (startMs != null && now - startMs.Value < PartMs) return;
                if (startMs != null) times.Add((now - startMs.Value) / unchecked(number.Value - first));
                startMs = now;
                first = number.Value;
            }
        }

        /// <summary>What the result means, and what the user can do about it.</summary>
        public static string Advice(double ms)
        {
            return ms >= SlowMs ? "That's slow, so use the controller's cable or its own USB receiver if it has one. Both are usually faster than Bluetooth."
                : ms >= FastMs ? "That's fine for most games. Some controllers send more often with a cable, or after changing it in their own app."
                : "That's too short to notice.";
        }
    }

    /// <summary>Looks at one controller for an <see cref="UpdateRate"/>, on its own thread, as the window is too slow for that.</summary>
    sealed class UpdateRateReader
    {
        Thread thread;
        volatile UpdateRate test;

        /// <summary>The place of the controller that's tested, or 0.</summary>
        public int Place { get; private set; }

        /// <summary>The test that runs or ended last. Null if there's none.</summary>
        public UpdateRate Test { get { return test; } }

        public void Start(int place)
        {
            Place = place;
            var current = test = new UpdateRate();
            thread = new Thread(() => Read(place, current)) { IsBackground = true, Priority = ThreadPriority.AboveNormal }; // It hardly does anything.
            thread.Start();
        }

        public void Stop()
        {
            Place = 0;
            test = null;
        }

        void Read(int place, UpdateRate current)
        {
            var clock = System.Diagnostics.Stopwatch.StartNew();
            Precision.Begin();
            try
            {
                while (test == current && !current.IsDone)
                {
                    current.Look(Controllers.UpdatesOf(place), clock.Elapsed.TotalMilliseconds);
                    Thread.Sleep(1);
                }
            }
            finally { Precision.End(); }
        }
    }
}
