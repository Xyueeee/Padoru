using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>
    /// Decides when Windows gets a phone's USB connection back, so that its files can be opened: whenever it isn't used for
    /// playing. By serial number. Safe to call from any thread.
    /// </summary>
    sealed class CableUse
    {
        /// <summary>How long a phone's app can be closed before Windows gets the phone back.</summary>
        public const int WaitMs = 30000;

        /// <summary>Letting go of a phone looks like replugging it. Only longer than this is the user.</summary>
        public const int GoneMs = 5000;

        /// <summary>How long after its cable was lost a phone's app is probably still open.</summary>
        public const int LostMs = 15000;

        readonly Func<long> clock;
        readonly Dictionary<string, long> reached = new Dictionary<string, long>(); // When its app was there last, or else when it was plugged in.
        readonly Dictionary<string, long> there = new Dictionary<string, long>(); // The same, but only when its app was there, and also after it left.
        readonly Dictionary<string, long> resting = new Dictionary<string, long>(); // Phones to leave alone, and when they were last connected.

        ICollection<string> met = new string[0];

        public CableUse(Func<long> clock)
        {
            this.clock = clock;
        }

        /// <summary>The phone's app is there, on the cable.</summary>
        public void Reached(string serial)
        {
            lock (reached) there[serial] = reached[serial] = clock();
        }

        public bool WasThere(string serial)
        {
            long last;
            lock (reached) return there.TryGetValue(serial, out last) && clock() - last < LostMs;
        }

        /// <summary>Whether a phone may be asked to use its cable for playing, which opens Padoru on it if it isn't open.</summary>
        /// <param name="opensApp">Whether the user wants that.</param>
        /// <param name="hasOtherWay">Whether it's paired, so it can connect in another way once the user opens Padoru.</param>
        /// <param name="isElsewhere">Whether it did that.</param>
        /// <param name="wasThere">Whether it played over the cable a moment ago.</param>
        public static bool MayOpen(bool opensApp, ConnectionMode mode, bool hasOtherWay, bool isElsewhere, bool wasThere)
        {
            return opensApp || !hasOtherWay || isElsewhere || wasThere || mode != ConnectionMode.Automatic;
        }

        /// <summary>Whether a phone that's taken now should go back to Windows.</summary>
        /// <param name="isNew">Whether the phone doesn't know this mode yet. The cable may be the only way to tell it.</param>
        /// <param name="isElsewhere">Whether its app is connected in another way.</param>
        /// <param name="isPlaying">Whether it sends input through the cable. It stops by itself once its new connection is steady.</param>
        public bool IsOver(string serial, ConnectionMode mode, bool isNew, bool isElsewhere, bool isPlaying = false)
        {
            if (ModeSync.IsWireless(mode)) return !isNew && !isPlaying;
            if (mode != ConnectionMode.Automatic) return false; // The user wants the cable, or sets up another way to use it.
            lock (reached)
            {
                if (isElsewhere) return false;
                if (resting.ContainsKey(serial)) return true; // For 10 seconds after they were switched, phones come back in the same way.
                long since;
                if (!reached.TryGetValue(serial, out since)) reached[serial] = since = clock();
                return clock() - since >= WaitMs;
            }
        }

        /// <summary>Leaves this phone to Windows until it's replugged or its app opens.</summary>
        public void Rest(string serial)
        {
            lock (reached)
            {
                resting[serial] = clock();
                reached.Remove(serial);
                there.Remove(serial);
            }
        }

        /// <summary>The user is adding a phone, which can be any that's plugged in. They all get one more try.</summary>
        public void LookAgain()
        {
            lock (reached) resting.Clear();
        }

        /// <summary>Whether a phone that came in MIDI mode should use WinUSB instead. When automatic, MIDI is fine as it is.</summary>
        /// <param name="isNew">Whether the user is adding this phone for WinUSB now. Some phones go to MIDI by themselves after it.</param>
        public static bool MayTakeMidi(ConnectionMode mode, bool isNew)
        {
            return mode == ConnectionMode.WinUsb || isNew && mode == ConnectionMode.Automatic;
        }

        public bool MayInvite(string serial, ConnectionMode mode, bool isElsewhere)
        {
            lock (reached)
            {
                if (isElsewhere || mode != ConnectionMode.Automatic) resting.Remove(serial);
                return !resting.ContainsKey(serial);
            }
        }

        /// <summary>
        /// A phone that connected in another way opened its app. If it isn't known which cable it has, it can be any that isn't
        /// known either. Those get one more try, as another phone's app would open again and again otherwise.
        /// </summary>
        /// <param name="phones">All that are connected in another way now, and whose cable isn't known. Also differs by mode.</param>
        /// <param name="isUnknown">Whether it isn't known whose serial number this is.</param>
        public void Meet(ICollection<string> phones, Func<string, bool> isUnknown)
        {
            lock (reached)
            {
                if (phones.Except(met).Any())
                    foreach (string serial in resting.Keys.Where(isUnknown).ToList()) resting.Remove(serial);
                met = phones;
            }
        }

        /// <param name="serials">All phones that are plugged in now, in any USB mode.</param>
        public void Present(ICollection<string> serials)
        {
            lock (reached)
            {
                foreach (string serial in resting.Keys.ToList())
                {
                    if (serials.Contains(serial)) resting[serial] = clock();
                    else if (clock() - resting[serial] >= GoneMs) resting.Remove(serial);
                }
                foreach (string gone in reached.Keys.Except(serials).ToList()) reached.Remove(gone);
            }
        }
    }
}
