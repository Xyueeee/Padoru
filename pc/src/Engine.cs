using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;

namespace Padoru
{
    /// <summary>How the app asks the user something. Only for the window's own thread. Each waits for the answer.</summary>
    interface IAsk
    {
        void Tell(string text);

        /// <param name="yes">What the button says that agrees.</param>
        bool Confirm(string text, string yes);

        /// <summary>Asks for the code on a phone. Null if <see cref="StopAskingCode"/> was called.</summary>
        bool? AskCode(string phone, string code);

        void StopAskingCode();
    }

    /// <summary>
    /// Everything that runs behind the window: all connections, the virtual controllers, and which phones are known. Works on
    /// its own threads.
    /// </summary>
    sealed class Engine
    {
        const int RetryMs = 50, TendMs = 250, PlacesMs = 5000, MaxTries = 8, StopMs = 3000;
        const int NamesMs = 5000;
        const string NoId = "0000000000000000"; // Only Wi-Fi needs a real one.
        public const string AllTaken = "Another phone was refused, as most games only see 4 controllers, external ones included. Remove one first.";
        const string GaveUp = "Another controller joined, so the last phone lost its place. Most games only see 4 in total.";

        readonly Action<Action> post;
        readonly IAsk ask;
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly Watcher watcher = new Watcher();
        readonly Questions questions = new Questions(); // Only used by the window's thread.
        readonly object statusGate = new object();
        Thread worker;
        volatile Players players;
        volatile Pairings pairings;
        volatile WifiHost host;
        volatile WifiLink wifi;

        /// <summary>On which networks this PC may show up.</summary>
        public readonly NetworkBook NetworkBook = new NetworkBook(Padoru.NetworkBook.DefaultPath);
        volatile UsbPhones usb;
        volatile bool isSettingUp;
        volatile string[] here = new string[0]; // The phones from when the user started that, by id.
        volatile BluetoothPhones bluetooth;
        volatile Func<string, bool> held; // Tells which phones the cable is being set up for, by serial number. Null if none.
        volatile Exception failure; // Of something that all phones need.
        volatile string status = "Starting...", described;
        volatile bool closing, needsDriver;
        volatile List<Controller> others = new List<Controller>();
        readonly Dictionary<string, Controller> known = new Dictionary<string, Controller>(); // By path. Only used by the keeper, like the next one.
        long placesMs;
        long namedMs;

        /// <summary>The layouts that phones keep here.</summary>
        public readonly Backups Backups = new Backups(Backups.DefaultFolder);

        /// <summary>The test of one connection, for the window.</summary>
        public readonly Latency Latency;

        public readonly DeviceBook Book = new DeviceBook(DeviceBook.DefaultPath, ModeSync.Load());

        /// <param name="post">Does something on the window's thread, later.</param>
        public Engine(Action<Action> post, IAsk ask)
        {
            this.post = post;
            this.ask = ask;
            Latency = new Latency(() => clock.Elapsed.TotalMilliseconds);
            Log.NameOf = id =>
            {
                Device device = Book.Devices.FirstOrDefault(d => d.Id == id);
                return device == null ? null : NameOf(device);
            };
        }

        /// <summary>What's going on, in a few lines.</summary>
        public string Status { get { return status; } }

        /// <summary>Whether nothing works until the user installed the driver.</summary>
        public bool NeedsDriver { get { return needsDriver; } }

        /// <summary>Whether the cable is being set up.</summary>
        public bool IsChangingCable { get { return held != null; } }

        /// <summary>Whether the user is setting up a cable now, which needs an answer from Padoru on the phone.</summary>
        public bool IsSettingUp
        {
            get { return isSettingUp; }
            set
            {
                UsbPhones current = usb;
                if (value && !isSettingUp)
                {
                    here = Book.Devices.Select(d => d.Id).ToArray();
                    if (current != null) current.LookAgain();
                }
                isSettingUp = value;
            }
        }

        /// <summary>Whether the phone with this serial number was added since <see cref="IsSettingUp"/>.</summary>
        bool IsNew(string serial)
        {
            string[] before = here;
            return IsSettingUp && serial != "" && Book.Devices.Any(d => d.Serial == serial && !before.Contains(d.Id));
        }

        /// <summary>Controllers that aren't from this app. Replaced, never changed.</summary>
        public List<Controller> Others { get { return others; } }

        /// <summary>All of this app's virtual controllers.</summary>
        public List<Player> Now()
        {
            Players current = players;
            return current == null ? new List<Player>() : current.Now();
        }

        /// <summary>The virtual controllers that a phone uses right now.</summary>
        public List<Player> Active() { return Now().Where(p => p.Connection != null).ToList(); }

        public static string NameOf(Device device) { return device.Name ?? "Phone"; }

        /// <summary>Whether this phone has to pair again after it was removed.</summary>
        public bool IsPaired(string id)
        {
            Pairings current = pairings;
            return current != null && current.Names.ContainsKey(id);
        }

        public bool IsStuck(Device device)
        {
            UsbPhones cable = usb;
            return cable != null && cable.IsStuck(device.Serial);
        }

        /// <summary>Whether a phone is plugged in that was never set up for WinUSB.</summary>
        public bool IsNewOnCable
        {
            get
            {
                UsbPhones cable = usb;
                return cable != null && cable.NeedsSetup;
            }
        }

        /// <summary>See <see cref="Players.Look"/>.</summary>
        public byte[] Look(int place, out int[] presses)
        {
            Players current = players;
            presses = null;
            return current == null ? null : current.Look(place, out presses);
        }

        /// <summary>See <see cref="Players.IsUsed"/>.</summary>
        public bool IsUsed(int place)
        {
            Players current = players;
            return current != null && current.IsUsed(place);
        }

        /// <summary>Moves a phone to another place, and remembers the order.</summary>
        public bool Move(int from, int to)
        {
            Players current = players;
            return current != null && current.Move(from, to);
        }

        /// <summary>The free place that a phone is about to move to, or 0.</summary>
        public int Target
        {
            get
            {
                Players current = players;
                return current == null ? 0 : current.Target;
            }
        }

        public void Start() { StartWorker(Run); }

        /// <summary>Lets go of everything. Waits until the virtual controllers are gone, but not forever.</summary>
        public void Stop()
        {
            closing = true;
            // First, as ending this app in Task Manager only leaves it a moment, and phones on the cable would be stuck.
            UsbPhones cable = usb;
            if (cable != null) cable.Leave();
            bool isDone = worker == null || !worker.IsAlive || worker.Join(StopMs);
            if (isDone) watcher.Dispose(); // Otherwise it also says goodbye to the phones, once this app is gone.
        }

        void StartWorker(ThreadStart work)
        {
            worker = new Thread(work) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
            worker.Start();
        }

        public void InstallDriver()
        {
            needsDriver = false;
            StartWorker(delegate
            {
                SetStatus("Installing the driver...\nFollow the steps in its window.");
                try
                {
                    using (var installer = new DriverInstaller()) installer.Run();
                }
                catch (Exception e)
                {
                    SetStatus("Couldn't install the driver.\n" + e.Message);
                    needsDriver = true;
                    return;
                }
                Run(); // Asks again if the driver still isn't there.
            });
        }

        void Run()
        {
            while (!closing)
            {
                try
                {
                    Play();
                    return;
                }
                catch (DriverMissingException)
                {
                    SetStatus("Padoru needs the ViGEmBus driver to act as an XInput (Xbox) controller.\nYou only install it once.");
                    needsDriver = true;
                    return;
                }
                catch (Exception e)
                {
                    SetStatus("The virtual XInput controller isn't working. Trying again...\n" + e.Message);
                }
                Pause(30);
            }
        }

        void Pause(int tenths)
        {
            for (int i = 0; i < tenths && !closing; i++) Thread.Sleep(100);
        }

        void Play()
        {
            failure = null;
            if (KeepsOne()) SetStatus("Starting the virtual XInput controller...");
            using (var over = new ManualResetEvent(false))
            using (var current = new Players(() => new VirtualXbox(() => closing || over.WaitOne(0)), CountOthers, Book.DeviceOf, Describe,
                () => clock.ElapsedMilliseconds, KeepsOne, Book.RankOf))
            {
                players = current;
                current.Moved += (from, to) =>
                {
                    Book.Arrange(Active().Select(p => Book.DeviceOf(p.Connection)));
                    Log.Write("Player " + from + " is player " + to + " now, chosen here.");
                };
                Thread keeper = null;
                try
                {
                    current.Tend();
                    keeper = new Thread(() => Keep(current, over)) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
                    keeper.Start();
                    Connect(current);
                }
                finally
                {
                    players = null;
                    over.Set();
                    if (keeper != null) keeper.Join();
                }
            }
        }

        /// <summary>Looks after the virtual controllers, on its own thread, as Windows can take long to add one.</summary>
        void Keep(Players current, WaitHandle over)
        {
            var visits = new Visits();
            try
            {
                for (int waited = 0; !over.WaitOne(RetryMs); waited += RetryMs)
                {
                    current.Retry();
                    if (waited % TendMs != 0) continue;
                    // Games see a plain controller by itself, so it won't need its place.
                    foreach (Device plain in Book.Devices.Where(d => d.Modes.Mode == ConnectionMode.Plain)) current.Release(plain.Id);
                    current.Tend();
                    Book.MergeDoubles();
                    foreach (var change in visits.Changes(current.Now(), Book.DeviceOf, Wired.ConnectionOf)) Log.Write(change.Value, change.Key);
                }
            }
            catch (Exception e)
            {
                failure = e;
            }
        }

        /// <summary>Next to a plain controller, another one that does nothing would only confuse games.</summary>
        bool KeepsOne()
        {
            BluetoothPhones phones = bluetooth;
            if (phones != null && phones.IsPlainThere) return false;
            Device[] all = Book.Devices;
            return all.Length == 0 ? Book.Usual.Mode != ConnectionMode.Plain : all.Any(d => d.Modes.Mode != ConnectionMode.Plain);
        }

        int CountOthers()
        {
            try
            {
                List<string> paths = Controllers.Others();
                bool isChanged = !paths.OrderBy(p => p).SequenceEqual(known.Keys.OrderBy(p => p));
                // A new one has no number at first. Windows can also give one another number later, which is rare.
                if (!isChanged && known.Values.All(c => c.Place > 0) && clock.ElapsedMilliseconds - placesMs < PlacesMs) return known.Count;
                placesMs = clock.ElapsedMilliseconds;
                foreach (string gone in known.Keys.Except(paths).ToList()) known.Remove(gone);
                foreach (string path in paths)
                    known[path] = new Controller { Name = known.ContainsKey(path) ? known[path].Name : Controllers.NameOf(path), Place = Controllers.PlaceOf(path) ?? 0 };
                others = known.Values.ToList();
                if (isChanged) Log.Write("Other controllers: " + (known.Count == 0 ? "none" : string.Join(", ", known.Values.Select(c => c.Name))) + ".");
            }
            catch (Exception e) // Windows' device list can change at any time. The next look may work.
            {
                Log.Write("Other controllers: " + e.Message);
            }
            return known.Count;
        }

        /// <summary>Takes input from every connection until the app closes or something fails.</summary>
        void Connect(Players current)
        {
            // What isn't taken counts as gone, so a connection that's no longer wanted lets go.
            var handover = new Handover(() => clock.ElapsedMilliseconds);
            var links = new LinkLog(() => clock.ElapsedMilliseconds, Log.Write);
            Action<string, byte[]> report = (phone, input) =>
            {
                Latency.Heard(phone, input); // First, as it takes the time.
                if (Book.IsRemoved(phone)) input = null;
                string device = Book.DeviceOf(phone);
                bool isTaken = input != null && handover.Takes(device, Book.ModeOf(phone), phone);
                if (input == null) handover.LetGo(device, phone);
                links.Heard(phone, device, input != null, isTaken);
                current.Report(phone, input, isTaken);
                Latency.Delivered(phone);
            };
            Func<string, bool> isRefused = phone => current.RefusalOf(phone) != Refusal.None;
            bool lacksAdmin = !Admin.IsAdmin; // Can't change while this runs.
            Func<string, Feedback> feedback = phone =>
            {
                Motors motors = current.MotorsOf(phone);
                return new Feedback(current.PlaceOf(phone), motors.Large, motors.Small, lacksAdmin);
            };
            Book.IsReplaced = isRefused;
            Book.IsPlaying = id => current.Now().Any(p => p.Connection != null && Book.DeviceOf(p.Connection) == id);
            described = null;
            Describe();
            using (wifi = StartWifi(report, feedback))
            using (new BluetoothEntries(a => IsOnBluetooth(b => b.IsTalking(a)), WorksAlone, a => IsOnBluetooth(b => b.HasLeft(a))))
            using (bluetooth = new BluetoothPhones(Book, report, isRefused, feedback, Latency))
            using (var midi = new MidiPhones(pairings == null ? NoId : pairings.PcId, Book, report, IsMidiHeld, feedback, Latency))
            using (usb = new UsbPhones(pairings == null ? NoId : pairings.PcId, Book, report, watcher.Tell, IsOffCable, handover, s => IsSettingUp || Book.Devices.Any(d => d.Serial == s && d.OpensApp), s => s != "" && Book.Devices.Any(d => d.Serial == s && HasOtherWay(d)), IsNew, Strangers, feedback, Latency, Backups))
            {
                usb.Hold(held);
                while (!closing)
                {
                    NamePhones();
                    Describe(); // Tethering can come and go, and the mode can change.
                    if (failure is DriverMissingException) throw new DriverMissingException();
                    if (failure != null) throw new IOException(failure.Message, failure);
                    Pause(10);
                }
            }
        }

        bool IsOnBluetooth(Func<BluetoothPhones, bool> what)
        {
            BluetoothPhones phones = bluetooth;
            return phones != null && what(phones);
        }

        /// <summary>Whether games use the phone with this Bluetooth address by itself. So does one that was never used with this app.</summary>
        bool WorksAlone(string address)
        {
            ConnectionMode? mode = Book.ModeOnBluetooth(Wired.BluetoothPrefix + address);
            return mode == null || mode == ConnectionMode.Plain;
        }

        /// <summary>Whether this phone is connected in another way than its cable, by its serial number.</summary>
        bool IsOffCable(string serial)
        {
            return serial != "" && Active().Where(p => !p.Connection.StartsWith(Wired.UsbPrefix)).Select(p => Book.Find(p.Connection)).Any(d => d != null && d.Serial == serial);
        }

        /// <summary>
        /// Phones that are connected in another way and may use the cable, but it isn't known which one is theirs. One that the user
        /// set to WinUSB doesn't play over the network, but still says so there.
        /// </summary>
        ICollection<string> Strangers()
        {
            WifiHost network = host;
            IEnumerable<string> there = Active().Select(p => p.Connection).Where(c => !c.StartsWith(Wired.UsbPrefix));
            if (network != null) there = there.Concat(network.Present());
            return there.Select(Book.Find).Where(d => d != null && d.Serial == null && UsbPhones.MayInvite(d.Modes.Mode, false)).Select(d => d.Id + d.Modes.Mode)
                .Distinct().ToList();
        }

        /// <summary>Whether this phone can connect without its cable.</summary>
        public bool HasOtherWay(Device device) { return device.Bluetooth != null || IsPaired(device.Id); }

        /// <summary>Phones on the cable don't say what they're called, but Windows may know.</summary>
        void NamePhones()
        {
            // While a phone uses WinUSB, Windows doesn't say its name, so this looks again later. Not all the time, as that takes long.
            bool isDue = clock.ElapsedMilliseconds - namedMs >= NamesMs;
            if (isDue) namedMs = clock.ElapsedMilliseconds;
            foreach (Device device in Book.Devices.Where(d => d.Serial != null && (d.Name == null || isDue && d.Name == DeviceBook.Unnamed)))
                Book.Add(device.Id, UsbSetup.NameOf(device.Serial) ?? DeviceBook.Unnamed);
        }

        /// <summary>Whether something else needs this phone, which is in MIDI mode.</summary>
        bool IsMidiHeld(string serial)
        {
            Func<string, bool> isHeld = held;
            UsbPhones cable = usb;
            return isHeld != null && isHeld(serial) || cable != null && cable.IsTakingMidi(serial);
        }

        /// <summary>Says what's connected, unless nothing changed, as another message may be there since.</summary>
        public void Describe()
        {
            if (held != null) return; // That says what's going on until it's done.
            List<Player> active = Active();
            Players current = players;
            WifiLink link = wifi;
            BluetoothPhones phones = bluetooth;
            Device first = Book.Devices.FirstOrDefault();
            ConnectionMode mode = phones != null && phones.IsPlainThere ? ConnectionMode.Plain : Book.Devices.Length == 1 ? first.Modes.Mode
                : first == null ? Book.Usual.Mode : ConnectionMode.Automatic;
            string text = active.Count == 0 ? ModeSync.Waiting(mode, link == null || !link.IsCableThere)
                : (active.Count == 1 ? "1 phone connected.\n" : active.Count + " phones connected.\n")
                    + string.Join(", ", active.Select(p => "P" + p.Place + ": " + Wired.ConnectionOf(p.Connection)));
            Refusal refusal = current == null ? Refusal.None : current.Notice;
            if (refusal != Refusal.None) text += "\n" + (refusal == Refusal.Full ? AllTaken : GaveUp);
            if (text == described) return;
            described = text;
            SetStatus(text);
        }

        /// <summary>Goes back to this status. If it said what's connected, that can be different by now.</summary>
        public void ShowAgain(string before)
        {
            if (before != described) SetStatus(before);
            else
            {
                described = null;
                Describe();
            }
        }

        public void SetStatus(string text)
        {
            lock (statusGate)
            {
                if (closing || text == status) return;
                status = text;
                Log.Write(text);
            }
        }

        /// <summary>Lets go of the phones on the cable that are being set up. The others play on.</summary>
        /// <param name="isHeld">Tells by serial number. Null for no phone.</param>
        public void Hold(Func<string, bool> isHeld)
        {
            held = isHeld;
            UsbPhones current = usb;
            if (current != null) current.Hold(isHeld);
        }

        /// <summary>After <see cref="Hold"/>, waits until those phones are really let go of.</summary>
        public void WaitUntilFree()
        {
            UsbPhones current = usb;
            if (current != null) current.WaitUntilFree();
        }

        /// <summary>Does this on the window's thread, unless the app is closing.</summary>
        public void Later(Action action)
        {
            if (!closing) post(() => { if (!closing) action(); });
        }

        /// <summary>The networks that this PC is on.</summary>
        public NetworkFacts[] Networks
        {
            get
            {
                WifiLink link = wifi;
                return link == null ? new NetworkFacts[0] : link.Networks;
            }
        }

        /// <summary>Returns null if Wi-Fi isn't possible, so that the others still work.</summary>
        WifiLink StartWifi(Action<string, byte[]> report, Func<string, Feedback> feedback)
        {
            try
            {
                pairings = LoadPairings();
                foreach (var phone in pairings.Names.Where(n => !Book.IsMerged(n.Key)).ToList()) Book.Add(phone.Key, phone.Value);
                host = new WifiHost(pairings.PcId, pairings.Keys, (id, name, code) => Later(() => AskToPair(id, name, code)), () => clock.ElapsedMilliseconds);
                Book.OnReplaced = id => Later(() => Unpair(id));
                host.OnMode = Book.Hear;
                host.OnUnpaired = id => Later(() => Forget(id));
                host.OnStartedOver = id => Later(() =>
                {
                    if (questions.Remove(id)) ask.StopAskingCode();
                });
                return new WifiLink(pairings.PcId, host, NetworkBook, report, Book.StateFor, feedback, Latency, Backups);
            }
            catch (Exception e)
            {
                SetStatus("Bluetooth works, but Wi-Fi couldn't start.\n" + e.Message);
                return null;
            }
        }

        /// <summary>Another program, such as a backup, can have the file open for a moment.</summary>
        static Pairings LoadPairings()
        {
            for (int tries = 1; ; tries++)
            {
                try
                {
                    return new Pairings(Pairings.CarryOver(Pairings.DefaultPath));
                }
                catch (IOException)
                {
                    if (tries == MaxTries) throw;
                }
                Thread.Sleep(RetryMs * tries);
            }
        }

        void AskToPair(string id, string name, string code)
        {
            questions.Add(id, name, code);
            // The window keeps working while a question is open, so more can come in meanwhile. The first call asks them all.
            Questions.Question next;
            while (!closing && (next = questions.Next()) != null)
            {
                try
                {
                    AskAbout(next.Id, next.Name, next.Code);
                }
                finally
                {
                    questions.Done();
                }
            }
        }

        void AskAbout(string id, string name, string code)
        {
            Device known = Book.Find(id);
            Log.Write("\"" + name + "\" wants to pair.");
            bool? allowed = ask.AskCode(name, code);
            if (allowed != true) Log.Write("\"" + name + "\" wasn't paired, as " + (allowed == null ? "it stopped asking." : "it was refused here."));
            if (allowed == null) return; // The phone is gone or started over, with a new code.
            if (allowed.Value) pairings.Names[id] = name; // First, as saving needs a name for every key.
            if (allowed.Value)
            {
                Book.Add(id, name);
                Book.TakeOver(id, known == null); // Before it can connect, so what was chosen is ready.
            }
            host.Answer(id, code, allowed.Value);
            if (!allowed.Value) return;
            SavePhones();
            Log.Write("Paired.", id);
            // If its app was installed again, it forgot what was chosen. A new choice on the phone still wins.
            if (known != null) known.Modes.Pick(known.Modes.Mode);
        }

        /// <summary>For an entry that's gone from the list, as it was another one's.</summary>
        void Unpair(string id)
        {
            if (pairings == null || !pairings.Names.Remove(id)) return;
            host.Unpair(id);
            SavePhones();
        }

        /// <summary>Unpairs a phone and forgets what was chosen for it, if the user agrees. Returns whether it did.</summary>
        public bool Remove(Device device)
        {
            bool isPaired = IsPaired(device.Id);
            string question = "Remove \"" + NameOf(device) + "\"?\n\n" + "It stays away on every connection until you connect it again from the phone." + (isPaired ? " Over Wi-Fi, it has to pair again." : "");
            if (!ask.Confirm(question, "Remove")) return false;
            foreach (string merged in device.Merged) Unpair(merged);
            if (isPaired && IsPaired(device.Id)) host.Unpair(device.Id, ModeSync.RemovedState);
            Forget(device.Id, true);
            return true;
        }

        /// <param name="staysAway">Whether it was removed here. If it was unpaired on the phone, it may use other connections.</param>
        void Forget(string id, bool staysAway = false)
        {
            Log.Write("Removed.", id);
            Log.Remember(id);
            if (staysAway) Book.Remove(id);
            else Book.Forget(id);
            if (pairings == null || !pairings.Names.Remove(id)) return;
            SavePhones();
        }

        void SavePhones()
        {
            try
            {
                pairings.Save();
            }
            catch (Exception e)
            {
                SetStatus("Couldn't save the paired phones, so this only lasts until Padoru closes.\n" + e.Message);
            }
        }
    }
}
