using System;
using System.IO;

namespace Padoru
{
    /// <summary>
    /// Lets Bluetooth and Wi-Fi share the one virtual controller: whichever phone gets there first has it until it goes
    /// quiet. Safe to call from any thread.
    /// </summary>
    sealed class SharedPad
    {
        /// <summary>How long the virtual controller can refuse reports before it needs replacing.</summary>
        public const int DeadMs = 3000;

        readonly Func<byte[], bool> send;
        readonly Action<string> onOwner;
        readonly Func<long> clock;
        readonly object gate = new object();
        string owner;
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

        /// <param name="report">The phone's report, or null if it went quiet.</param>
        public void Report(string phone, byte[] report)
        {
            lock (gate)
            {
                if (owner != null && owner != phone) return;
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
