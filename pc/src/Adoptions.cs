using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>
    /// Modes that phones changed, until this PC follows. That can ask questions and take a while, so it waits until the user
    /// stopped changing it. Only used by the window's own thread.
    /// </summary>
    sealed class Adoptions
    {
        public const int SettleMs = 700;

        sealed class Change
        {
            public string Id;
            public ConnectionMode Before;
            public long LastMs;
        }

        readonly Func<long> clock;
        readonly List<Change> changes = new List<Change>();

        public Adoptions(Func<long> clock)
        {
            this.clock = clock;
        }

        /// <param name="before">The mode it had until now.</param>
        public void Add(string id, ConnectionMode before)
        {
            Change change = changes.FirstOrDefault(c => c.Id == id);
            if (change == null) changes.Add(change = new Change { Id = id, Before = before });
            change.LastMs = clock();
        }

        /// <summary>The user chose something else for this phone here.</summary>
        public void Drop(string id)
        {
            changes.RemoveAll(c => c.Id == id);
        }

        /// <summary>Returns the next phone to follow, and the mode it had before. False if there's none, or not yet.</summary>
        public bool Take(out string id, out ConnectionMode before)
        {
            Change ready = changes.FirstOrDefault(c => clock() - c.LastMs >= SettleMs);
            id = ready == null ? null : ready.Id;
            before = ready == null ? ConnectionMode.Automatic : ready.Before;
            return changes.Remove(ready);
        }
    }
}
