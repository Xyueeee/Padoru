using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// Talks to phones on the local network, on its own thread.
    ///
    /// It always sends first, because Windows' firewall lets the answers to that in. Waiting for phones to call would
    /// need a firewall rule, and so an admin prompt.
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
            public bool Silent = true; // Connected phones can also just say which mode they're in.
        }

        readonly string pcId;
        readonly WifiHost host;
        readonly Action<string, byte[]> onReport;
        readonly Func<string, byte[]> stateFor;
        Socket socket; // Only used by the thread.
        readonly Thread thread;
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly Dictionary<string, Phone> phones = new Dictionary<string, Phone>();
        volatile bool closing;
        readonly Dictionary<EndPoint, bool> tethered = new Dictionary<EndPoint, bool>(); // Asking Windows for every packet is slow.
        volatile bool isCableThere;
        NetworkInterface[] networks = new NetworkInterface[0];
        volatile NetworkInterface[] found; // The newest ones, from another thread.
        volatile bool isChanged = true;
        int isLooking;
        long lookedMs;

        /// <param name="onReport">Called with a phone's id and its report, or null once it goes quiet.</param>
        /// <param name="stateFor">What to tell the phone on this connection about its mode.</param>
        public WifiLink(string pcId, WifiHost host, Action<string, byte[]> onReport, Func<string, byte[]> stateFor)
        {
            this.stateFor = stateFor;
            this.pcId = pcId;
            this.host = host;
            this.onReport = onReport;
            NetworkChange.NetworkAddressChanged += OnChange;
            thread = new Thread(Run) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
            thread.Start();
        }

        /// <summary>Whether a phone shares its network with this PC.</summary>
        public bool IsCableThere { get { return isCableThere; } }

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
                        host.Expire();
                    }
                    EndPoint from = new IPEndPoint(IPAddress.Any, 0);
                    int size;
                    try
                    {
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
            if (report == null) return;
            phone.LastInput = phone.LastSeen;
            phone.Silent = false;
            onReport(phone.Id, report);
        }

        bool IsTethered(EndPoint phone)
        {
            bool isTethered;
            if (tethered.TryGetValue(phone, out isTethered)) return isTethered;
            try
            {
                return tethered[phone] = Tethering.Has(networks, ((IPEndPoint)phone).Address);
            }
            catch (NetworkInformationException) { return false; } // Just unplugged.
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
                if (now - phone.LastSeen > ForgetMs) phones.Remove(pair.Key);
                else if (now - phone.LastWelcome >= WelcomeMs)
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

        /// <summary>Broadcasts on every network, as Windows would otherwise pick just one, such as a VPN.</summary>
        void Announce()
        {
            LookForNetworks();
            if (found == null) return; // Only at the start.
            if (networks != found)
            {
                networks = found;
                tethered.Clear();
            }
            byte[] beacon = WifiMessage.Beacon(pcId, Environment.MachineName);
            bool isThere = networks.Any(n => n.OperationalStatus == OperationalStatus.Up && Tethering.IsAdapter(n.Description));
            if (isThere != isCableThere) Log.Write(!isThere ? "Tethering: the phone's network is gone."
                : "Tethering: a phone shares its network. Waiting for Padoru on it, if its connection is Automatic or USB Tethering.");
            isCableThere = isThere;
            foreach (NetworkInterface network in networks)
            {
                if (network.OperationalStatus != OperationalStatus.Up || network.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (UnicastIPAddressInformation address in network.GetIPProperties().UnicastAddresses)
                {
                    if (address.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    byte[] mask = address.IPv4Mask.GetAddressBytes();
                    byte[] broadcast = address.Address.GetAddressBytes().Select((b, i) => (byte)(b | ~mask[i])).ToArray();
                    Send(beacon, new IPEndPoint(new IPAddress(broadcast), PhonePort));
                }
            }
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
                    found = NetworkInterface.GetAllNetworkInterfaces();
                }
                catch (NetworkInformationException) { } // A network went away meanwhile. The next look may work.
                isLooking = 0;
            });
        }

        void Send(byte[] packet, EndPoint to)
        {
            try
            {
                socket.SendTo(packet, to);
            }
            catch (SocketException) { } // That network just went away. Everything is repeated anyway.
        }
    }
}
