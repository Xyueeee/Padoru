using System;
using System.IO;

namespace Padoru
{
    /// <summary>How the user wants to connect. Must match the phone app's ModeSync.kt, which explains them.</summary>
    enum ConnectionMode { Automatic = 0, WinUsb = 1, Midi = 2, Tethering = 3, WiFi = 4, Bluetooth = 5, Plain = 6 }

    /// <summary>
    /// Keeps one phone's mode the same on the phone and this PC, although it can be changed on both. This is the PC's half: it
    /// takes over the phone's mode, unless only this one is new. Safe to call from any thread.
    /// </summary>
    sealed class ModeSync
    {
        const int Size = 3, TellBase = 0x10, LimitsBase = 0x10, ClaimBase = 0x40;
        const byte Replaced = 3, Full = 2, Removed = 4, WantsBackBit = 0x10, HearsFeedbackBit = 0x20, KnowsItselfBit = 0x80;
        const int IdAt = 3, IdSize = 8, KindAt = IdAt + IdSize + 1;

        readonly object gate = new object();
        readonly Action<ConnectionMode, bool> save;
        volatile ConnectionMode mode;
        volatile bool isNew;
        volatile bool isUpOff, isDownOff;

        /// <summary>Called with the mode from before, once the phone changed it.</summary>
        public Action<ConnectionMode> OnAdopted = delegate { };

        /// <param name="save">Called with every change, and whether it's still new.</param>
        public ModeSync(ConnectionMode mode, bool isNew, Action<ConnectionMode, bool> save)
        {
            this.mode = mode;
            this.isNew = isNew;
            this.save = save;
        }

        public ConnectionMode Mode { get { return mode; } }

        /// <summary>Whether it was chosen here, and the phone doesn't know yet.</summary>
        public bool IsNew { get { return isNew; } }

        /// <summary>
        /// Whether the phone may leave a working connection for a better one by itself, and a lost one for a worse one. It only
        /// matters when automatic. This is chosen here, so the phone just takes it over.
        /// </summary>
        public bool MayMoveUp { get { return !isUpOff; } }

        public bool MayMoveDown { get { return !isDownOff; } }

        public void Let(bool moveUp, bool moveDown)
        {
            lock (gate)
            {
                if (moveUp == MayMoveUp && moveDown == MayMoveDown) return;
                isUpOff = !moveUp;
                isDownOff = !moveDown;
                save(mode, isNew);
            }
        }

        int Limits { get { return (isUpOff ? 1 : 0) + (isDownOff ? 2 : 0); } }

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

        public void Hear(ConnectionMode theirs, bool isTheirsNew)
        {
            ConnectionMode before;
            lock (gate)
            {
                before = mode;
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

        /// <summary>Whether this is what a phone says about its mode.</summary>
        public static bool IsState(byte[] state)
        {
            return state.Length == Size && Enum.IsDefined(typeof(ConnectionMode), (int)state[0]);
        }

        /// <summary>Returns false if this isn't a valid state.</summary>
        public bool Hear(byte[] state)
        {
            if (!IsState(state)) return false;
            Hear((ConnectionMode)state[0], state[1] == 1);
            return true;
        }

        /// <summary>What to tell the phone: the mode, and whether this takes its input through tethering or has no place for it.</summary>
        public byte[] State(bool isReplaced)
        {
            // Older versions take it for an old mode. One that's new has to wait until the phone may stay.
            if (isReplaced) return new[] { (byte)mode, Full, Replaced };
            lock (gate) return new[] { (byte)mode, (byte)(isNew ? 1 : LimitsBase * Limits), (byte)(Allows(mode, Wired.TetherPrefix) ? WiredType.Tethering : WiredType.WinUsb) };
        }

        /// <summary>What to tell a phone that the user removed here. Then it only comes back if the user asks for that there.</summary>
        public static byte[] RemovedState { get { return new[] { (byte)ConnectionMode.Automatic, Removed, Replaced }; } }

        /// <summary>
        /// Over Bluetooth, the phone puts it in the button bits that no button uses. Returns false if it isn't there, as in
        /// older versions.
        /// </summary>
        public bool HearBluetooth(byte[] report)
        {
            int theirs = (report[2] >> 3 & 7) - 1;
            if (theirs < 0) return false;
            Hear((ConnectionMode)theirs, IsNewThere(report));
            return true;
        }

        /// <summary>Whether the phone says over Bluetooth that its mode is new, so it doesn't know yet that this one has it.</summary>
        public static bool IsNewThere(byte[] report)
        {
            return (report[2] & 0x40) != 0;
        }

        /// <summary>Whether this phone can say who it is, over Bluetooth. Older versions must not be asked, as they'd stop talking.</summary>
        public static bool KnowsItself(byte[] report)
        {
            return (report[2] & KnowsItselfBit) != 0;
        }

        /// <summary>The phone's id, if this is its answer to <see cref="BluetoothWho"/>, or null if it's input. It has no mode.</summary>
        public static string IdentityOf(byte[] report)
        {
            if (report[2] != KnowsItselfBit) return null;
            byte sum = 0x5a;
            for (int i = 0; i < IdSize; i++) sum ^= report[IdAt + i];
            return sum != report[IdAt + IdSize] ? null : BitConverter.ToString(report, IdAt, IdSize).Replace("-", "").ToLowerInvariant();
        }

        /// <summary>Whether the phone says there that it's a tablet. Null if it doesn't say, as in older versions.</summary>
        public static bool? IsTablet(byte[] identity) { return IsTablet(identity[KindAt]); }

        /// <summary>The same for the last byte of a state from the phone.</summary>
        public static bool? IsTablet(byte kind) { return (kind & 15) == 1 ? true : (kind & 15) == 2 ? false : (bool?)null; }

        /// <summary>Whether the user asked on the phone to connect it again, after it was removed here. Also in that byte.</summary>
        public static bool WantsBack(byte kind) { return (kind & WantsBackBit) != 0; }

        public static bool WantsBack(byte[] identity) { return WantsBack(identity[KindAt]); }

        /// <summary>Whether this version of the phone app understands <see cref="Feedback"/> over Bluetooth.</summary>
        public static bool HearsFeedback(byte[] identity) { return (identity[KindAt] & HearsFeedbackBit) != 0; }

        /// <summary>
        /// Says over Bluetooth that there's no place for the phone. Older versions only know the first, which says that another
        /// one took over.
        /// </summary>
        public const byte BluetoothReplaced = 0x20, BluetoothFull = 0x21, BluetoothRemoved = 0x22;

        /// <summary>Asks a phone on Bluetooth who it is.</summary>
        public const byte BluetoothWho = 0x30;

        /// <summary>In the other direction there's room for one byte only.</summary>
        public byte BluetoothMessage { get { return (byte)(TellBase + (int)mode); } }

        /// <summary>Tells a phone that can say who it is that this app is here, and how it may switch. Older versions get a 1.</summary>
        public byte BluetoothClaim { get { return (byte)(ClaimBase + Limits); } }

        public static bool IsWireless(ConnectionMode mode)
        {
            return mode >= ConnectionMode.WiFi;
        }

        /// <summary>Whether to talk to the phone on Bluetooth: also to tell one that it's a plain controller from now on.</summary>
        public bool MayUseBluetooth { get { return isNew || mode != ConnectionMode.Plain; } }

        /// <summary>
        /// Whether to take input from this connection, by its id. Only the way that the user chose counts, also if a phone still
        /// uses another one, for example while it catches up. When automatic, that's any that works. Bluetooth is the exception,
        /// as older versions can't.
        /// </summary>
        public static bool Allows(ConnectionMode mode, string connection)
        {
            if (connection.StartsWith(Wired.BluetoothPrefix)) return mode != ConnectionMode.Plain;
            return mode == ConnectionMode.Automatic || mode == Of(connection);
        }

        /// <summary>The mode that keeps a phone on this connection.</summary>
        public static ConnectionMode Of(string connection)
        {
            return connection.StartsWith(Wired.UsbPrefix) ? ConnectionMode.WinUsb : connection.StartsWith(Wired.MidiPrefix) ? ConnectionMode.Midi
                : connection.StartsWith(Wired.TetherPrefix) ? ConnectionMode.Tethering : connection.StartsWith(Wired.BluetoothPrefix) ? ConnectionMode.Bluetooth : ConnectionMode.WiFi;
        }

        /// <summary>Whether this app can use that mode now. A phone that's already on WinUSB stays there without the rights.</summary>
        /// <param name="current">The phone's connection, by its id.</param>
        public static bool IsPossible(ConnectionMode mode, string current, bool lacksAdmin)
        {
            return mode != ConnectionMode.WinUsb || !lacksAdmin || current != null && current.StartsWith(Wired.UsbPrefix);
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

        /// <summary>What to do while no phone is connected.</summary>
        public static string Waiting(ConnectionMode mode, bool isTetheringMissing)
        {
            switch (mode)
            {
                case ConnectionMode.WinUsb: return "Waiting for WinUSB...\nPlug in the phone and open Padoru on it. The first time, set it up with \"Add a phone\".";
                case ConnectionMode.Midi: return "Waiting for MIDI...\nPlug in the phone, choose MIDI in its USB settings and open Padoru on it.";
                case ConnectionMode.Tethering:
                    return "Waiting for USB Tethering...\n" + (isTetheringMissing ? "Turn it on on the phone. If it's already on, unplug the cable and plug it back in."
                        : "The phone shares its network. Open Padoru on it.");
                case ConnectionMode.WiFi: return "Waiting for Wi-Fi...\nConnect the phone to the same network, then pick this PC in Padoru on it.";
                case ConnectionMode.Bluetooth: return "Waiting for Bluetooth...\nOpen Padoru on the phone. The first time, pair it with \"Add a phone\".";
                case ConnectionMode.Plain: return "DirectInput (Plain) controller.\nGames use the phone's own Bluetooth gamepad, so this app stays out of the way.";
                default: return "Waiting for your phone...\nOpen Padoru on it. This uses whichever connection is set up already.";
            }
        }

        static string SettingPath
        {
            get { return Pairings.PathOf("mode"); }
        }

        /// <summary>
        /// The mode for phones that aren't known yet. Before v1.3, it was the only one.
        /// </summary>
        public static ModeSync Load()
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
            return new ModeSync((ConnectionMode)saved, parts.Length > 1 && parts[1] == "new", Save);
        }

        static void Save(ConnectionMode mode, bool isNew)
        {
            SafeFile.TryWrite(SettingPath, new[] { (int)mode + (isNew ? " new" : "") }, "the connection mode");
        }

        void Set(ConnectionMode to, bool isFresh)
        {
            mode = to;
            isNew = isFresh;
            save(to, isFresh);
        }
    }
}
