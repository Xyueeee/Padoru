using System;
using System.Collections.Generic;
using System.IO;

namespace Padoru
{
    /// <summary>
    /// Lets all connections share the one virtual controller: the one that started last has it until it goes quiet. Just
    /// carrying on doesn't count as starting, or two phones would keep taking it from each other. Safe to call from any
    /// thread.
    /// </summary>
    sealed class SharedPad
    {
        /// <summary>How long the virtual controller can refuse reports before it needs replacing.</summary>
        public const int DeadMs = 3000;

        readonly Func<byte[], bool> send;
        readonly Action<string> onOwner;
        readonly Func<long> clock;
        readonly object gate = new object();
        readonly HashSet<string> sending = new HashSet<string>();
        string owner;
        string latest; // The one that started last. It takes over as soon as its input is allowed.
        byte[] undelivered;
        long refusedSince;

        /// <param name="send">Sends an Xbox report to the virtual controller. Returns false if it can't take it yet.</param>
        /// <param name="onOwner">Called when another phone takes over, or with null when there's none.</param>
        /// <param name="clock">Milliseconds since any fixed point.</param>
        public SharedPad(Func<byte[], bool> send, Action<string> onOwner, Func<long> clock)
        {
            this.send = send;
            this.onOwner = onOwner;
            this.clock = clock;
        }

        /// <summary>Whether input from this connection would be its first, after none.</summary>
        public bool IsStarting(string phone)
        {
            lock (gate) return !sending.Contains(phone);
        }

        /// <summary>
        /// Whether another phone took over from this one while it was sending. Not if it's the same phone, which moved to
        /// another connection by itself.
        /// </summary>
        /// <param name="deviceOf">Tells which phone a connection belongs to.</param>
        public bool IsReplaced(string phone, Func<string, string> deviceOf)
        {
            lock (gate) return latest != null && latest != phone && sending.Contains(phone) && deviceOf(latest) != deviceOf(phone);
        }

        /// <param name="report">The phone's report, or null if it went quiet.</param>
        /// <param name="isAllowed">False if the user chose another connection. It then lets go like a quiet one.</param>
        public void Report(string phone, byte[] report, bool isAllowed = true)
        {
            lock (gate)
            {
                if (report != null && sending.Add(phone)) latest = phone;
                if (report == null && sending.Remove(phone) && latest == phone) latest = null;
                if (!isAllowed) report = null;
                if (owner != phone && (report == null || owner != null && latest != phone)) return;
                byte[] converted = report == null ? XboxReport.Neutral : XboxReport.FromPhone(report);
                if (converted == null) return;
                string now = report == null ? null : phone;
                if (owner != now)
                {
                    owner = now;
                    onOwner(owner);
                }
                Deliver(converted);
            }
        }

        /// <summary>
        /// Call this regularly. Sends again what was refused, or a lost release would leave a button pressed. Throws
        /// IOException if the virtual controller is dead.
        /// </summary>
        public void Retry()
        {
            lock (gate)
            {
                if (undelivered != null) Deliver(undelivered);
                if (undelivered != null && clock() - refusedSince >= DeadMs) throw new IOException("It stopped responding.");
            }
        }

        void Deliver(byte[] report)
        {
            if (send(report)) undelivered = null;
            else
            {
                if (undelivered == null) refusedSince = clock();
                undelivered = report;
            }
        }
    }
}
