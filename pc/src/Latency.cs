using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>How long one press took, in milliseconds: until the phone sent it, on its way here, and until the game's controller had it.</summary>
    struct PressTime
    {
        public double Phone, Way, Pc;

        public double Total { get { return Phone + Way + Pc; } }
    }

    /// <summary>
    /// Times a number of presses on one phone. Each time one arrives, the connection's thread asks the phone, which answers at once
    /// how long ago it was touched. The way back counts as half of the way there and back. Asking more than once and keeping the
    /// quickest answer leaves the least room for error. Safe to call from any thread.
    /// </summary>
    sealed class Latency
    {
        public const int Presses = 20;
        const int Questions = 3, SilentMs = 1000, LostMs = 200;

        readonly Func<double> clock;
        readonly object gate = new object();
        readonly List<PressTime> times = new List<PressTime>();
        string connection; // Null if there's no test.
        byte[] last; // The phone's last report as an Xbox one, or null.
        byte number;
        double askedMs;
        bool isWaiting, isAnswered; // For an answer now, and whether one ever had what's needed.
        double? unansweredMs; // Since when the first press waits for one.

        // The press that's asked about.
        double heardMs, deliveredMs, quickestMs;
        int asks;
        bool isOpen, isTimed, isOutdated; // Whether there is one, it's in the list, and the question on its way is about the one before.

        /// <param name="clock">Milliseconds since any fixed point.</param>
        public Latency(Func<double> clock) { this.clock = clock; }

        /// <summary>The phone's connection that's tested, or null.</summary>
        public string Connection { get { lock (gate) return connection; } }

        public bool IsDone { get { lock (gate) return times.Count >= Presses; } }

        /// <summary>Whether the phone can't say when something was touched. Versions before 1.5 can't.</summary>
        public bool IsUnanswered { get { lock (gate) return !isAnswered && unansweredMs != null && clock() - unansweredMs.Value >= SilentMs; } }

        /// <summary>The presses so far, the first one first. The last one can still change a little.</summary>
        public PressTime[] Times { get { lock (gate) return times.ToArray(); } }

        public static double Middle(IEnumerable<double> of)
        {
            double[] sorted = of.OrderBy(t => t).ToArray();
            return (sorted[(sorted.Length - 1) / 2] + sorted[sorted.Length / 2]) / 2;
        }

        public void Start(string connection)
        {
            lock (gate)
            {
                this.connection = connection;
                times.Clear();
                last = null;
                unansweredMs = null;
                isWaiting = isAnswered = isOpen = false;
            }
        }

        public void Stop() { Start(null); }

        /// <summary>Whether to ask the phone on this connection now.</summary>
        public bool IsDue(string which)
        {
            lock (gate) return Is(which) && isOpen && asks < Questions && (!isWaiting || clock() - askedMs >= (HasNumbers ? LostMs : SilentMs));
        }

        /// <summary>Call this right before asking. Returns the question's number.</summary>
        public byte Asked(string which)
        {
            lock (gate)
            {
                if (!Is(which)) return 0;
                askedMs = clock();
                isWaiting = true;
                isOutdated = false;
                asks++;
                return ++number;
            }
        }

        /// <param name="answered">The question's number, or null over Bluetooth, where there's no room for it.</param>
        /// <param name="low">With the next one, what PressTimes.kt on the phone says.</param>
        public void Answered(string which, byte? answered, byte low, byte high)
        {
            lock (gate)
            {
                if (!Is(which) || !isWaiting || answered != null && answered != number) return;
                isWaiting = false;
                int both = low | high << 8;
                if (both == 0 || isOutdated || !isOpen) return;
                isAnswered = true;
                double wait = (both & 31) / 2.0, ago = (both >> 5) / 4.0, thereAndBack = clock() - askedMs;
                if (isTimed && thereAndBack >= quickestMs) return;
                quickestMs = thereAndBack;
                double arrived = ago + thereAndBack / 2 - (clock() - heardMs);
                var time = new PressTime { Phone = wait, Way = Math.Max(0, arrived - wait), Pc = deliveredMs - heardMs };
                if (isTimed) times[times.Count - 1] = time;
                else times.Add(time);
                isTimed = true;
            }
        }

        /// <param name="report">As the phone sent it. Null if it went quiet.</param>
        public void Heard(string which, byte[] report)
        {
            lock (gate)
            {
                if (!Is(which)) return;
                byte[] before = last;
                last = report == null ? null : XboxReport.FromPhone(report);
                if (before == null || last == null || !XboxReport.IsPress(before, last)) return;
                isOpen = times.Count < Presses;
                if (HasNumbers) isWaiting = false; // A late answer about the press before shows by its number.
                isOutdated = isWaiting;
                isTimed = false;
                asks = 0;
                heardMs = deliveredMs = clock();
                if (unansweredMs == null) unansweredMs = heardMs;
            }
        }

        /// <summary>Call this once the game's controller has what was heard last.</summary>
        public void Delivered(string which)
        {
            lock (gate) if (Is(which) && isOpen && deliveredMs == heardMs) deliveredMs = clock();
        }

        /// <summary>Whether answers say which question they're for. Without that, one that comes late looks quick, so it waits longer.</summary>
        bool HasNumbers { get { return !connection.StartsWith(Wired.BluetoothPrefix); } }

        bool Is(string which) { return which != null && which == connection; }
    }

    /// <summary>What the results mean, and what the user can do about them.</summary>
    static class LatencyAdvice
    {
        const double SlowPhoneMs = 12, SlowWayMs = 8, SpikeMs = 15;

        /// <param name="connection">The connection's id.</param>
        /// <param name="times">At least one.</param>
        public static string For(string connection, PressTime[] times)
        {
            double usual = Latency.Middle(times.Select(t => t.Total)), slowest = times.Max(t => t.Total);
            bool isBluetooth = connection.StartsWith(Wired.BluetoothPrefix), isWifi = !isBluetooth && !new[] { Wired.UsbPrefix, Wired.MidiPrefix, Wired.TetherPrefix }.Any(connection.StartsWith);
            string better = isBluetooth ? "Wi-Fi or a cable with WinUSB is usually faster. Other Bluetooth devices slow it down too."
                : isWifi ? "Use 5 GHz and stay near the router, or use a cable with WinUSB."
                : "Try another cable or another USB port.";
            double phone = Latency.Middle(times.Select(t => t.Phone)), way = Latency.Middle(times.Select(t => t.Way));
            if (phone >= SlowPhoneMs) return "The phone itself takes long. Close other apps on it and turn off its battery saver.";
            if (way >= SlowWayMs) return (isBluetooth || isWifi ? (way > phone ? "Most" : "Part") + " of this is " + Wired.ConnectionOf(connection) + ". " : "This is slow for a cable. ") + better;
            if (slowest >= 2 * usual && slowest >= usual + SpikeMs) return "Most presses are fast, but some took much longer. " + better;
            return "This is fast. For comparison, a 60 Hz display needs up to 17 ms for its next picture.";
        }
    }
}
