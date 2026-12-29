using System;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace Padoru
{
    /// <summary>Recognises the network that a phone shares over its cable. Everything else works as over Wi-Fi.</summary>
    static class Tethering
    {
        public static bool IsAdapter(string description)
        {
            // Some phone makers have their own driver, with their name in front.
            return new[] { "Remote NDIS", "RNDIS", "UsbNcm" }.Any(kind => description.IndexOf(kind, StringComparison.OrdinalIgnoreCase) >= 0);
        }

        /// <summary>Whether this address is on the other end of a cable.</summary>
        public static bool Has(NetworkInterface[] networks, IPAddress address)
        {
            return networks.Where(n => n.OperationalStatus == OperationalStatus.Up && IsAdapter(n.Description))
                .SelectMany(n => n.GetIPProperties().UnicastAddresses)
                .Any(a => a.Address.AddressFamily == AddressFamily.InterNetwork && IsSameNetwork(a.Address, a.IPv4Mask, address));
        }

        public static bool IsSameNetwork(IPAddress own, IPAddress mask, IPAddress other)
        {
            byte[] a = own.GetAddressBytes(), m = mask.GetAddressBytes(), b = other.GetAddressBytes();
            return m.Any(part => part != 0) && a.Length == b.Length && a.Select((part, i) => (part & m[i]) == (b[i] & m[i])).All(same => same);
        }
    }
}
