using System;
using System.Linq;
using System.Net;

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

        public static bool IsSameNetwork(IPAddress own, IPAddress mask, IPAddress other)
        {
            byte[] a = own.GetAddressBytes(), m = mask.GetAddressBytes(), b = other.GetAddressBytes();
            return m.Any(part => part != 0) && a.Length == b.Length && a.Select((part, i) => (part & m[i]) == (b[i] & m[i])).All(same => same);
        }
    }
}
