using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;

namespace Padoru
{
    /// <summary>How the user wants to connect. Must match the phone app's ModeSync.kt, which explains them.</summary>
    enum ConnectionMode { Automatic = 0, WinUsb = 1, Midi = 2, Tethering = 3, WiFi = 4, Bluetooth = 5, Plain = 6 }

    /// <summary>
    /// Keeps the mode the same on the phone and this PC, although it can be changed on both. This is the PC's half: it takes
    /// over the phone's mode, unless only this one is new. Safe to call from any thread.
    ///
    /// If more than one phone is there, only the old mode of the one in use counts, or they'd keep changing it back and
    /// forth. A new choice counts from any of them.
    /// </summary>
    sealed class ModeSync
    {
        const int Size = 3, HeaderSize = 5, IdSize = 8, TellBase = 0x10, FollowMs = 3000;
        const byte MessageType = 9, Replaced = 3;

        readonly object gate = new object();
        readonly Action<ConnectionMode, bool> save;
        readonly Func<long> clock;
        volatile ConnectionMode mode;
        volatile bool isNew;
        string followed; // The phone whose old mode counts, until it goes quiet.
        long followedMs;

        /// <summary>What each phone said last, and when.</summary>
        readonly Dictionary<string, KeyValuePair<ConnectionMode, long>> said = new Dictionary<string, KeyValuePair<ConnectionMode, long>>();

        readonly Dictionary<string, string> cables = new Dictionary<string, string>(); // Which phone is on it, by cable.

        /// <summary>Tells whether another phone took over from a connection.</summary>
        public Func<string, bool> IsReplaced = delegate { return false; };

        /// <summary>The one this app uses. The tests make their own.</summary>
        public static ModeSync Current = new ModeSync(ConnectionMode.Automatic, false, delegate { });

        /// <summary>Called with the mode from before, once a phone changed it.</summary>
        public Action<ConnectionMode> OnAdopted = delegate { };

        /// <param name="save">Called with every change, and whether it's still new.</param>
        /// <param name="clock">Milliseconds since any fixed point.</param>
        public ModeSync(ConnectionMode mode, bool isNew, Action<ConnectionMode, bool> save, Func<long> clock = null)
        {
            Stopwatch watch = Stopwatch.StartNew();
            this.clock = clock ?? (() => watch.ElapsedMilliseconds);
            followedMs = this.clock() - FollowMs; // Nobody yet.
            this.mode = mode;
            this.isNew = isNew;
            this.save = save;
        }

        public ConnectionMode Mode { get { return mode; } }

        /// <summary>Whether it was chosen here, and the phone doesn't know yet.</summary>
        public bool IsNew { get { return isNew; } }

        /// <summary>The user chose this here.</summary>
        public void Pick(ConnectionMode picked)
        {
            lock (gate) Set(picked, true);
        }

        /// <summary>The phone was told often enough. It must be an older version, which can't answer.</summary>
        public void Delivered()
        {
            lock (gate) if (isNew) Set(mode, false);
        }

        /// <summary>Which phone this connection belongs to, as one can have several.</summary>
        public string DeviceOf(string connection)
        {
            string phone;
            lock (gate) return cables.TryGetValue(connection, out phone) ? phone : connection.Replace(Wired.TetherPrefix, "");
        }

        /// <summary>Call this when a phone starts sending input. From now on, its mode counts.</summary>
        public void Follow(string connection)
        {
            string phone = DeviceOf(connection);
            KeyValuePair<ConnectionMode, long> theirs;
            lock (gate)
            {
                followed = phone;
                followedMs = clock();
                if (!said.TryGetValue(phone, out theirs) || clock() - theirs.Value >= FollowMs) return;
            }
            Hear(connection, theirs.Key, false);
        }

        /// <param name="connection">Any id that stays the same while it's connected.</param>
        public void Hear(string connection, ConnectionMode theirs, bool isTheirsNew)
        {
            string phone = DeviceOf(connection);
            ConnectionMode before;
            lock (gate)
            {
                said[phone] = new KeyValuePair<ConnectionMode, long>(theirs, clock());
                before = mode;
                bool isAnswer = isNew && theirs == mode;
                if (isTheirsNew || isAnswer || clock() - followedMs >= FollowMs) followed = phone;
                if (phone != followed) return;
                followedMs = clock();
                if (theirs == mode)
                {
                    if (isNew) Set(mode, false);
                    return;
                }
                if (isNew && !isTheirsNew) return; // The phone takes over this one.
                Set(theirs, false);
            }
            OnAdopted(before);
        }

        /// <summary>Returns false if this isn't a valid state.</summary>
        public bool Hear(string phone, byte[] state)
        {
            if (state.Length != Size || !Enum.IsDefined(typeof(ConnectionMode), (int)state[0])) return false;
            Hear(phone, (ConnectionMode)state[0], state[1] == 1);
            return true;
        }

        /// <summary>What to tell a phone: the mode, and how the cable is used or that another phone took over.</summary>
        public byte[] StateFor(string connection)
        {
            bool isReplaced = IsReplaced(connection);
            lock (gate)
            {
                WiredType cable = Allows(mode, Wired.TetherPrefix) ? WiredType.Tethering : Wired.Current;
                return new[] { (byte)mode, (byte)(isNew ? 1 : 0), isReplaced ? Replaced : (byte)cable };
            }
        }

        /// <summary>For the cable. The network has its own, signed.</summary>
        public byte[] CableMessage(string connection)
        {
            byte[] state = StateFor(connection);
            return new byte[] { (byte)'P', (byte)'a', (byte)'d', 1, MessageType, state[0], state[1], state[2] };
        }

        /// <summary>The phone also says which one it is. Returns false if this is another message.</summary>
        public bool HearCable(string connection, byte[] message)
        {
            if (message.Length != HeaderSize + Size + IdSize || message[0] != 'P' || message[1] != 'a' || message[2] != 'd' || message[3] != 1
                || message[4] != MessageType) return false;
            lock (gate) cables[connection] = BitConverter.ToString(message, HeaderSize + Size).Replace("-", "").ToLowerInvariant();
            return Hear(connection, new[] { message[5], message[6], message[7] });
        }

        /// <summary>
        /// Over Bluetooth, the phone puts it in the button bits that no button uses. Returns false if it isn't there, as in
        /// older versions.
        /// </summary>
        public bool HearBluetooth(byte[] report)
        {
            int theirs = (report[2] >> 3 & 7) - 1;
            if (theirs < 0) return false;
            Hear(PhonePad.Id, (ConnectionMode)theirs, (report[2] & 0x40) != 0);
            return true;
        }

        /// <summary>Says that another phone took over, over Bluetooth.</summary>
        public const byte BluetoothReplaced = 0x20;

        /// <summary>In the other direction there's room for one byte only.</summary>
        public byte BluetoothMessage { get { return (byte)(TellBase + (int)mode); } }

        public static bool IsWireless(ConnectionMode mode)
        {
            return mode >= ConnectionMode.WiFi;
        }

        /// <summary>Whether to talk to phones on Bluetooth: also to tell one that it's a plain controller from now on.</summary>
        public bool MayUseBluetooth { get { return isNew || mode != ConnectionMode.Plain; } }

        /// <summary>
        /// Whether to take input from this phone, by its id. Only the way that the user chose counts, also if a phone still
        /// uses another one, for example while it catches up. When automatic, that's any that works. Bluetooth is the exception,
        /// as older versions can't.
        /// </summary>
        public static bool Allows(ConnectionMode mode, string phone)
        {
            if (phone == PhonePad.Id) return mode != ConnectionMode.Plain;
            bool isTethered = phone.StartsWith(Wired.TetherPrefix);
            return mode == ConnectionMode.Automatic || mode == (isTethered ? ConnectionMode.Tethering : phone.StartsWith(Wired.UsbPrefix) ? ConnectionMode.WinUsb
                : phone.StartsWith(Wired.MidiPrefix) ? ConnectionMode.Midi : ConnectionMode.WiFi);
        }

        /// <summary>The way of using the cable that a mode needs, or null if it can be any.</summary>
        public static WiredType? TypeOf(ConnectionMode mode)
        {
            return mode == ConnectionMode.WinUsb ? WiredType.WinUsb : mode == ConnectionMode.Midi ? WiredType.Midi
                : mode == ConnectionMode.Tethering ? WiredType.Tethering : (WiredType?)null;
        }

        public static ConnectionMode Of(WiredType type)
        {
            return type == WiredType.WinUsb ? ConnectionMode.WinUsb : type == WiredType.Midi ? ConnectionMode.Midi : ConnectionMode.Tethering;
        }

        /// <summary>What to show while a phone is connected.</summary>
        /// <param name="needsSetup">Whether a phone on the cable could use WinUSB, but isn't set up for it.</param>
        public static string Connected(ConnectionMode mode, string how, bool needsSetup)
        {
            return "Phone connected: " + how + (mode == ConnectionMode.Automatic && needsSetup && !how.StartsWith("Wired")
                ? ".\nTo use the cable instead, click \"Set up a phone for WinUSB\" below." : ".\nGames now see an Xbox controller.");
        }

        /// <summary>What to do while no phone is connected.</summary>
        public static string Waiting(ConnectionMode mode, bool isTetheringMissing)
        {
            switch (mode)
            {
                case ConnectionMode.WinUsb: return "Waiting for WinUSB...\nPlug in the phone and open Padoru on it. The first time, set it up below.";
                case ConnectionMode.Midi: return "Waiting for MIDI...\nPlug in the phone, choose MIDI in its USB settings and open Padoru on it.";
                case ConnectionMode.Tethering:
                    return "Waiting for USB Tethering...\n" + (isTetheringMissing ? "Turn it on on the phone. If it's already on, unplug the cable and plug it back in."
                        : "The phone shares its network. Open Padoru on it.");
                case ConnectionMode.WiFi: return "Waiting for Wi-Fi...\nConnect the phone to the same network, then pick this PC in Padoru on it.";
                case ConnectionMode.Bluetooth: return "Waiting for Bluetooth...\nOpen Padoru on the phone. The first time, pair it below.";
                case ConnectionMode.Plain: return "Plain controller.\nGames use the phone's own Bluetooth gamepad, so this app stays out of the way.";
                default: return "Waiting for your phone...\nOpen Padoru on it. This uses whichever connection is set up already.";
            }
        }

        static string SettingPath
        {
            get { return Path.Combine(Path.GetDirectoryName(Pairings.DefaultPath), "mode.txt"); }
        }

        /// <summary>Uses the saved mode from now on.</summary>
        public static void Load()
        {
            int saved = 0;
            string text = "";
            try
            {
                text = File.ReadAllText(SettingPath);
            }
            catch (IOException) { } // Never picked.
            catch (UnauthorizedAccessException) { }
            string[] parts = text.Trim().Split(' ');
            if (!int.TryParse(parts[0], out saved) || !Enum.IsDefined(typeof(ConnectionMode), saved)) saved = 0;
            Current = new ModeSync((ConnectionMode)saved, parts.Length > 1 && parts[1] == "new", Save);
        }

        static void Save(ConnectionMode mode, bool isNew)
        {
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(SettingPath));
                File.WriteAllText(SettingPath, (int)mode + (isNew ? " new" : ""));
            }
            catch (IOException e) { Log.Write("Couldn't save the connection mode: " + e.Message); }
            catch (UnauthorizedAccessException e) { Log.Write("Couldn't save the connection mode: " + e.Message); }
        }

        void Set(ConnectionMode to, bool isFresh)
        {
            mode = to;
            isNew = isFresh;
            save(to, isFresh);
        }
    }
}
