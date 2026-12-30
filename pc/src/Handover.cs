using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>
    /// Lets a phone play on while it changes to the connection that the user chose. The old one counts until the new one has
    /// worked for a moment. The phone does the same, in its Handover.kt. Safe to call from any thread.
    /// </summary>
    sealed class Handover
    {
        public const int SteadyMs = 2000, QuietMs = 1000;

        sealed class Chosen
        {
            public ConnectionMode Mode;
            public long Since, Heard;
        }

        readonly Dictionary<string, Dictionary<string, long>> heard = new Dictionary<string, Dictionary<string, long>>(); // By phone and connection.
        readonly Func<long> clock;
        readonly Dictionary<string, Chosen> all = new Dictionary<string, Chosen>(); // By phone.

        /// <param name="clock">Milliseconds since any fixed point.</param>
        public Handover(Func<long> clock)
        {
            this.clock = clock;
        }

        /// <summary>Whether what this connection just sent counts.</summary>
        /// <param name="mode">What the user chose for this phone.</param>
        public bool Takes(string device, ConnectionMode mode, string connection)
        {
            lock (all)
            {
                long now = clock();
                Dictionary<string, long> mine;
                if (!heard.TryGetValue(device, out mine)) heard[device] = mine = new Dictionary<string, long>();
                mine[connection] = now;
                if (mode == ConnectionMode.Automatic) return true;
                Chosen chosen;
                bool isLive = all.TryGetValue(device, out chosen) && chosen.Mode == mode && now - chosen.Heard < QuietMs;
                if (mode != ModeSync.Of(connection))
                    // Games already see a plain controller by itself.
                    return !(mode == ConnectionMode.Plain && connection.StartsWith(Wired.BluetoothPrefix)) && !(isLive && now - chosen.Since >= SteadyMs);
                if (!isLive) all[device] = chosen = new Chosen { Mode = mode, Since = now };
                chosen.Heard = now;
                return true;
            }
        }

        /// <summary>Whether this phone also sends on another connection, which could take over at once.</summary>
        public bool HasOther(string device, string connection)
        {
            lock (all)
            {
                Dictionary<string, long> mine;
                return heard.TryGetValue(device, out mine) && mine.Any(h => h.Key != connection && clock() - h.Value < QuietMs);
            }
        }

        /// <summary>Whether this phone sends on this kind of connection and no other, so taking that away would interrupt a game.</summary>
        public bool NeedsOnly(string device, string prefix)
        {
            lock (all)
            {
                Dictionary<string, long> mine;
                if (!heard.TryGetValue(device, out mine)) return false;
                List<string> live = mine.Where(h => clock() - h.Value < QuietMs).Select(h => h.Key).ToList();
                return live.Count > 0 && live.All(c => c.StartsWith(prefix));
            }
        }

        /// <summary>This connection ended or is about to, so another one counts right away.</summary>
        public void LetGo(string device, string connection)
        {
            lock (all)
            {
                Dictionary<string, long> mine;
                if (heard.TryGetValue(device, out mine)) mine.Remove(connection);
                Chosen chosen;
                if (all.TryGetValue(device, out chosen) && chosen.Mode == ModeSync.Of(connection)) all.Remove(device);
            }
        }
    }
}
