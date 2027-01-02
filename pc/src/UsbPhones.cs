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
        const int LookMs = 500, TimeoutMs = 200, BeaconMs = 300, SilentMs = 500, SwitchingMs = 5000, HelpMs = 7000, AgainMs = 5000, MaxRestarts = 5, MaxTries = 3;
        const byte ToPhone = 0x40, FromPhone = 0xC0;
        const byte GetProtocol = 51, SendText = 52, StartAccessory = 53;
        public const int ReportSize = 14;

        /// <summary>How this app introduces itself. The first two must match the phone app's usb_accessory.xml.
        /// Android shows the third as a title if Padoru isn't on the phone, and otherwise asks "Allow Padoru to access Padoru?"</summary>
        static readonly string[] Introduction =
        {
            "Padoru", "Padoru PC", "Padoru", "1", "https://github.com/Xyueeee/Padoru", "1"
        };

        /// <summary>Said before letting go of a phone. The phone app's CableProtocol.kt explains why.</summary>
        public static readonly byte[] Leaving = { (byte)'P', (byte)'a', (byte)'d', 1, 10 };

        static readonly byte[] Question = { (byte)'P', (byte)'a', (byte)'d', 1, 13 }, Answer = { (byte)'P', (byte)'a', (byte)'d', 1, 14 };
        static readonly byte[] StartOf = { (byte)'P', (byte)'a', (byte)'d', 1, 15 }, Ready = { (byte)'P', (byte)'a', (byte)'d', 1, 16 }, PartOf = { (byte)'P', (byte)'a', (byte)'d', 1, 17 };

        static readonly Func<string, bool> Nobody = delegate { return false; };

        readonly DeviceBook book;
        readonly Action<string, byte[]> onReport;
        readonly Action<IEnumerable<string>> onListening;
        readonly Func<string, Feedback> feedbackFor;
        readonly Latency latency;
        readonly Backups backups;
        readonly Handover handover;
        readonly Dictionary<string, Stopwatch> midiWaits = new Dictionary<string, Stopwatch>(); // By serial number. Only used by the finder.
        readonly Func<string, bool> isElsewhere, hasOtherWay, opensApp, isNew;
        readonly Func<ICollection<string>> strangers;
        readonly CableUse use;
        readonly HashSet<string> listening = new HashSet<string>(); // Also the lock for it.
        readonly byte[] beacon;
        readonly Dictionary<string, Thread> threads = new Dictionary<string, Thread>(); // By path. Only used by the finder.
        readonly Dictionary<string, int> tries = new Dictionary<string, int>(); // Only used by the finder, like the threads.
        readonly ConcurrentDictionary<string, int> restartsLeft = new ConcurrentDictionary<string, int>(); // By path. Full if missing.
        readonly Thread finder;
        readonly Dictionary<string, string> serials = new Dictionary<string, string>(); // By path. Only used by the finder.
        readonly ConcurrentDictionary<string, string> inUse = new ConcurrentDictionary<string, string>(); // Serial numbers, by path.
        readonly ConcurrentDictionary<string, string> stuck = new ConcurrentDictionary<string, string>(); // Serial numbers, by path.
        readonly ConcurrentDictionary<string, Stopwatch> givenBack = new ConcurrentDictionary<string, Stopwatch>(); // By serial number, since the last time.
        volatile bool closing, isLooking, needsSetup;
        volatile List<string> takingMidi = new List<string>(); // Serial numbers. Replaced, never changed.
        volatile Func<string, bool> isHeld = Nobody;

        /// <summary>
        /// Lets go of these phones, so that <see cref="UsbSetup"/> can use them. The others play on. Null for none.
        /// </summary>
        /// <param name="held">Tells by serial number, which is empty for a phone that has none.</param>
        public void Hold(Func<string, bool> held)
        {
            isHeld = held ?? Nobody;
        }

        /// <summary>
        /// Whether to change a phone with this mode to accessory mode. If it's in that already, it gets heard whatever its mode
        /// is, as it may bring a new one. It would end tethering, so when automatic, a phone that does that is left alone.
        /// </summary>
        public static bool MayInvite(ConnectionMode mode, bool isTethering)
        {
            return mode == ConnectionMode.WinUsb || mode == ConnectionMode.Automatic && !isTethering;
        }

        /// <summary>Whether a phone in MIDI mode should use WinUSB instead, which only works while nothing has its MIDI open.</summary>
        public bool IsTakingMidi(string serial) { return takingMidi.Contains(serial); }

        /// <summary>Whether a phone is plugged in that the user never set up for this, or not since turning it off.</summary>
        public bool NeedsSetup { get { return needsSetup; } }

        /// <summary>Whether this phone says something through its cable but doesn't receive anything, which only replugging it ends.</summary>
        /// <param name="serial">Its serial number on USB, or null if it isn't known.</param>
        public bool IsStuck(string serial) { return serial != null && stuck.Values.Contains(serial); }

        /// <summary>See <see cref="CableUse.LookAgain"/>.</summary>
        public void LookAgain() { use.LookAgain(); }

        /// <summary>After <see cref="Hold"/>, waits until those phones are really let go of.</summary>
        public void WaitUntilFree()
        {
            for (int waited = 0; waited < SwitchingMs + HelpMs && (isLooking || inUse.Values.Any(isHeld)); waited += TimeoutMs) Thread.Sleep(TimeoutMs);
        }

        /// <param name="onReport">Called with a phone's id and its report, or null once it goes quiet.</param>
        /// <param name="onListening">Called with the paths of all phones that this listens to, whenever that changes.</param>
        /// <param name="isElsewhere">Whether a phone is connected in another way now, by its serial number.</param>
        /// <param name="handover">Tells whether a phone can play on without its cable.</param>
        /// <param name="opensApp">Whether plugging in a phone may open Padoru on it, by its serial number.</param>
        /// <param name="hasOtherWay">Whether a phone is paired, by its serial number.</param>
        /// <param name="isNew">Whether a phone was just added for WinUSB, by its serial number.</param>
        /// <param name="strangers">Phones that are connected in another way and may use the cable, but it isn't known which one. See <see cref="CableUse.Meet"/>.</param>
        /// <param name="feedbackFor">What to tell the phone on this connection about its virtual controller.</param>
        /// <param name="latency">Asks the phone that it tests.</param>
        /// <param name="backups">Answers what phones ask about theirs.</param>
        public UsbPhones(string pcId, DeviceBook book, Action<string, byte[]> onReport, Action<IEnumerable<string>> onListening, Func<string, bool> isElsewhere, Handover handover, Func<string, bool> opensApp, Func<string, bool> hasOtherWay, Func<string, bool> isNew, Func<ICollection<string>> strangers, Func<string, Feedback> feedbackFor, Latency latency, Backups backups)
        {
            this.backups = backups;
            this.latency = latency;
            this.feedbackFor = feedbackFor;
            Stopwatch clock = Stopwatch.StartNew();
            use = new CableUse(() => clock.ElapsedMilliseconds);
            this.isElsewhere = isElsewhere;
            this.opensApp = opensApp;
            this.hasOtherWay = hasOtherWay;
            this.isNew = isNew;
            this.strangers = strangers;
            this.handover = handover;
            this.onListening = onListening;
            this.book = book;
            this.onReport = onReport;
            beacon = WifiMessage.Beacon(pcId, Environment.MachineName);
            finder = new Thread(Find) { IsBackground = true };
            finder.Start();
        }

        /// <summary>Starts to let go of every phone, without waiting for it.</summary>
        public void Leave()
        {
            closing = true;
        }

        public void Dispose()
        {
            Leave();
            finder.Join();
        }

        /// <summary>The question of the latency test, for a phone on the cable. It answers at once.</summary>
        public static byte[] QuestionOf(byte number) { return Question.Concat(new[] { number }).ToArray(); }

        /// <summary>The answer to it: the question's number, and the 2 bytes for <see cref="Latency.Answered"/>. Null if it's something else.</summary>
        public static byte[] AnswerIn(byte[] message)
        {
            return message.Length == Answer.Length + 3 && message.Take(Answer.Length).SequenceEqual(Answer) ? message.Skip(Answer.Length).ToArray() : null;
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

        bool IsStopping(string serial) { return closing || isHeld(serial); }

        /// <summary>Whether Windows should get this phone back. Only an administrator can do that.</summary>
        bool IsOver(string serial, bool isPlaying)
        {
            Device device = serial == "" ? null : book.Devices.FirstOrDefault(d => d.Serial == serial);
            return Admin.IsAdmin && use.IsOver(serial, book.ModeOfSerial(serial), device != null && device.Modes.IsNew, isElsewhere(serial), isPlaying);
        }

        void Find()
        {
            try
            {
                UsbSetup.HandBackLater();
            }
            catch (Exception e) // Only matters for phones that an earlier version set up.
            {
                Log.Write("USB: " + e.Message);
            }
            while (!closing)
            {
                foreach (string done in threads.Where(t => !t.Value.IsAlive).Select(t => t.Key).ToList()) threads.Remove(done);
                isLooking = true; // Before asking what's held, so that waiting can't miss it.
                try
                {
                    Look();
                }
                catch (Exception e) // From Windows' device list, which can change at any time. The next look may work.
                {
                    Log.Write("USB: " + e.Message);
                }
                isLooking = false;
                Thread.Sleep(LookMs);
            }
            foreach (Thread thread in threads.Values) thread.Join();
        }

        void Look()
        {
            HashSet<string> tethering = UsbSetup.TetheringPhones();
            use.Present(UsbSetup.Connected());
            use.Meet(strangers(), serial => book.Devices.All(d => d.Serial != serial));
            Func<string, bool> mayInvite = serial => !isHeld(serial) && MayInvite(book.ModeOfSerial(serial), tethering.Contains(serial))
                && use.MayInvite(serial, book.ModeOfSerial(serial), isElsewhere(serial))
                && CableUse.MayOpen(opensApp(serial), book.ModeOfSerial(serial), hasOtherWay(serial), isElsewhere(serial), use.WasThere(serial));
            try
            {
                FollowModes(mayInvite);
            }
            catch (Exception e) // Phones that are ready mustn't wait for one that isn't.
            {
                Log.Write("USB: " + e.Message);
            }
            List<string> paths = Devices.Paths(UsbSetup.Interface);
            foreach (string gone in serials.Keys.Except(paths).ToList())
            {
                string old;
                serials.Remove(gone);
                stuck.TryRemove(gone, out old);
            }
            foreach (string found in paths)
            {
                string path = found, serial;
                if (!serials.TryGetValue(path, out serial)) serials[path] = serial = UsbSetup.SerialOf(path);
                if (threads.ContainsKey(path) || isHeld(serial) || !IsAccessory(path) && !(mayInvite(serial) && UsbSetup.IsOursAt(path))) continue;
                inUse[path] = serial;
                threads[path] = new Thread(() => Serve(path, serial)) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
                threads[path].Start();
            }
        }

        /// <summary>
        /// Windows sees a phone as another device in each USB mode, and phones change theirs by themselves, for example after
        /// leaving accessory mode. So this also sets up the other modes of phones that the user set up before.
        /// </summary>
        void FollowModes(Func<string, bool> mayInvite)
        {
            List<UsbSetup.Phone> others = UsbSetup.OtherModes().Where(p => mayInvite(p.Serial) && (!p.IsMidi || CableUse.MayTakeMidi(book.ModeOfSerial(p.Serial), isNew(p.Serial)) && IsMidiFree(p.Serial))).ToList();
            takingMidi = others.Where(p => p.IsMidi).Select(p => p.Serial).ToList();
            List<string> modes = others.Select(p => p.Id).ToList(), debugging = UsbSetup.DebuggingOnly().Where(p => mayInvite(UsbSetup.SerialOf(p))).ToList();
            foreach (string gone in tries.Keys.Except(modes).Except(debugging).ToList()) tries.Remove(gone);
            bool needsIt = modes.Count == 0 && MidiPort.Phones().Count == 0 && UsbSetup.Phones().Any(p => mayInvite(p.Serial));
            if (needsIt && !needsSetup) Log.Write("USB: a phone is plugged in that isn't set up for WinUSB. To use the cable, set it up with \"Add a phone\".");
            needsSetup = needsIt;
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

        /// <summary>Taking a phone's MIDI ends it, so a phone that plays over it first gets a moment to connect in another way.</summary>
        bool IsMidiFree(string serial)
        {
            Device device = serial == "" ? null : book.Devices.FirstOrDefault(d => d.Serial == serial);
            Stopwatch waited;
            if (device == null || !Admin.IsAdmin || !handover.NeedsOnly(device.Id, Wired.MidiPrefix))
            {
                midiWaits.Remove(serial);
                return true;
            }
            if (!midiWaits.TryGetValue(serial, out waited)) midiWaits[serial] = waited = Stopwatch.StartNew();
            return waited.ElapsedMilliseconds >= HelpMs;
        }

        /// <summary>It can fail because Windows or the phone was busy, but don't keep going forever.</summary>
        bool MayTry(string phone)
        {
            int count;
            tries.TryGetValue(phone, out count);
            tries[phone] = count + 1;
            return count < MaxTries;
        }

        void Serve(string path, string serial)
        {
            bool isOver = false;
            try
            {
                using (var phone = new WinUsb(path, TimeoutMs))
                {
                    if (IsAccessory(path))
                    {
                        // It's tried again and again, which isn't worth repeating.
                        if (!stuck.ContainsKey(path) && !IsGivenBack(serial)) Log.Write("USB: opened a phone in accessory mode.", WhoIs(path, serial));
                        SetListening(path, true);
                        try
                        {
                            Listen(phone, path, serial);
                        }
                        finally
                        {
                            SetListening(path, false);
                        }
                        if (IsStopping(serial)) return;
                        isOver = IsOver(serial, false);
                    }
                    else
                    {
                        if (serial != "") UsbSetup.NameOf(serial); // For later.
                        Log.Write(Invite(phone) ? "USB: asked the phone to switch to accessory mode." : "USB: the phone can't switch to accessory mode.", WhoIs(path, serial));
                    }
                }
                if (isOver)
                {
                    use.Rest(serial);
                    bool isAgain = IsGivenBack(serial);
                    givenBack[serial] = Stopwatch.StartNew();
                    if (UsbSetup.Restart(path) && !isAgain) Log.Write("USB: gave the phone back to Windows, so its files can be opened.", WhoIs(path, serial));
                }
                else if (IsAccessory(path)) Restart(path, serial);
                WaitUntilGone(path, serial);
            }
            catch (Exception e) // Unplugged, or not ready yet. If it's still there, the finder tries again.
            {
                Log.Write("USB: " + e.Message, WhoIs(path, serial));
            }
            finally
            {
                inUse.TryRemove(path, out serial);
            }
        }

        /// <summary>Whether Windows just got this phone back. Phones can come back in accessory mode for some seconds, and then it's done again.</summary>
        bool IsGivenBack(string serial)
        {
            Stopwatch since;
            return givenBack.TryGetValue(serial, out since) && since.ElapsedMilliseconds < AgainMs;
        }

        /// <summary>The id of the phone on this cable, or null while it isn't known.</summary>
        string WhoIs(string path, string serial)
        {
            return book.WhoIs(Wired.UsbPrefix + path, serial);
        }

        void SetListening(string path, bool isListening)
        {
            lock (listening)
            {
                if (isListening) listening.Add(path);
                else listening.Remove(path);
                onListening(listening);
            }
        }

        void Restart(string path, string serial)
        {
            int left = restartsLeft.GetOrAdd(path, MaxRestarts);
            if (left == 0)
            {
                stuck[path] = serial;
                return;
            }
            bool isRestarted = UsbSetup.Restart(path);
            // Once is enough if it worked. If not, something else may be using the phone, but only for now.
            restartsLeft[path] = left = isRestarted || !Admin.IsAdmin ? 0 : left - 1;
            if (isRestarted) Log.Write("USB: restarted the phone's connection, as it didn't receive anything.", WhoIs(path, serial));
            else if (left == 0)
            {
                stuck[path] = serial;
                Log.Write("USB: the phone doesn't receive anything. Unplug the cable and plug it back in.", WhoIs(path, serial));
            }
        }

        /// <summary>It takes a phone a moment to switch, and asking again meanwhile would start it over.</summary>
        void WaitUntilGone(string path, string serial)
        {
            for (int waited = 0; waited < SwitchingMs && !IsStopping(serial) && Devices.Paths(UsbSetup.Interface).Contains(path); waited += TimeoutMs)
                Thread.Sleep(TimeoutMs);
        }

        /// <summary>Returns once this should stop, or if the phone's app is open but can't be reached.</summary>
        void Listen(WinUsb phone, string path, string serial)
        {
            string id = Wired.UsbPrefix + path;
            Stopwatch sinceBeacon = null, sinceReport = Stopwatch.StartNew();
            bool isSilent = true, isReached = false, isHeard = false;
            var teller = new Teller();
            Stopwatch clock = Stopwatch.StartNew();
            Action<bool> tell = isDue =>
            {
                lock (teller)
                {
                    if (isReached && latency.IsDue(id)) phone.Write(QuestionOf(latency.Asked(id)));
                    Feedback feedback = feedbackFor(id);
                    if (!isReached || !isDue && !teller.IsDue(feedback, clock.ElapsedMilliseconds)) return;
                    phone.Write(feedback.CableMessage);
                    teller.Told(feedback, clock.ElapsedMilliseconds);
                }
            };
            book.Recognise(id, serial);
            var carrier = new Carrier(phone.Write, backups, () => WhoIs(path, serial));
            try
            {
                using (new Repeater(() => tell(false), Teller.LookMs)) // Reading waits for the phone, which says little while nobody touches it.
                while (!IsStopping(serial) && !IsOver(serial, !isSilent))
                {
                    bool isDue = sinceBeacon == null || sinceBeacon.ElapsedMilliseconds >= BeaconMs;
                    if (isDue)
                    {
                        bool wasReached = isReached;
                        isReached = phone.Write(beacon);
                        if ((sinceBeacon == null || isReached != wasReached) && (isReached || !stuck.ContainsKey(path)))
                            Log.Write(isReached ? "USB: the phone app is there." : "USB: waiting for Padoru to open on the phone.", WhoIs(path, serial));
                        if (isReached)
                        {
                            string old;
                            stuck.TryRemove(path, out old);
                            use.Reached(serial);
                            isHeard = false;
                            restartsLeft[path] = MaxRestarts;
                            phone.Write(book.CableMessage(id));
                        }
                        else if (isHeard) return;
                        sinceBeacon = Stopwatch.StartNew();
                    }
                    if (isDue) tell(true);
                    byte[] report = phone.Read();
                    if (carrier.Takes(report)) continue;
                    byte[] answer = report == null ? null : AnswerIn(report);
                    if (answer != null) latency.Answered(id, answer[0], answer[1], answer[2]);
                    if (report != null) book.HearCable(id, report, serial, !isReached);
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
                if (!isReached) return;
                if (book.IsRemoved(id)) phone.Write(book.CableMessage(id)); // So that the phone can say why.
                Device device = book.Find(id);
                byte[] goodbye = device == null ? null : device.Next;
                if (!closing && goodbye != null)
                {
                    phone.Write(goodbye);
                    if (!isSilent && !goodbye.SequenceEqual(Wired.NextMessage(CableNext.Files))) WaitForHelp(phone, id, device);
                }
                phone.Write(Leaving);
            }
            finally
            {
                carrier.Dispose(); // First, as the phone is closed after this.
                if (!isSilent) onReport(id, null);
            }
        }

        /// <summary>
        /// Brings backups over the cable, next to the presses. Answers on a thread of its own, and only while nobody plays. See the phone
        /// app's CableProtocol.kt.
        /// </summary>
        public sealed class Carrier : IDisposable
        {
            const int CalmMs = 1000, GoneMs = 10000, WaitMs = 20;
            static readonly byte[] Idle = { 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 }; // The 8 is a D-pad that nobody presses.
            readonly Func<byte[], bool> write;
            readonly Backups backups;
            readonly Func<string> who;
            readonly Stopwatch sincePlay = new Stopwatch();
            Parts.Joiner joiner;
            Thread answering;
            volatile int turn; // Goes up with every question, which ends the answer before.

            public Carrier(Func<byte[], bool> write, Backups backups, Func<string> who)
            {
                this.write = write;
                this.backups = backups;
                this.who = who;
            }

            /// <summary>Returns whether this message belongs to a backup. Call it with every one.</summary>
            public bool Takes(byte[] message)
            {
                if (message == null) return false;
                if (Is(message, StartOf) && message.Length == StartOf.Length + Parts.StartSize)
                {
                    Stop();
                    joiner = new Parts.Joiner(message.Skip(StartOf.Length).ToArray());
                    write(Ready);
                    return true;
                }
                if (Is(message, PartOf))
                {
                    byte[] question = joiner == null ? null : joiner.Add(message.Skip(PartOf.Length).ToArray());
                    if (question == null) return true;
                    joiner = null;
                    int mine = turn;
                    answering = new Thread(() => Answer(question, mine)) { IsBackground = true };
                    answering.Start();
                    return true;
                }
                if (message.Length == ReportSize && !message.Skip(1).SequenceEqual(Idle)) lock (sincePlay) sincePlay.Restart();
                return false;
            }

            void Answer(byte[] question, int mine)
            {
                try
                {
                    var parts = new Parts(backups.Answer(question));
                    Send(Transfer.Joined(StartOf, parts.Start), mine);
                    for (int i = 0; i < parts.Count; i++) Send(Transfer.Joined(PartOf, parts.Part(i)), mine);
                }
                catch (IOException e) // Unplugged, or another question came.
                {
                    if (turn == mine) Log.Write("A backup ended early: " + e.Message, who());
                }
                catch (OutOfMemoryException e) { Log.Write("A backup ended early: " + e.Message, who()); }
            }

            void Send(byte[] message, int mine)
            {
                while (turn == mine && IsPlaying()) Thread.Sleep(WaitMs);
                for (Stopwatch waited = Stopwatch.StartNew(); ; )
                {
                    if (turn != mine) throw new IOException("It was stopped.");
                    if (write(message)) return;
                    if (waited.ElapsedMilliseconds > GoneMs) throw new IOException("The phone doesn't take it.");
                }
            }

            bool IsPlaying() { lock (sincePlay) return sincePlay.IsRunning && sincePlay.ElapsedMilliseconds < CalmMs; }

            static bool Is(byte[] message, byte[] header) { return message.Length >= header.Length && message.Take(header.Length).SequenceEqual(header); }

            void Stop()
            {
                turn++;
                if (answering != null) answering.Join();
                answering = null;
            }

            public void Dispose() { Stop(); }
        }

        /// <summary>The phone connects in another way now, so that a game goes on while the cable changes. Until then this still counts.</summary>
        void WaitForHelp(WinUsb phone, string id, Device device)
        {
            Stopwatch waited = Stopwatch.StartNew();
            long? helpedMs = null;
            while (!closing && waited.ElapsedMilliseconds < HelpMs)
            {
                byte[] report = phone.Read();
                if (report != null && report.Length == ReportSize) onReport(id, report);
                if (helpedMs == null && handover.HasOther(device.Id, id))
                {
                    helpedMs = waited.ElapsedMilliseconds;
                    handover.LetGo(device.Id, id);
                }
                // Until the other one was heard again, as only that counts.
                if (helpedMs != null && waited.ElapsedMilliseconds - helpedMs >= TimeoutMs) break;
            }
            Log.Write(helpedMs == null ? "USB: the phone has no other connection meanwhile." : "USB: the phone plays on without the cable after " + helpedMs + " ms.", device.Id);
        }
    }
}
