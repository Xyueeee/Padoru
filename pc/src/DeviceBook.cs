using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace Padoru
{
    /// <summary>A phone, and what the user chose for it.</summary>
    sealed class Device
    {
        public readonly string Id;
        public readonly ModeSync Modes;

        /// <summary>What to call it. Can be null.</summary>
        public volatile string Name;

        /// <summary>Its serial number on USB, or null if it isn't known. Not every phone has one, and two can have the same.</summary>
        public volatile string Serial;

        /// <summary>Its Bluetooth connection, or null if it had none yet. No other phone can have the same.</summary>
        public volatile string Bluetooth;

        /// <summary>Ids of phones with the same name that were in use at the same time, so they're others.</summary>
        public volatile string[] Others = new string[0];

        /// <summary>Ids that are most likely older ones of this phone. They're still paired, in case that's wrong.</summary>
        public volatile string[] Merged = new string[0];

        /// <summary>Whether it's a tablet, as far as it said.</summary>
        public volatile bool IsTablet;

        /// <summary>
        /// Whether plugging it in opens Padoru on it. Android does that by itself once the cable is used for playing. If not, that
        /// waits until the phone connects in another way, which means that the user opened Padoru. See <see cref="CableUse.MayOpen"/>.
        /// </summary>
        public volatile bool OpensApp;

        /// <summary>How it used the cable last.</summary>
        public volatile WiredType Cable;

        /// <summary>Said to the phone before letting go of its cable, or null. See <see cref="Wired.NextMessage"/>.</summary>
        public byte[] Next
        {
            get { return next; }
            set { next = value; }
        }

        volatile byte[] next;

        public Device(string id, ConnectionMode mode, bool isNew, Action onChange)
        {
            Id = id;
            Use(mode);
            Modes = new ModeSync(mode, isNew, (m, n) =>
            {
                Use(m);
                onChange();
            });
        }

        void Use(ConnectionMode mode)
        {
            Cable = ModeSync.TypeOf(mode) ?? Cable;
        }
    }

    /// <summary>
    /// The phones that this PC knows, in the user's order, and which one each connection belongs to. The file has a line for
    /// each phone, with its id, mode, what else is known about it, serial number and name. Safe to call from any thread.
    ///
    /// Until a phone on the cable said who it is, it has the usual mode, and is only asked who it is.
    /// </summary>
    sealed class DeviceBook
    {
        const byte MessageType = 9;
        const int HeaderSize = 5, StateSize = 3, IdSize = 8;
        public const string Unnamed = "Phone";
        const string None = "-", New = "new", NotUp = "not-up", NotDown = "not-down", Not = "not:", Was = "was:", Tablet = "tablet", Opens = "opens", Removed = "removed", Forgotten = "forgotten";

        readonly string path;
        readonly ModeSync usual;
        readonly bool isUnreadable;
        readonly object saving = new object();
        long saves, saved; // Counts them.
        readonly object gate = new object();
        readonly List<Device> devices = new List<Device>();
        readonly List<Device> removed = new List<Device>(); // By the user. They stay away until they ask to come back, see Remove.
        readonly List<Device> forgotten = new List<Device>(); // Unpaired on the phone. Only kept to know its cable and Bluetooth address again.
        readonly Dictionary<string, string> cables = new Dictionary<string, string>(); // Which phone is on it, by connection.

        /// <summary>Called with the mode from before, once a phone changed its own. On any thread.</summary>
        public Action<Device, ConnectionMode> OnAdopted = delegate { };

        /// <summary>Called with the id of a phone that turned out to be another one in the list. On any thread.</summary>
        public Action<string> OnReplaced = delegate { };

        /// <summary>Tells whether the phone on this connection should leave, as there's no place for it.</summary>
        public Func<string, bool> IsReplaced = delegate { return false; };

        /// <summary>Whether the user is adding a phone here now, which can be one that was removed before.</summary>
        public volatile bool MayReturn;

        /// <summary>Tells whether the phone with this id is in use now.</summary>
        public Func<string, bool> IsPlaying = delegate { return false; };

        /// <param name="path">Null to only remember them until the app closes.</param>
        /// <param name="usual">The mode that new phones start with.</param>
        public DeviceBook(string path = null, ModeSync usual = null)
        {
            this.path = path;
            this.usual = usual ?? new ModeSync(ConnectionMode.Automatic, false, delegate { });
            try
            {
                if (path != null && File.Exists(path) && !Read(File.ReadAllLines(path)))
                {
                    Log.Write("Some of the saved phones couldn't be read. The old file is now " + path + ".damaged.");
                    File.Copy(path, path + ".damaged", true);
                }
            }
            catch (IOException e) { isUnreadable = Fail(e); }
            catch (UnauthorizedAccessException e) { isUnreadable = Fail(e); }
        }

        public static string DefaultPath
        {
            get { return Pairings.PathOf("devices"); }
        }

        public Device[] Devices { get { lock (gate) return devices.ToArray(); } }

        /// <summary>What counts for phones that aren't known.</summary>
        public ModeSync Usual { get { return usual; } }

        /// <summary>Phones make up their own id. What stands in for one until it's known looks different.</summary>
        public static bool IsId(string text)
        {
            return text.Length == 2 * IdSize && text.All(Uri.IsHexDigit);
        }

        /// <summary>Which phone this connection belongs to, as one can have several.</summary>
        public string DeviceOf(string connection)
        {
            string phone;
            lock (gate) return cables.TryGetValue(connection, out phone) ? phone : connection.Replace(Wired.TetherPrefix, "");
        }

        /// <summary>The phone on this connection, or null if it isn't known.</summary>
        public Device Find(string connection)
        {
            string id = DeviceOf(connection);
            lock (gate) return devices.FirstOrDefault(d => d.Id == id);
        }

        /// <summary>Whether this phone was on a connection of this kind since the app started.</summary>
        public bool WasOn(string id, string prefix)
        {
            lock (gate) return id.StartsWith(prefix) || cables.Any(c => c.Value == id && c.Key.StartsWith(prefix));
        }

        /// <summary>The id of the phone on this cable, or null while it isn't known.</summary>
        /// <param name="serial">Its serial number on USB, which can be known before the phone said anything.</param>
        public string WhoIs(string connection, string serial)
        {
            Device device = Find(connection);
            lock (gate) device = device ?? devices.FirstOrDefault(d => d.Serial != null && d.Serial == serial);
            return device == null ? null : device.Id;
        }

        public ConnectionMode ModeOf(string connection)
        {
            if (IsRemoved(connection)) return ConnectionMode.Plain; // So nothing of this app is used for it.
            Device device = Find(connection);
            return (device == null ? usual : device.Modes).Mode;
        }

        /// <summary>The mode of a phone on the cable that hasn't said anything yet.</summary>
        public ConnectionMode ModeOfSerial(string serial)
        {
            if (RemovedOn(serial) != null) return ConnectionMode.Plain;
            lock (gate)
            {
                Device device = string.IsNullOrEmpty(serial) ? null : devices.FirstOrDefault(d => d.Serial == serial);
                return (device == null ? usual : device.Modes).Mode;
            }
        }

        /// <summary>Which of these phones on the cable this can be. If it's not known, all that don't belong to another.</summary>
        /// <param name="device">Null if no phone is known.</param>
        /// <param name="serials">Empty for one without a serial number.</param>
        public List<string> SerialsFor(Device device, IEnumerable<string> serials)
        {
            string own = device == null ? null : device.Serial;
            lock (gate) return serials.Where(s => own == null ? devices.All(d => d.Serial != s) : s == own).ToList();
        }

        /// <summary>Returns the phone with this id, which can be a new one.</summary>
        /// <param name="name">Null to leave it as it is.</param>
        public Device Add(string id, string name)
        {
            Device device, merged = Devices.FirstOrDefault(d => d.Merged.Contains(id));
            bool isOther = merged != null && IsPlaying(merged.Id); // Both are here, even if there's no place for this one.
            lock (gate)
            {
                device = devices.FirstOrDefault(d => d.Id == id);
                string clean = name == null ? null : name.Replace('\r', ' ').Replace('\n', ' ');
                if (device != null && (clean == null || clean == device.Name)) return device;
                if (device == null)
                {
                    Device back = removed.Concat(forgotten).FirstOrDefault(d => d.Id == id || d.Merged.Contains(id));
                    removed.RemoveAll(d => d.Id == id || d.Merged.Contains(id));
                    forgotten.RemoveAll(d => d.Id == id || d.Merged.Contains(id));
                    foreach (Device other in devices.Where(d => d.Merged.Contains(id)))
                    {
                        clean = clean ?? other.Name;
                        other.Merged = other.Merged.Where(m => m != id).ToArray();
                    }
                    devices.Add(device = Make(id, usual.Mode, usual.IsNew));
                    // Without its serial number, its cable would count as that of a new phone, which can be taken for WinUSB.
                    if (back != null && devices.All(d => d.Serial != back.Serial)) device.Serial = back.Serial;
                    if (back != null) clean = clean ?? back.Name; // On the cable it can't say that.
                    if (back != null && devices.All(d => d.Bluetooth != back.Bluetooth)) device.Bluetooth = back.Bluetooth; // Nor that.
                    if (isOther) device.Others = new[] { merged.Id };
                    usual.Delivered(); // Only the first phone is told what was chosen before any was there.
                }
                device.Name = clean ?? device.Name;
            }
            Save();
            return device;
        }

        /// <summary>
        /// Says which phone is on this connection. Until v1.3, that wasn't known on Bluetooth, so what stood in for it goes, and
        /// what was chosen there counts for the phone.
        /// </summary>
        /// <param name="name">Only used if it has none yet.</param>
        /// <param name="isTablet">Null if it didn't say.</param>
        /// <param name="wantsBack">Whether the user asked for it on the phone, after it was removed here.</param>
        public void Identify(string connection, string id, string name, bool? isTablet = null, bool wantsBack = false)
        {
            if (StaysAway(connection, id, wantsBack)) return;
            Device old, device;
            string same;
            bool isFresh;
            lock (gate)
            {
                cables[connection] = id;
                old = devices.FirstOrDefault(d => d.Id == connection);
                if (old != null) devices.Remove(old);
                device = devices.FirstOrDefault(d => d.Id == id);
                isFresh = device == null;
                same = devices.Where(d => d.Id != id && d.Bluetooth == connection).Select(d => d.Id).FirstOrDefault();
            }
            device = Add(id, device == null || device.Name == null || device.Name == Unnamed ? name : null);
            SetKind(device, isTablet);
            bool isKnownThere = device.Bluetooth == connection;
            device.Bluetooth = connection;
            if (old != null && old.Modes.IsNew && !device.Modes.IsNew) device.Modes.Pick(old.Modes.Mode);
            if (same != null && !IsPlaying(same)) Replace(same, id, isFresh);
            else if (old != null || !isKnownThere) Save();
        }

        /// <summary>Where this phone comes in the user's order, from 0, or -1 if it isn't known.</summary>
        public int RankOf(string id)
        {
            lock (gate) return devices.FindIndex(d => d.Id == id);
        }

        /// <summary>Puts these phones in this order. The others stay where they are.</summary>
        public void Arrange(IEnumerable<string> ids)
        {
            lock (gate)
            {
                List<Device> wanted = ids.Select(id => devices.FirstOrDefault(d => d.Id == id)).Where(d => d != null).ToList();
                List<int> places = wanted.Select(d => devices.IndexOf(d)).OrderBy(i => i).ToList();
                if (places.SequenceEqual(wanted.Select(d => devices.IndexOf(d)))) return;
                for (int i = 0; i < places.Count; i++) devices[places[i]] = wanted[i];
            }
            Save();
        }

        /// <summary>
        /// The user doesn't want this phone here any more, whatever connection it uses. It's back once the user asks for that on
        /// the phone, pairs it, or adds a phone here. Older versions of its app can't say who they are, so those come back.
        /// </summary>
        public void Remove(string id)
        {
            lock (gate)
            {
                Device device = devices.FirstOrDefault(d => d.Id == id);
                if (device == null) return;
                if (IsId(id))
                {
                    devices.Remove(device); // What still uses it keeps pointing there.
                    removed.Add(device);
                }
            }
            if (IsId(id)) Save();
            else Forget(id);
        }

        /// <summary>Whether the phone on this connection was removed. Nothing it says counts then.</summary>
        public bool IsRemoved(string connection)
        {
            if (MayReturn) return false;
            string id = DeviceOf(connection);
            lock (gate) return devices.All(d => d.Id != id) && removed.Any(d => d.Id == id || d.Merged.Contains(id) || d.Bluetooth == connection);
        }

        /// <summary>How the phone with this Bluetooth connection was used last, also if it was removed, or null if it isn't known.</summary>
        public ConnectionMode? ModeOnBluetooth(string connection)
        {
            lock (gate) return devices.Concat(removed).Where(d => d.Bluetooth == connection).Select(d => (ConnectionMode?)d.Modes.Mode).FirstOrDefault();
        }

        /// <summary>The removed phone with this serial number, or null.</summary>
        Device RemovedOn(string serial)
        {
            if (MayReturn || string.IsNullOrEmpty(serial) || !IsOwnSerial(serial)) return null;
            lock (gate) return devices.Any(d => d.Serial == serial) ? null : removed.FirstOrDefault(d => d.Serial == serial);
        }

        /// <summary>Before a phone on the cable says who it is, its serial number can tell that it was removed.</summary>
        public void Recognise(string connection, string serial)
        {
            Device device = RemovedOn(serial);
            if (device != null && Find(connection) == null) lock (gate) cables[connection] = device.Id;
        }

        bool StaysAway(string connection, string id, bool wantsBack)
        {
            lock (gate)
            {
                if (wantsBack || MayReturn || devices.Any(d => d.Id == id) || removed.All(d => d.Id != id && !d.Merged.Contains(id))) return false;
                cables[connection] = id;
                return true;
            }
        }

        /// <summary>If it's still connected, it's back as soon as it says something.</summary>
        public void Forget(string id)
        {
            lock (gate)
            {
                Device device = devices.FirstOrDefault(d => d.Id == id);
                if (device == null) return;
                devices.Remove(device);
                if (IsId(id)) forgotten.Add(device);
                foreach (string connection in cables.Where(c => c.Value == id).Select(c => c.Key).ToList()) cables.Remove(connection);
            }
            Save();
        }

        /// <summary>
        /// Phones with the same name become one entry, as reinstalling the app can give a phone another id. Two that play at once
        /// are two phones, from then on. Until then one that was merged by mistake is back as soon as it connects.
        /// </summary>
        public void MergeDoubles()
        {
            foreach (Device device in Devices.Where(d => IsPlaying(d.Id))) TakeOver(device.Id, false);
        }

        /// <summary>This phone is here now, so it gets the place of its old entries. One that's in use is another phone, from then on.</summary>
        /// <param name="isFresh">Whether nothing was chosen for it yet.</param>
        public void TakeOver(string id, bool isFresh)
        {
            Device device = Find(id);
            if (device == null || device.Name == null || device.Name == Unnamed) return;
            foreach (Device old in Devices.Where(d => d != device && d.Name == device.Name && !AreTwo(d, device)))
            {
                if (!IsPlaying(old.Id)) Replace(old.Id, id, isFresh, false);
                else
                {
                    lock (gate) device.Others = device.Others.Concat(new[] { old.Id }).ToArray();
                    Save();
                }
            }
        }

        static bool AreTwo(Device one, Device other)
        {
            return one.Others.Contains(other.Id) || other.Others.Contains(one.Id) || one.Serial != null && other.Serial != null && one.Serial != other.Serial
                || one.Bluetooth != null && other.Bluetooth != null && one.Bluetooth != other.Bluetooth;
        }

        /// <summary>Whether this phone is part of another entry, although it's still paired.</summary>
        public bool IsMerged(string id)
        {
            return Devices.Any(d => d.Merged.Contains(id));
        }

        /// <summary>It's the same phone, so there's only one entry from now on, where the first of them was.</summary>
        /// <param name="isFresh">Whether nothing was chosen for the new one yet. What was chosen for the old one counts then.</param>
        /// <param name="isSure">If not, the old one stays paired, and what's known about its connections isn't taken.</param>
        public void Replace(string old, string id, bool isFresh = true, bool isSure = true)
        {
            Device before, device;
            lock (gate)
            {
                before = devices.FirstOrDefault(d => d.Id == old);
                device = devices.FirstOrDefault(d => d.Id == id);
                if (before == null || device == null || before == device) return;
                int place = Math.Min(devices.IndexOf(before), devices.IndexOf(device));
                devices.Remove(before);
                devices.Remove(device);
                devices.Insert(place, device);
                foreach (string connection in cables.Where(c => c.Value == old).Select(c => c.Key).ToList())
                {
                    if (isSure) cables[connection] = id;
                    else cables.Remove(connection);
                }
                device.Name = device.Name ?? before.Name;
                device.Merged = device.Merged.Concat(before.Merged).Concat(isSure ? new string[0] : new[] { old }).Where(m => m != id).Distinct().ToArray();
                device.Others = device.Others.Concat(before.Others).Where(o => o != id && o != old).Distinct().ToArray();
                foreach (Device other in devices.Where(d => d != device && d.Others.Contains(old))) other.Others = other.Others.Concat(new[] { id }).Distinct().ToArray();
                if (isSure)
                {
                    device.Serial = device.Serial ?? before.Serial;
                    device.Bluetooth = device.Bluetooth ?? before.Bluetooth;
                }
            }
            if (isFresh) device.OpensApp = before.OpensApp;
            if (isFresh) device.Modes.Let(before.Modes.MayMoveUp, before.Modes.MayMoveDown);
            if (isFresh && !device.Modes.IsNew && device.Modes.Mode != before.Modes.Mode) device.Modes.Pick(before.Modes.Mode);
            Save();
            Log.Write("The same phone as before, so it keeps its place in the list.", id);
            if (isSure) OnReplaced(old);
        }

        /// <summary>Some makers give every phone the same one, so it says nothing.</summary>
        static bool IsOwnSerial(string serial)
        {
            return serial.Length >= 6 && serial.Distinct().Count() > 2 && !"0123456789ABCDEF".StartsWith(serial.ToUpperInvariant()) && serial.ToLowerInvariant() != "unknown";
        }

        /// <summary>The next phone on this connection can be another one.</summary>
        public void Reopened(string connection)
        {
            lock (gate) cables.Remove(connection);
        }

        /// <summary>For phones on the network, which have an id. Ignores what isn't a valid state.</summary>
        public void Hear(string id, byte[] state)
        {
            if (!ModeSync.IsState(state)) return;
            Device device = Add(DeviceOf(id), null);
            SetKind(device, ModeSync.IsTablet(state[2]));
            device.Modes.Hear(state);
        }

        /// <summary>The user chose whether plugging it in opens Padoru there.</summary>
        public void LetOpen(Device device, bool opensApp)
        {
            device.OpensApp = opensApp;
            Save();
        }

        /// <param name="isTablet">Null if it didn't say.</param>
        void SetKind(Device device, bool? isTablet)
        {
            if (isTablet == null || isTablet == device.IsTablet) return;
            device.IsTablet = isTablet.Value;
            Save();
        }

        /// <summary>What to tell the phone on this connection.</summary>
        public byte[] StateFor(string connection)
        {
            if (IsRemoved(connection)) return ModeSync.RemovedState;
            Device device = Find(connection);
            return (device == null ? usual : device.Modes).State(IsReplaced(connection));
        }

        /// <summary>
        /// The same for the cable. The network has its own, signed. While it isn't known who's there, this only gets the phone
        /// to answer who it is: an old mode never replaces the phone's own.
        /// </summary>
        public byte[] CableMessage(string connection)
        {
            byte[] state = Find(connection) == null && !IsRemoved(connection) ? new byte[] { (byte)ConnectionMode.Plain, 0, 0 } : StateFor(connection);
            return new byte[] { (byte)'P', (byte)'a', (byte)'d', 1, MessageType }.Concat(state).ToArray();
        }

        /// <summary>The phone also says which one it is. Returns false if this is another message.</summary>
        /// <param name="serial">Its serial number on USB, or null if that isn't known here.</param>
        /// <param name="mayBeOld">Whether the phone doesn't take anything. What it said can then have waited in the cable for long.</param>
        public bool HearCable(string connection, byte[] message, string serial = null, bool mayBeOld = false)
        {
            if (message.Length != HeaderSize + StateSize + IdSize || message[0] != 'P' || message[1] != 'a' || message[2] != 'd' || message[3] != 1
                || message[4] != MessageType) return false;
            byte[] state = message.Skip(HeaderSize).Take(StateSize).ToArray();
            if (!ModeSync.IsState(state)) return false;
            string id = BitConverter.ToString(message, HeaderSize + StateSize).Replace("-", "").ToLowerInvariant();
            bool isFresh;
            if (StaysAway(connection, id, ModeSync.WantsBack(state[2]) && !mayBeOld)) return true;
            lock (gate)
            {
                cables[connection] = id;
                isFresh = devices.All(d => d.Id != id);
            }
            Device device = Add(id, null);
            if (!string.IsNullOrEmpty(serial) && device.Serial != serial)
            {
                List<Device> others;
                lock (gate) others = devices.Where(d => d.Serial == serial).ToList();
                device.Serial = serial;
                foreach (Device other in others)
                {
                    // After reinstalling the app, a phone can have another id.
                    if (IsOwnSerial(serial) && !IsPlaying(other.Id) && (device.Name == null || other.Name == null || device.Name == other.Name)) Replace(other.Id, id, isFresh);
                    else other.Serial = null;
                }
                Save();
            }
            SetKind(device, ModeSync.IsTablet(state[2]));
            // Then the connection in use says it too, and an old one would interrupt that.
            if (!mayBeOld || !IsPlaying(id)) device.Modes.Hear(state);
            return true;
        }

        Device Make(string id, ConnectionMode mode, bool isNew, bool mayMoveUp = true, bool mayMoveDown = true)
        {
            bool isMade = false; // Nothing to save until then.
            Device device = new Device(id, mode, isNew, () => { if (isMade) Save(); });
            device.Modes.Let(mayMoveUp, mayMoveDown);
            isMade = true;
            device.Modes.OnAdopted = before => OnAdopted(device, before);
            return device;
        }

        void Save()
        {
            if (path == null || isUnreadable) return; // Or the phones in it would be lost.
            string[] lines;
            long number;
            lock (gate)
            {
                lines = devices.Concat(removed).Concat(forgotten).Select(d => string.Join(" ", d.Id, (int)d.Modes.Mode, MoreOf(d),
                    d.Serial == null || d.Serial.Any(char.IsWhiteSpace) ? None : d.Serial, d.Name)).ToArray();
                number = ++saves;
            }
            lock (saving) // Not the other one, as the window needs that all the time and a disk can be slow.
            {
                if (number < saved) return; // Something newer was faster.
                saved = number;
                SafeFile.TryWrite(path, lines, "the known phones");
            }
        }

        string MoreOf(Device device)
        {
            string[] all = new[] { device.Modes.IsNew ? New : null, device.Modes.MayMoveUp ? null : NotUp, device.Modes.MayMoveDown ? null : NotDown, device.Bluetooth, device.IsTablet ? Tablet : null, device.OpensApp ? Opens : null, removed.Contains(device) ? Removed : null, forgotten.Contains(device) ? Forgotten : null }.Concat(device.Others.Select(o => Not + o)).Concat(device.Merged.Select(m => Was + m)).ToArray();
            return all.All(m => m == null) ? None : string.Join(",", all.Where(m => m != null));
        }

        /// <summary>Returns false if something in it isn't right. The rest still counts.</summary>
        bool Read(string[] lines)
        {
            bool isGood = true;
            foreach (string[] parts in lines.Select(l => l.Split(new[] { ' ' }, 5)))
            {
                int mode;
                if (parts.Length == 5 && (IsId(parts[0]) || parts[0].StartsWith(Wired.BluetoothPrefix)) && int.TryParse(parts[1], out mode)
                    && Enum.IsDefined(typeof(ConnectionMode), mode) && devices.All(d => d.Id != parts[0]))
                {
                    string[] more = parts[2].Split(',');
                    Device device = Make(parts[0], (ConnectionMode)mode, more.Contains(New), !more.Contains(NotUp), !more.Contains(NotDown));
                    device.Bluetooth = more.FirstOrDefault(m => m.StartsWith(Wired.BluetoothPrefix));
                    device.IsTablet = more.Contains(Tablet);
                    device.OpensApp = more.Contains(Opens);
                    device.Others = more.Where(m => m.StartsWith(Not)).Select(m => m.Substring(Not.Length)).ToArray();
                    device.Merged = more.Where(m => m.StartsWith(Was)).Select(m => m.Substring(Was.Length)).ToArray();
                    device.Serial = parts[3] == None ? null : parts[3];
                    device.Name = parts[4] == "" ? null : parts[4];
                    (more.Contains(Removed) ? removed : more.Contains(Forgotten) ? forgotten : devices).Add(device);
                }
                else isGood = false;
            }
            return isGood;
        }

        static bool Fail(Exception e)
        {
            Log.Write("Couldn't read the known phones: " + e.Message);
            return true;
        }
    }
}
