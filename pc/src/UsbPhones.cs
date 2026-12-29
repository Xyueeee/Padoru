using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// Phones on a USB cable, in Android's accessory mode. Only sees those that <see cref="UsbSetup"/> was run for. The
    /// phone app's CableProtocol.kt explains what they say.
    /// </summary>
    sealed class UsbPhones : IDisposable
    {
        const int LookMs = 500, TimeoutMs = 200, BeaconMs = 300, SilentMs = 500, SwitchingMs = 5000, MaxRestarts = 5, MaxTries = 3;
        const byte ToPhone = 0x40, FromPhone = 0xC0;
        const byte GetProtocol = 51, SendText = 52, StartAccessory = 53;
        public const int ReportSize = 14;

        /// <summary>How this app introduces itself. The first two must match the phone app's usb_accessory.xml.
        /// Android asks the user about the third: "Allow Padoru to access your PC?"</summary>
        static readonly string[] Introduction =
        {
            "Padoru", "Padoru PC", "your PC", "1", "https://github.com/Xyueeee/Padoru", "1"
        };

        /// <summary>Said before letting go of a phone. The phone app's CableProtocol.kt explains why.</summary>
        static readonly byte[] Leaving = { (byte)'P', (byte)'a', (byte)'d', 1, 10 };

        readonly Action<string, byte[]> onReport;
        readonly byte[] beacon;
        readonly Dictionary<string, Thread> threads = new Dictionary<string, Thread>(); // By path. Only used by the finder.
        readonly Dictionary<string, int> tries = new Dictionary<string, int>(); // Only used by the finder, like the threads.
        readonly ConcurrentDictionary<string, int> restartsLeft = new ConcurrentDictionary<string, int>(); // By path. Full if missing.
        readonly Thread finder;
        volatile bool closing, paused, needsSetup;
        int inUse; // How many threads are using a phone, or changing one.

        /// <summary>
        /// Lets go of every phone while true, so that <see cref="UsbSetup"/> can use them. Also if the user picked another
        /// way of using the cable.
        /// </summary>
        public bool IsPaused
        {
            get { return paused || !IsUsed(ModeSync.Current.Mode, Wired.Current); }
            set { paused = value; }
        }

        /// <summary>
        /// Whether phones may use this. When automatic, that's any phone that's set up for it. A phone that's wireless can still
        /// be in accessory mode, and may bring a new mode.
        /// </summary>
        public static bool IsUsed(ConnectionMode mode, WiredType picked)
        {
            return mode == ConnectionMode.Automatic || ModeSync.IsWireless(mode) || picked == WiredType.WinUsb;
        }

        /// <summary>
        /// Whether to change phones to accessory mode. Those that are in it already still get heard, as they may bring a new
        /// mode. It would end tethering, so when automatic, a phone that does that is left alone.
        /// </summary>
        public static bool MayInvite(ConnectionMode mode, bool isTethering)
        {
            return !ModeSync.IsWireless(mode) && !(mode == ConnectionMode.Automatic && isTethering);
        }

        /// <summary>Whether a phone is plugged in that the user never set up for this, or not since turning it off.</summary>
        public bool NeedsSetup { get { return needsSetup; } }

        /// <summary>After pausing, waits until every phone is really let go of.</summary>
        public void WaitUntilFree()
        {
            for (int waited = 0; waited < SwitchingMs && Thread.VolatileRead(ref inUse) > 0; waited += TimeoutMs) Thread.Sleep(TimeoutMs);
        }

        /// <param name="onReport">Called with a phone's id and its report, or null once it goes quiet.</param>
        public UsbPhones(string pcId, Action<string, byte[]> onReport)
        {
            this.onReport = onReport;
            beacon = WifiMessage.Beacon(pcId, Environment.MachineName);
            finder = new Thread(Find) { IsBackground = true };
            finder.Start();
        }

        public void Dispose()
        {
            closing = true;
            finder.Join();
        }

        /// <summary>Whether this is the id or path of a phone that's already in accessory mode.</summary>
        public static bool IsAccessory(string device)
        {
            return Regex.IsMatch(device, "VID_18D1&PID_2D0[01]", RegexOptions.IgnoreCase);
        }

        /// <summary>
        /// Asks a phone to switch to accessory mode. It then disconnects, and comes back as another device. Returns false if
        /// it can't.
        /// </summary>
        public static bool Invite(WinUsb phone)
        {
            var version = new byte[2];
            if (!phone.Control(FromPhone, GetProtocol, 0, version) || version[0] == 0) return false;
            for (int i = 0; i < Introduction.Length; i++)
                if (!phone.Control(ToPhone, SendText, i, Encoding.UTF8.GetBytes(Introduction[i] + "\0"))) return false;
            phone.Control(ToPhone, StartAccessory, 0, new byte[0]); // Some phones leave before they answer this.
            return true;
        }

        bool IsStopping { get { return closing || IsPaused; } }

        void Find()
        {
            while (!closing)
            {
                foreach (string done in threads.Where(t => !t.Value.IsAlive).Select(t => t.Key).ToList()) threads.Remove(done);
                if (IsPaused || ModeSync.IsWireless(ModeSync.Current.Mode)) needsSetup = false; // It isn't looking.
                Interlocked.Increment(ref inUse); // Before looking at whether it's paused, so that waiting can't miss it.
                if (!IsPaused)
                {
                    bool mayInvite = false;
                    try
                    {
                        mayInvite = MayInvite(ModeSync.Current.Mode, UsbSetup.IsTethering);
                        if (mayInvite) FollowModes();
                    }
                    catch (Exception e) // From Windows' device list, which can change at any time. The next look may work.
                    {
                        Log.Write("USB: " + e.Message);
                    }
                    foreach (string found in Devices.Paths(UsbSetup.Interface))
                    {
                        string path = found;
                        if (threads.ContainsKey(path) || !mayInvite && !IsAccessory(path)) continue;
                        Interlocked.Increment(ref inUse);
                        threads[path] = new Thread(() => Serve(path)) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
                        threads[path].Start();
                    }
                }
                Interlocked.Decrement(ref inUse);
                Thread.Sleep(LookMs);
            }
            foreach (Thread thread in threads.Values) thread.Join();
        }

        /// <summary>
        /// Windows sees a phone as another device in each USB mode, and phones change theirs by themselves, for example after
        /// leaving accessory mode. So this also sets up the other modes of phones that the user set up before.
        /// </summary>
        void FollowModes()
        {
            List<string> modes = UsbSetup.OtherModes(ModeSync.Current.Mode != ConnectionMode.Automatic), debugging = UsbSetup.DebuggingOnly();
            foreach (string gone in tries.Keys.Except(modes).Except(debugging).ToList()) tries.Remove(gone);
            bool isNew = modes.Count == 0 && !MidiPort.IsThere && UsbSetup.Phones().Count > 0;
            if (isNew && !needsSetup) Log.Write("USB: a phone is plugged in that isn't set up for WinUSB. Click \"Set up a phone for WinUSB\" to use the cable.");
            needsSetup = isNew;
            foreach (string id in modes)
            {
                if (!MayTry(id)) continue;
                if (Admin.IsAdmin)
                {
                    Log.Write("USB: a known phone came in another USB mode. Setting that up: " + UsbSetup.TurnOn(id) + ".");
                    continue;
                }
                Log.Write("USB: a known phone is in another USB mode. Run Padoru as administrator to set that up too.");
                tries[id] = MaxTries;
            }
            foreach (string path in debugging)
            {
                if (!MayTry(path)) continue;
                try
                {
                    using (var phone = new WinUsb(path, TimeoutMs))
                        Log.Write(Invite(phone) ? "USB: asked a phone to switch to accessory mode, through its debugging."
                            : "USB: a phone can't switch to accessory mode.");
                    tries[path] = MaxTries; // Asking again while it switches would start it over.
                }
                catch (IOException)
                {
                    Log.Write("USB: a known phone only shows its debugging, which another program is using. Close that, or choose File transfer on the phone.");
                }
            }
        }

        /// <summary>It can fail because Windows or the phone was busy, but don't keep going forever.</summary>
        bool MayTry(string phone)
        {
            int count;
            tries.TryGetValue(phone, out count);
            tries[phone] = count + 1;
            return count < MaxTries;
        }

        void Serve(string path)
        {
            try
            {
                using (var phone = new WinUsb(path, TimeoutMs))
                {
                    if (IsAccessory(path))
                    {
                        Log.Write("USB: opened a phone in accessory mode.");
                        Listen(phone, path);
                        if (IsStopping) return;
                    }
                    else Log.Write(Invite(phone) ? "USB: asked a phone to switch to accessory mode." : "USB: a phone can't switch to accessory mode.");
                }
                if (IsAccessory(path)) Restart(path); // Only possible once it's closed.
                WaitUntilGone(path);
            }
            catch (Exception e) // Unplugged, or not ready yet. If it's still there, the finder tries again.
            {
                Log.Write("USB: " + e.Message);
            }
            finally
            {
                Interlocked.Decrement(ref inUse);
            }
        }

        void Restart(string path)
        {
            int left = restartsLeft.GetOrAdd(path, MaxRestarts);
            if (left == 0) return;
            bool isRestarted = UsbSetup.Restart(path);
            // Once is enough if it worked. If not, something else may be using the phone, but only for now.
            restartsLeft[path] = left = isRestarted || !Admin.IsAdmin ? 0 : left - 1;
            if (isRestarted) Log.Write("USB: restarted the phone's connection, as it didn't receive anything.");
            else if (left == 0) Log.Write("USB: the phone doesn't receive anything. Unplug the cable and plug it back in.");
        }

        /// <summary>It takes a phone a moment to switch, and asking again meanwhile would start it over.</summary>
        void WaitUntilGone(string path)
        {
            for (int waited = 0; waited < SwitchingMs && !IsStopping && Devices.Paths(UsbSetup.Interface).Contains(path); waited += TimeoutMs)
                Thread.Sleep(TimeoutMs);
        }

        /// <summary>Returns once this should stop, or if the phone's app is open but can't be reached.</summary>
        void Listen(WinUsb phone, string path)
        {
            string id = Wired.UsbPrefix + path;
            Stopwatch sinceBeacon = null, sinceReport = Stopwatch.StartNew();
            bool isSilent = true, isReached = false, isHeard = false;
            try
            {
                while (!IsStopping)
                {
                    if (sinceBeacon == null || sinceBeacon.ElapsedMilliseconds >= BeaconMs)
                    {
                        bool wasReached = isReached;
                        isReached = phone.Write(beacon);
                        if (sinceBeacon == null || isReached != wasReached) Log.Write(isReached ? "USB: the phone app is there." : "USB: waiting for Padoru to open on the phone.");
                        if (isReached)
                        {
                            isHeard = false;
                            restartsLeft[path] = MaxRestarts;
                            phone.Write(ModeSync.Current.CableMessage(id));
                        }
                        else if (isHeard) return;
                        sinceBeacon = Stopwatch.StartNew();
                    }
                    byte[] report = phone.Read();
                    if (report != null) ModeSync.Current.HearCable(id, report);
                    bool isReport = report != null && report.Length == ReportSize;
                    if (report != null && !isReached) isHeard = true;
                    else if (isReport)
                    {
                        sinceReport.Restart();
                        isSilent = false;
                        onReport(id, report);
                    }
                    else if (!isSilent && sinceReport.ElapsedMilliseconds >= SilentMs)
                    {
                        isSilent = true;
                        onReport(id, null);
                    }
                }
                byte[] goodbye = Wired.Goodbye;
                if (!isReached) return;
                if (!closing && goodbye != null) phone.Write(goodbye);
                phone.Write(Leaving);
            }
            finally
            {
                if (!isSilent) onReport(id, null);
            }
        }
    }
}
