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
        const int BeaconMs = 300, WelcomeMs = 150, SilentMs = 500, ForgetMs = 3000, TickMs = 100;
        const int IgnoreUnreachable = unchecked((int)0x9800000C); // SIO_UDP_CONNRESET

        sealed class Phone
        {
            public EndPoint Address;
            public long LastInput, LastWelcome;
            public bool Silent;
        }

        readonly string pcId;
        readonly WifiHost host;
        readonly Action<string, byte[]> onReport;
        readonly Action<Exception> onError;
        readonly Socket socket;
        readonly Thread thread;
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly Dictionary<string, Phone> phones = new Dictionary<string, Phone>();
        volatile bool closing;

        /// <param name="onReport">Called with a phone's id and its report, or null once it goes quiet.</param>
        public WifiLink(string pcId, WifiHost host, Action<string, byte[]> onReport, Action<Exception> onError)
        {
            this.pcId = pcId;
            this.host = host;
            this.onReport = onReport;
            this.onError = onError;
            socket = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, ProtocolType.Udp) { EnableBroadcast = true, ReceiveTimeout = TickMs };
            // Otherwise a phone that just closed the app makes the next receive fail.
            socket.IOControl(IgnoreUnreachable, new byte[4], null);
            socket.Bind(new IPEndPoint(IPAddress.Any, 0));
            thread = new Thread(Run) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
            thread.Start();
        }

        public void Dispose()
        {
            closing = true;
            thread.Join();
            socket.Dispose();
        }

        void Run()
        {
            try
            {
                long lastBeacon = -BeaconMs, lastTick = 0;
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
            catch (Exception e)
            {
                onError(e);
            }
        }

        void Receive(byte[] packet, EndPoint from)
        {
            WifiMessage message = WifiMessage.Read(packet);
            if (message == null) return;
            var replies = new List<byte[]>();
            byte[] report = host.Handle(message, replies);
            foreach (byte[] reply in replies) Send(reply, from);
            if (report == null) return;

            Phone phone;
            if (!phones.TryGetValue(message.PhoneId, out phone))
                phones[message.PhoneId] = phone = new Phone { LastWelcome = clock.ElapsedMilliseconds };
            phone.Address = from;
            phone.LastInput = clock.ElapsedMilliseconds;
            phone.Silent = false;
            onReport(message.PhoneId, report);
        }

        void CheckPhones(long now)
        {
            foreach (var pair in phones.ToList())
            {
                Phone phone = pair.Value;
                long quiet = now - phone.LastInput;
                if (quiet > SilentMs && !phone.Silent)
                {
                    phone.Silent = true;
                    onReport(pair.Key, null);
                }
                if (quiet > ForgetMs) phones.Remove(pair.Key);
                else if (now - phone.LastWelcome >= WelcomeMs)
                {
                    phone.LastWelcome = now;
                    byte[] welcome = host.Welcome(pair.Key);
                    if (welcome != null) Send(welcome, phone.Address);
                }
            }
        }

        /// <summary>Broadcasts on every network, as Windows would otherwise pick just one, such as a VPN.</summary>
        void Announce()
        {
            byte[] beacon = WifiMessage.Beacon(pcId, Environment.MachineName);
            foreach (NetworkInterface network in NetworkInterface.GetAllNetworkInterfaces())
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
