using System;
using System.Collections;
using System.Collections.Generic;
using System.Linq;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Runtime.InteropServices;

namespace Padoru
{
    /// <summary>
    /// Asks Windows which networks this PC is on. Its label, private or public, isn't used, as many people's own Wi-Fi is
    /// labelled public. Slow, so not for the window's own thread.
    /// </summary>
    sealed class Networks
    {
        const int UnknownLooks = 5;

        readonly Dictionary<string, int> unknown = new Dictionary<string, int>(); // How often Windows didn't know the network of an adapter.
        bool hasFailed;

        /// <summary>Only those that are connected.</summary>
        public NetworkFacts[] Look()
        {
            Dictionary<Guid, INetwork> known = Known();
            var all = new List<NetworkFacts>();
            foreach (NetworkInterface adapter in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (adapter.OperationalStatus != OperationalStatus.Up || adapter.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                IPInterfaceProperties properties = adapter.GetIPProperties();
                var facts = new NetworkFacts
                {
                    Adapter = adapter.Id,
                    IsCable = Tethering.IsAdapter(adapter.Description),
                    IsVpn = adapter.NetworkInterfaceType == NetworkInterfaceType.Ppp || adapter.NetworkInterfaceType == NetworkInterfaceType.Tunnel,
                    // Those that start with 169.254 are what Windows makes up until it gets a real one.
                    Addresses = properties.UnicastAddresses.Where(a => a.Address.AddressFamily == AddressFamily.InterNetwork && !a.Address.ToString().StartsWith("169.254."))
                        .Select(a => Tuple.Create(a.Address, a.IPv4Mask)).ToArray(),
                };
                facts.HasAddress = facts.Addresses.Length > 0;
                string router = properties.GatewayAddresses.Select(g => g.Address.ToString()).FirstOrDefault(g => g != "0.0.0.0" && g != "::");
                facts.HasGateway = router != null;
                Guid id;
                INetwork network;
                if (Guid.TryParse(adapter.Id, out id) && known.TryGetValue(id, out network))
                {
                    facts.Id = network.GetNetworkId().ToString("N");
                    facts.Name = network.GetName();
                    unknown.Remove(adapter.Id);
                }
                else if (facts.HasGateway && facts.HasAddress)
                {
                    // It takes a moment. If Windows never says, many networks look the same, but it's better than never asking.
                    int looks;
                    unknown.TryGetValue(adapter.Id, out looks);
                    unknown[adapter.Id] = ++looks;
                    if (looks >= UnknownLooks) facts.Id = "router-" + router;
                }
                all.Add(facts);
            }
            return all.ToArray();
        }

        /// <summary>By their adapter.</summary>
        Dictionary<Guid, INetwork> Known()
        {
            var known = new Dictionary<Guid, INetwork>();
            try
            {
                var manager = (INetworkListManager)Activator.CreateInstance(Type.GetTypeFromCLSID(new Guid("DCB00C01-570F-4A9B-8D69-199FDBA5723B")));
                foreach (INetworkConnection connection in manager.GetNetworkConnections()) known[connection.GetAdapterId()] = connection.GetNetwork();
            }
            catch (COMException e) { LogOnce(e); } // One of them can go away meanwhile, and the service can be off.
            catch (UnauthorizedAccessException e) { LogOnce(e); }
            return known;
        }

        void LogOnce(Exception e)
        {
            if (!hasFailed) Log.Write("Windows didn't say which networks these are: " + e.Message);
            hasFailed = true;
        }

        // From netlistmgr.h. Their order matters, also for what isn't used here.

        [ComImport, Guid("DCB00000-570F-4A9B-8D69-199FDBA5723B"), InterfaceType(ComInterfaceType.InterfaceIsDual)]
        interface INetworkListManager
        {
            IEnumerable GetNetworks(int flags);
            INetwork GetNetwork(Guid id);
            IEnumerable GetNetworkConnections();
        }

        [ComImport, Guid("DCB00005-570F-4A9B-8D69-199FDBA5723B"), InterfaceType(ComInterfaceType.InterfaceIsDual)]
        interface INetworkConnection
        {
            INetwork GetNetwork();
            bool IsConnectedToInternet { get; }
            bool IsConnected { get; }
            int GetConnectivity();
            Guid GetConnectionId();
            Guid GetAdapterId();
        }

        [ComImport, Guid("DCB00002-570F-4A9B-8D69-199FDBA5723B"), InterfaceType(ComInterfaceType.InterfaceIsDual)]
        interface INetwork
        {
            string GetName();
            void SetName(string name);
            string GetDescription();
            void SetDescription(string description);
            Guid GetNetworkId();
        }
    }
}
