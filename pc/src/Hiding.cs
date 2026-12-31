using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>
    /// Windows keeps listing a paired phone as a controller while it's away. Games that only use the first controller then listen
    /// to that instead of a real one. This switches the phone's entry off until it calls again.
    ///
    /// Phones are known by their Bluetooth address.
    /// </summary>
    sealed class Hiding
    {
        // Windows itself only says that a phone left after about 4 s, which bridges most gaps.
        const int AwayMs = 500;
        // A hidden phone's first call always fails, and it calls again after 1, 3 and 6 s.
        const int CallMs = 8000;
        const int RetryMs = 10000;

        readonly HashSet<string> hidden;
        readonly Action<ICollection<string>> save;
        readonly Func<string, bool> isConnected, isPhone, isTalking;
        readonly Func<string, bool, bool> turn;
        readonly Dictionary<string, long> away = new Dictionary<string, long>(), failed = new Dictionary<string, long>();
        readonly Dictionary<string, long> called = new Dictionary<string, long>(); // When it was shown for a call, until it sends input.

        /// <param name="hidden">The phones that this switched off earlier. Others that are off were the user's choice.</param>
        /// <param name="isPhone">Whether this is a phone with Padoru.</param>
        /// <param name="turn">Switches an entry on or off. Returns whether that worked.</param>
        public Hiding(IEnumerable<string> hidden, Action<ICollection<string>> save, Func<string, bool> isConnected, Func<string, bool> isPhone,
            Func<string, bool> isTalking, Func<string, bool, bool> turn)
        {
            this.hidden = new HashSet<string>(hidden);
            this.save = save;
            this.isConnected = isConnected;
            this.isPhone = isPhone;
            this.isTalking = isTalking;
            this.turn = turn;
        }

        /// <param name="entries">Every Bluetooth controller, keyboard and so on, and whether it's on.</param>
        /// <param name="now">Milliseconds since any fixed point.</param>
        public void Look(IDictionary<string, bool> entries, long now)
        {
            foreach (KeyValuePair<string, bool> entry in entries)
            {
                string address = entry.Key;
                bool isOn = entry.Value;
                if (isOn ? !isPhone(address) : !hidden.Contains(address)) continue;
                bool isThere = isConnected(address) || isTalking(address);
                long since;
                if (isThere) away.Remove(address);
                else if (!away.TryGetValue(address, out since)) away[address] = since = now;
                if (isTalking(address)) called.Remove(address);
                if (isOn == isThere || isOn && now - away[address] < AwayMs) continue;
                if (isOn && called.TryGetValue(address, out since) && now - since < CallMs) continue;
                if (failed.TryGetValue(address, out since) && now - since < RetryMs) continue;
                // Remembered first, or it would stay off for good if this app ended in between.
                if (isOn) Remember(address, true);
                bool worked = turn(address, !isOn);
                if (worked && !isOn) called[address] = now;
                if (worked) failed.Remove(address);
                else failed[address] = now;
                bool isHidden = isOn == worked;
                if (!isHidden) Remember(address, false);
            }
        }

        /// <summary>
        /// Call this when the app closes, as nothing can show a phone again after that. Those that play stay, and can come back later.
        /// </summary>
        /// <param name="worksAlone">Whether the phone is used without this app.</param>
        /// <param name="hasLeft">Whether it said so itself. Windows notices a few seconds later.</param>
        public void Close(IDictionary<string, bool> entries, Func<string, bool> worksAlone, Func<string, bool> hasLeft)
        {
            foreach (KeyValuePair<string, bool> entry in entries)
            {
                string address = entry.Key;
                if (!entry.Value)
                {
                    if (hidden.Contains(address) && worksAlone(address) && turn(address, true)) Remember(address, false);
                    continue;
                }
                if (!isPhone(address) || worksAlone(address) || isConnected(address) && !hasLeft(address)) continue;
                Remember(address, true);
                if (!turn(address, false)) Remember(address, false);
            }
        }

        void Remember(string address, bool isHidden)
        {
            if (isHidden ? hidden.Add(address) : hidden.Remove(address)) save(hidden.ToList());
        }
    }
}
