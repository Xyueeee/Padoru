using System;
using System.Collections.Generic;

namespace Padoru
{
    /// <summary>Writes down when a phone's connection starts and ends, and how well it worked. Safe to call from any thread.</summary>
    sealed class LinkLog
    {
        sealed class Link
        {
            public long Started, Last, Gap, Count;
            public bool IsTaken;
        }

        readonly Func<long> clock;
        readonly Action<string, string> write;
        readonly Dictionary<string, Link> links = new Dictionary<string, Link>(); // By connection.
        readonly HashSet<string> unwanted = new HashSet<string>(); // Those that came while another was chosen. Said once, as they can come and go all the time.

        /// <param name="clock">Milliseconds since any fixed point.</param>
        /// <param name="write">Takes a text and the phone that it's about.</param>
        public LinkLog(Func<long> clock, Action<string, string> write)
        {
            this.clock = clock;
            this.write = write;
        }

        /// <param name="isThere">False once it went quiet.</param>
        /// <param name="isTaken">Whether what it sends counts, see <see cref="Handover"/>.</param>
        public void Heard(string connection, string device, bool isThere, bool isTaken)
        {
            string text = null;
            lock (links)
            {
                Link link;
                long now = clock();
                links.TryGetValue(connection, out link);
                if (!isThere)
                {
                    if (link == null) return;
                    links.Remove(connection);
                    if (unwanted.Contains(connection)) return;
                    text = "ended after " + Length(now - link.Started) + ". " + link.Count + " reports, longest gap " + link.Gap + " ms.";
                }
                else if (link == null)
                {
                    links[connection] = link = new Link { Started = now, Last = now, IsTaken = isTaken };
                    if (isTaken) text = "input arrives.";
                    else if (unwanted.Add(connection)) text = "input arrives, but another connection is chosen.";
                }
                else if (link.IsTaken != isTaken) text = isTaken ? "used again." : "not used any more, as the chosen connection works.";
                if (isThere)
                {
                    if (isTaken) unwanted.Remove(connection);
                    link.Gap = Math.Max(link.Gap, now - link.Last);
                    link.Last = now;
                    link.Count++;
                    link.IsTaken = isTaken;
                }
            }
            if (text != null) write(Wired.ConnectionOf(connection) + ": " + text, device);
        }

        static string Length(long ms)
        {
            long seconds = ms / 1000;
            return seconds < 60 ? seconds + " s" : seconds / 60 + " min " + seconds % 60 + " s";
        }
    }
}
