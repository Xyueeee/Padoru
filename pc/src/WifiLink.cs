using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// Talks to phones on the local network, on its own thread.
    ///
    /// It always sends first, because Windows' firewall lets the answers to that in. Waiting for phones to call would
    /// need a firewall rule, and so an admin prompt.
    ///
    /// On a network that the user didn't allow, it sends nothing and hears nothing.
    /// </summary>
    sealed class WifiLink : IDisposable
    {
        const int PhonePort = 47800;
        const int BeaconMs = 300, WelcomeMs = 150, SilentMs = 500, ForgetMs = 3000, TickMs = 100, NetworksMs = 2000;
        const int IgnoreUnreachable = unchecked((int)0x9800000C); // SIO_UDP_CONNRESET

        sealed class Phone
        {
            public EndPoint Address;
            public string Id; // What others know it by, which says whether it's on a cable.
            public long LastInput, LastSeen, LastWelcome;
            public byte[] Met; // The last one that it was connected to for, as the phone repeats itself.
            public readonly Teller Teller = new Teller();
            public bool Silent = true; // Connected phones can also just say which mode they're in.
        }

        readonly string pcId;
        readonly WifiHost host;
        readonly NetworkBook book;
        readonly Networks windows = new Networks(); // Only used by one thread at a time.
        readonly Action<string, byte[]> onReport;
        readonly Func<string, byte[]> stateFor;
        readonly Func<string, Feedback> feedbackFor;
        readonly Latency latency;
        readonly Backups backups;
        Socket socket; // Only used by the thread.
        readonly Thread thread;
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly Dictionary<string, Phone> phones = new Dictionary<string, Phone>();
        volatile bool closing;
        readonly Dictionary<EndPoint, bool> allowed = new Dictionary<EndPoint, bool>(); // Looking it up for every packet is slow.
        int bookChanges;
        string saidQuiet = "";
        volatile bool isCableThere;
        NetworkFacts[] networks = new NetworkFacts[0];
        volatile NetworkFacts[] found; // The newest ones, from another thread.
        volatile bool isChanged = true;
        int isLooking;
        long lookedMs;

        /// <param name="onReport">Called with a phone's id and its report, or null once it goes quiet.</param>
        /// <param name="stateFor">What to tell the phone on this connection about its mode.</param>
        /// <param name="feedbackFor">What to tell it about its virtual controller.</param>
        /// <param name="latency">Asks the phone that it tests.</param>
        /// <param name="book">Says which networks it may use.</param>
        /// <param name="backups">Answers what phones ask about theirs.</param>
        public WifiLink(string pcId, WifiHost host, NetworkBook book, Action<string, byte[]> onReport, Func<string, byte[]> stateFor, Func<string, Feedback> feedbackFor, Latency latency, Backups backups)
        {
            this.backups = backups;
            this.latency = latency;
            this.feedbackFor = feedbackFor;
            this.stateFor = stateFor;
            this.pcId = pcId;
            this.host = host;
            this.book = book;
            this.onReport = onReport;
            NetworkChange.NetworkAddressChanged += OnChange;
            thread = new Thread(Run) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
            thread.Start();
        }

        /// <summary>Whether a phone shares its network with this PC.</summary>
        public bool IsCableThere { get { return isCableThere; } }

        /// <summary>The networks that this PC is on.</summary>
        public NetworkFacts[] Networks { get { return found ?? new NetworkFacts[0]; } }

        public void Dispose()
        {
            closing = true;
            NetworkChange.NetworkAddressChanged -= OnChange;
            thread.Join();
        }

        void OnChange(object sender, EventArgs e) { isChanged = true; }

        /// <summary>Phones on other connections don't notice if this fails. Those on this one come back by themselves.</summary>
        void Run()
        {
            Persistent.Run(Serve, () => closing, (e, ms) => Log.Write("Wi-Fi stopped working, and tries again in " + ms / 1000 + " s: " + e.Message),
                () => clock.ElapsedMilliseconds, Thread.Sleep);
        }

        void Serve()
        {
            using (socket = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp) { EnableBroadcast = true, ReceiveTimeout = TickMs })
            try
            {
                // Otherwise a phone that just closed the app makes the next receive fail.
                socket.IOControl(IgnoreUnreachable, new byte[4], null);
                socket.Bind(new IPEndPoint(IPAddress.Any, 0));
                long lastBeacon = clock.ElapsedMilliseconds - BeaconMs, lastTick = 0;
                var buffer = new byte[256];
                while (!closing)
                {
                    long now = clock.ElapsedMilliseconds;
                    if (now - lastBeacon >= BeaconMs)
                    {
                        lastBeacon = now;
                        try
                        {
                            Announce();
                        }
                        catch (NetworkInformationException) { } // A network went away meanwhile, for example for sleep.
                    }
                    if (now - lastTick >= TickMs)
                    {
                        lastTick = now;
                        CheckPhones(now);
                        foreach (KeyValuePair<string, byte[]> word in host.LastWords())
                        {
                            Phone gone;
                            if (phones.TryGetValue(word.Key, out gone)) Send(word.Value, gone.Address);
                        }
                        host.Expire();
                    }
                    foreach (var pair in phones) Tell(pair.Key, pair.Value, now, false); // Every time, or rumble would come late.
                    EndPoint from = new IPEndPoint(IPAddress.Any, 0);
                    int size;
                    try
                    {
                        if (!socket.Poll((phones.Count > 0 ? Teller.LookMs : TickMs) * 1000, SelectMode.SelectRead)) continue;
                        size = socket.ReceiveFrom(buffer, ref from);
                    }
                    catch (SocketException e)
                    {
                        // Usually nothing arrived in time, or it was too big to be ours. Anything else could repeat at once.
                        if (e.SocketErrorCode != SocketError.TimedOut && e.SocketErrorCode != SocketError.MessageSize) Thread.Sleep(TickMs);
                        continue;
                    }
                    Receive(buffer.Take(size).ToArray(), from);
                }
            }
            finally
            {
                List<string> talking = phones.Values.Where(p => !p.Silent).Select(p => p.Id).ToList();
                phones.Clear();
                foreach (string id in talking) onReport(id, null);
            }
        }

        void Receive(byte[] packet, EndPoint from)
        {
            if (!MayTalk(from)) return;
            WifiMessage message = WifiMessage.Read(packet);
            if (message == null) return;
            var replies = new List<byte[]>();
            byte[] report = host.Handle(message, replies);
            foreach (byte[] reply in replies) Send(reply, from);
            if (!message.IsAccepted || message.IsUnpair) return;

            bool isTethered = IsTethered(from);
            Phone phone;
            if (!phones.TryGetValue(message.PhoneId, out phone))
                phones[message.PhoneId] = phone = new Phone { LastWelcome = clock.ElapsedMilliseconds };
            if (!from.Equals(phone.Address))
            {
                string id = (isTethered ? Wired.TetherPrefix : "") + message.PhoneId;
                if (phone.Id != id && !phone.Silent) // It moved to or from the cable.
                {
                    phone.Silent = true;
                    onReport(phone.Id, null);
                }
                phone.Id = id;
                phone.Address = from;
            }
            phone.LastSeen = clock.ElapsedMilliseconds;
            if (message.Answer != null) latency.Answered(phone.Id, message.Answer[0], message.Answer[1], message.Answer[2]);
            if (message.Nonce != null && (phone.Met == null || !phone.Met.SequenceEqual(message.Nonce)))
            {
                phone.Met = message.Nonce;
                Meet(new IPEndPoint(((IPEndPoint)from).Address, message.Port), message);
            }
            if (report == null) return;
            phone.LastInput = phone.LastSeen;
            phone.Silent = false;
            onReport(phone.Id, report);
        }

        /// <summary>A large layout takes a while, and presses mustn't wait for it.</summary>
        void Meet(IPEndPoint phone, WifiMessage message)
        {
            byte[] key = host.KeyOf(message.PhoneId);
            if (key == null) return;
            new Thread(() =>
            {
                try
                {
                    Transfer.Serve(phone, message.Nonce, key, question => backups.Answer(question, message.PhoneId));
                }
                catch (IOException e) { Log.Write("A backup ended early: " + e.Message, message.PhoneId); }
                catch (SocketException e) { Log.Write("A backup ended early: " + e.Message, message.PhoneId); }
                catch (OutOfMemoryException e) { Log.Write("A backup ended early: " + e.Message, message.PhoneId); }
            }) { IsBackground = true, Priority = ThreadPriority.BelowNormal }.Start();
        }

        bool IsTethered(EndPoint phone)
        {
            return networks.Any(n => n.IsCable && n.Has(((IPEndPoint)phone).Address));
        }

        bool MayTalk(EndPoint other)
        {
            if (bookChanges != book.Changes)
            {
                bookChanges = book.Changes;
                allowed.Clear();
            }
            bool isAllowed;
            if (!allowed.TryGetValue(other, out isAllowed)) allowed[other] = isAllowed = book.MayTalk(networks, ((IPEndPoint)other).Address);
            return isAllowed;
        }

        void CheckPhones(long now)
        {
            foreach (var pair in phones.ToList())
            {
                Phone phone = pair.Value;
                if (now - phone.LastInput > SilentMs && !phone.Silent)
                {
                    phone.Silent = true;
                    onReport(phone.Id, null);
                }
                if (now - phone.LastSeen > ForgetMs)
                {
                    phones.Remove(pair.Key);
                    continue;
                }
                bool isDue = now - phone.LastWelcome >= WelcomeMs;
                Tell(pair.Key, phone, now, isDue);
                if (isDue)
                {
                    phone.LastWelcome = now;
                    byte[] welcome = host.Welcome(pair.Key);
                    if (welcome == null) continue;
                    Send(welcome, phone.Address);
                    byte[] mode = host.Mode(pair.Key, stateFor(phone.Id));
                    if (mode != null) Send(mode, phone.Address);
                }
            }
        }

        void Tell(string id, Phone phone, long now, bool isDue)
        {
            if (latency.IsDue(phone.Id))
            {
                byte[] question = host.Question(id, latency.Asked(phone.Id));
                if (question != null) Send(question, phone.Address);
            }
            Feedback feedback = feedbackFor(phone.Id);
            if (!isDue && !phone.Teller.IsDue(feedback, now)) return;
            byte[] told = host.Feedback(id, feedback);
            if (told != null) Send(told, phone.Address);
            phone.Teller.Told(feedback, now);
        }

        /// <summary>Broadcasts on every network that it may use, as Windows would otherwise pick just one, such as a VPN.</summary>
        void Announce()
        {
            LookForNetworks();
            if (found == null) return; // Only at the start.
            if (networks != found)
            {
                networks = found;
                allowed.Clear();
            }
            byte[] beacon = WifiMessage.Beacon(pcId, Environment.MachineName);
            bool isThere = networks.Any(n => n.IsCable);
            if (isThere != isCableThere) Log.Write(!isThere ? "Tethering: the phone's network is gone."
                : "Tethering: a phone shares its network. Waiting for Padoru on it, if its connection is Automatic or USB Tethering.");
            isCableThere = isThere;
            foreach (Tuple<IPAddress, IPAddress> address in networks.Where(n => NetworkBook.MayTalk(book.TrustOf(n))).SelectMany(n => n.Addresses))
            {
                byte[] mask = address.Item2.GetAddressBytes();
                byte[] broadcast = address.Item1.GetAddressBytes().Select((b, i) => (byte)(b | ~mask[i])).ToArray();
                Send(beacon, new IPEndPoint(new IPAddress(broadcast), PhonePort));
            }
            SayWhereQuiet();
        }

        void SayWhereQuiet()
        {
            int refused = networks.Count(n => book.TrustOf(n) == Trust.No), unasked = networks.Count(n => book.TrustOf(n) == Trust.New);
            string text = unasked > 0 ? "Wi-Fi: quiet on a new network, until the user says whether it's their own." : refused > 0 ? "Wi-Fi: quiet on a network that isn't the user's own." : "";
            if (text != saidQuiet && text != "") Log.Write(text);
            saidQuiet = text;
        }

        /// <summary>Asking Windows takes long enough for games to notice, so it's done on another thread, and only now and then.</summary>
        void LookForNetworks()
        {
            if (!isChanged && clock.ElapsedMilliseconds - lookedMs < NetworksMs || Interlocked.Exchange(ref isLooking, 1) == 1) return;
            isChanged = false;
            lookedMs = clock.ElapsedMilliseconds;
            ThreadPool.QueueUserWorkItem(delegate
            {
                try
                {
                    NetworkFacts[] all = windows.Look();
                    book.Seen(all);
                    found = all;
                }
                catch (NetworkInformationException) { } // A network went away meanwhile. The next look may work.
                catch (COMException) { }
                isLooking = 0;
            });
        }

        /// <summary>The only place that sends, so nothing gets around the check.</summary>
        void Send(byte[] packet, EndPoint to)
        {
            if (!MayTalk(to)) return;
            try
            {
                socket.SendTo(packet, to);
            }
            catch (SocketException) { } // That network just went away. Everything is repeated anyway.
        }
    }
}
