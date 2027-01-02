using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// Phones that send input over Bluetooth, each on its own thread. Windows also connects to phones that once were a
    /// controller but no longer have the app. Those never say anything, so this only listens until one does.
    /// </summary>
    sealed class BluetoothPhones : IDisposable
    {
        /// <summary>Why listening to a phone ended.</summary>
        public enum End { Stopped, Silent, Refused, LeftAlone }

        const int LookMs = 1000, PollMs = 200, ReadMs = 500, StopMs = 10000;
        const int RepeatMs = 150; // Phones repeat themselves more often than this.
        const int SilentMs = 3000; // A phone that's still there repeats itself much more often.
        const int TellMs = 1000, MaxTells = 5, AskMs = 300, MaxAsks = 5, RumbleMs = 40;

        readonly DeviceBook book;
        readonly Action<string, byte[]> onReport;
        readonly Func<string, bool> isRefused;
        readonly Func<string, Feedback> feedbackFor;
        readonly Latency latency;
        readonly Dictionary<string, Thread> threads = new Dictionary<string, Thread>(); // By phone. Only used by the finder.
        readonly ConcurrentDictionary<string, string> talking = new ConcurrentDictionary<string, string>(); // Connections, by phone.
        readonly ConcurrentDictionary<string, string> leftAlone = new ConcurrentDictionary<string, string>(); // The same, for plain controllers.
        readonly ConcurrentDictionary<string, bool> left = new ConcurrentDictionary<string, bool>(); // Addresses of phones that said so.
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly Thread finder;
        volatile bool closing;

        /// <param name="onReport">Called with a connection and its report, or null once it goes quiet.</param>
        /// <param name="isRefused">Whether there's no place for the phone on this connection.</param>
        /// <param name="feedbackFor">What to tell the phone on this connection about its virtual controller.</param>
        /// <param name="latency">Asks the phone that it tests.</param>
        public BluetoothPhones(DeviceBook book, Action<string, byte[]> onReport, Func<string, bool> isRefused, Func<string, Feedback> feedbackFor, Latency latency)
        {
            this.latency = latency;
            this.feedbackFor = feedbackFor;
            this.book = book;
            this.onReport = onReport;
            this.isRefused = isRefused;
            finder = new Thread(Find) { IsBackground = true };
            finder.Start();
        }

        public void Dispose()
        {
            closing = true;
            finder.Join();
        }

        /// <summary>Whether a phone is connected that games see by itself.</summary>
        public bool IsPlainThere
        {
            get { return talking.Values.Concat(leftAlone.Values).Any(c => book.ModeOf(c) == ConnectionMode.Plain); }
        }

        /// <summary>Whether the phone with this Bluetooth address is a controller at the moment.</summary>
        public bool IsTalking(string address)
        {
            return talking.Values.Concat(leftAlone.Values).Contains(Wired.BluetoothPrefix + address);
        }

        /// <summary>Whether that phone was one and said that it leaves.</summary>
        public bool HasLeft(string address) { return left.ContainsKey(address); }

        /// <summary>What the paths of a phone's channels have in common.</summary>
        public static string Phone(string path)
        {
            return Regex.Replace(path.ToLowerInvariant(), @"&col\d+(#.*)&\d+#", "$1#");
        }

        void Find()
        {
            while (!closing)
            {
                try
                {
                    Look();
                }
                catch (Exception e) // Windows' device list can change at any time. The next look may work.
                {
                    Log.Write("Bluetooth: " + e.Message);
                }
                for (int waited = 0; waited < LookMs && !closing; waited += PollMs) Thread.Sleep(PollMs);
            }
            foreach (Thread thread in threads.Values) thread.Join();
        }

        void Look()
        {
            foreach (string done in threads.Where(t => !t.Value.IsAlive).Select(t => t.Key).ToList()) threads.Remove(done);
            List<IGrouping<string, string>> phones = PhonePad.Paths().GroupBy(Phone).ToList();
            foreach (string known in leftAlone.Keys.ToList())
            {
                string connection = leftAlone[known];
                Device device = book.Find(connection);
                // It may have been updated by the time it's back.
                if (phones.All(p => p.Key != known) || device == null || device.Modes.MayUseBluetooth) leftAlone.TryRemove(known, out connection);
            }
            foreach (IGrouping<string, string> found in phones)
            {
                string phone = found.Key;
                if (threads.ContainsKey(phone) || leftAlone.ContainsKey(phone)) continue;
                List<PhonePad> pads = found.Select(PhonePad.Open).Where(p => p != null).ToList();
                if (pads.Count == 0) continue;
                // An open one can't be hidden while the phone is away.
                if (!pads[0].IsThere())
                {
                    foreach (PhonePad pad in pads) pad.Dispose();
                    continue;
                }
                threads[phone] = new Thread(() => Serve(phone, pads)) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
                threads[phone].Start();
            }
        }

        void Serve(string phone, List<PhonePad> pads)
        {
            try
            {
                PhonePad pad = WaitForInput(pads);
                if (pad == null) return;
                string connection = Wired.BluetoothPrefix + (pad.Address ?? phone.Replace(" ", ""));
                bool unused;
                if (pad.Address != null) left.TryRemove(pad.Address, out unused);
                talking[phone] = connection;
                pad.IsPicked = true;
                End end = Listen(pad, connection, PhonePad.NameOf(pad.Address) ?? "Phone", book, onReport, () => isRefused(connection), () => closing, () => clock.ElapsedMilliseconds,
                    () => feedbackFor(connection), latency);
                if (end == End.LeftAlone) leftAlone[phone] = connection;
                if (pad.Address != null && pad.HasLeft) left[pad.Address] = true;
                // It was told to leave. If it takes too long, it may have come back before this could notice that it was gone.
                if (end == End.Refused) for (long start = clock.ElapsedMilliseconds; !closing && clock.ElapsedMilliseconds - start < StopMs && IsTalking(pad, ReadMs);) { }
            }
            catch (Exception e) // Only this phone has a problem. If it's still there, the finder tries again.
            {
                Log.Write("Bluetooth: " + e.Message);
            }
            finally
            {
                string connection;
                talking.TryRemove(phone, out connection);
                foreach (PhonePad pad in pads) pad.Dispose();
            }
        }

        /// <summary>Returns the channel to use once the phone says something, or null if it's gone.</summary>
        PhonePad WaitForInput(List<PhonePad> pads)
        {
            while (!closing)
            {
                PhonePad talking = null;
                foreach (PhonePad pad in pads.ToList())
                {
                    try
                    {
                        if (pad.Read(pad.IsListening ? 0 : RepeatMs) != null) talking = talking ?? pad;
                    }
                    catch (IOException)
                    {
                        pads.Remove(pad);
                        pad.Dispose();
                    }
                }
                if (pads.Count == 0 || !pads[0].IsThere()) return null;
                if (talking != null)
                {
                    // It talks on the channel that games see until it's asked to use the private one.
                    PhonePad best = pads.FirstOrDefault(p => p.IsPrivate) ?? talking;
                    foreach (PhonePad other in pads.Where(p => p != best).ToList())
                    {
                        pads.Remove(other);
                        other.Dispose();
                    }
                    return best;
                }
                Thread.Sleep(PollMs);
            }
            return null;
        }

        static bool IsTalking(IPhonePad pad, int timeoutMs)
        {
            try
            {
                pad.MayClaim = false;
                return pad.Read(timeoutMs) != null;
            }
            catch (IOException)
            {
                return false;
            }
        }

        /// <summary>
        /// Uses a phone until it's gone or has to leave. Plain controllers only get asked now and then whether they still are,
        /// which games don't notice. Those that can't answer that are left alone.
        ///
        /// First it asks who this is, or the same phone would count twice once it moves to another connection. Older versions
        /// of the app can't say, so they get an entry of their own for Bluetooth.
        /// </summary>
        /// <param name="name">What Windows calls the phone.</param>
        /// <param name="clock">Milliseconds since any fixed point.</param>
        /// <param name="feedback">What to tell the phone about its virtual controller.</param>
        /// <param name="latency">Asks the phone that it tests who it is, as it answers that at once.</param>
        public static End Listen(IPhonePad phone, string connection, string name, DeviceBook book, Action<string, byte[]> onReport, Func<bool> isRefused,
            Func<bool> isStopping, Func<long> clock, Func<Feedback> feedback, Latency latency)
        {
            ModeSync modes = null; // Once it's settled who this is.
            long heard = clock();
            long? told = null, asked = null, confirmed = null;
            int tells = 0, asks = 0;
            bool? saysMode = null; // Older versions of the app don't.
            bool isAbleToSay = false, isNewThere = false, hearsFeedback = false;
            byte? player = null; // What it was told last.
            long playerMs = 0;
            var rumble = new Teller(RumbleMs);
            Func<bool> mayTell = () => hearsFeedback && saysMode == true && modes.Mode != ConnectionMode.Plain;
            Action tellRumble = () =>
            {
                Feedback now = feedback();
                var motors = new Feedback(0, now.Large, now.Small);
                if (!mayTell() || !rumble.IsDue(motors, clock())) return;
                phone.Rumble = motors.BluetoothRumble;
                rumble.Told(motors, clock());
            };
            phone.Meanwhile = tellRumble;
            phone.Said = said => { if (said == ModeSync.BluetoothWho) latency.Asked(connection); };
            phone.Claim = 1;
            book.Reopened(connection);
            try
            {
                while (!isStopping())
                {
                    if (clock() - heard >= SilentMs) return End.Silent;
                    if (modes != null && book.Find(connection) == null) // Removed while it's connected, so it's asked again and comes back.
                    {
                        modes = null;
                        asks = 0;
                        asked = null;
                    }
                    if (modes == null)
                    {
                        phone.MayClaim = true;
                        byte[] first = phone.Read(ReadMs);
                        if (first == null) continue;
                        heard = clock();
                        string id = phone.IsPrivate ? ModeSync.IdentityOf(first) : null;
                        isAbleToSay = phone.IsPrivate && ModeSync.KnowsItself(first);
                        if (id != null)
                        {
                            book.Identify(connection, id, name, ModeSync.IsTablet(first), ModeSync.WantsBack(first));
                            hearsFeedback = ModeSync.HearsFeedback(first);
                        }
                        else if (isAbleToSay && asks < MaxAsks)
                        {
                            if (phone.Message != null || asked != null && clock() - asked < AskMs) continue;
                            phone.Message = ModeSync.BluetoothWho;
                            asked = clock();
                            asks++;
                            continue;
                        }
                        else if (!book.IsRemoved(connection)) book.Add(connection, name + " (Bluetooth)");
                        if (book.IsRemoved(connection))
                        {
                            phone.Tell(ModeSync.BluetoothRemoved);
                            return End.Refused;
                        }
                        Device device = book.Find(connection);
                        if (device == null) continue; // Removed in between.
                        modes = device.Modes;
                        if (phone.IsPrivate && id == null)
                        {
                            saysMode = modes.HearBluetooth(first);
                            isNewThere = saysMode == true && ModeSync.IsNewThere(first);
                        }
                    }
                    bool isPlain = !modes.MayUseBluetooth;
                    if (isPlain && (!phone.IsPrivate || saysMode == false)) return End.LeftAlone;
                    phone.Claim = isAbleToSay ? modes.BluetoothClaim : (byte)1;
                    phone.MayClaim = isPlain || modes.Mode != ConnectionMode.Plain;
                    if (!modes.IsNew)
                    {
                        tells = 0;
                        // Otherwise it stays new there, and undoes what's chosen here later.
                        if (isNewThere && phone.Message == null && (confirmed == null || clock() - confirmed >= TellMs))
                        {
                            phone.Message = modes.BluetoothMessage;
                            confirmed = clock();
                        }
                    }
                    else if (phone.Message == null && (told == null || clock() - told >= TellMs))
                    {
                        if (tells == MaxTells) modes.Delivered();
                        else if (phone.IsPrivate) phone.Message = modes.BluetoothMessage;
                        tells++;
                        told = clock();
                    }
                    byte number = feedback().BluetoothPlayer;
                    if (mayTell() && phone.Message == null && (player != number || clock() - playerMs >= TellMs))
                    {
                        phone.Message = player = number;
                        playerMs = clock();
                    }
                    if (isAbleToSay && !isPlain && phone.Message == null && latency.IsDue(connection)) phone.Message = ModeSync.BluetoothWho;
                    tellRumble();
                    byte[] report = phone.Read(ReadMs);
                    if (report != null && phone.IsPrivate && ModeSync.IdentityOf(report) != null) // An answer that came late, or for the latency test.
                    {
                        heard = clock();
                        latency.Answered(connection, null, report[1], report[13]); // In bytes that were 0 before version 1.5.
                        hearsFeedback = ModeSync.HearsFeedback(report);
                        continue;
                    }
                    if (report != null)
                    {
                        heard = clock();
                        if (phone.IsPrivate)
                        {
                            saysMode = modes.HearBluetooth(report);
                            isNewThere = saysMode == true && ModeSync.IsNewThere(report);
                        }
                    }
                    // Silence means it's gone, even though Windows can keep listing it for a while. Let go of everything.
                    onReport(connection, report);
                    if (!isRefused()) continue;
                    phone.Tell(isAbleToSay ? ModeSync.BluetoothFull : ModeSync.BluetoothReplaced);
                    return End.Refused;
                }
                return End.Stopped;
            }
            catch (IOException)
            {
                return End.Silent;
            }
            finally
            {
                onReport(connection, null);
            }
        }
    }
}
