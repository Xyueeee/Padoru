using System;
using System.Linq;
using System.Net;

namespace Padoru
{
    static class WiredTests
    {
        public static void Run(Action<string, object, object> check)
        {
            // Also in the phone app's MidiFramingTest.kt. If it changes here, change it there.
            byte[] report = Hex.Parse("01010008ff7f00000000000000ff"), wrapped = Hex.Parse("f07d1001010008" + "7f7f0040000000000000" + "7ff7");
            check("wraps a report for MIDI", Hex.Text(wrapped), Hex.Text(MidiFraming.Wrap(report)));
            var framing = new MidiFraming();
            check("a piece isn't a message yet", 0, framing.Read(wrapped, 5).Count);
            check("the rest completes it", Hex.Text(report), Hex.Text(framing.Read(wrapped.Skip(5).ToArray(), wrapped.Length - 5).Single()));
            byte[] all = Enumerable.Range(0, 200).Select(i => (byte)(i + 56)).ToArray(), sent = MidiFraming.Wrap(all);
            check("only the ends use the top bit", 2, sent.Count(b => b >= 0x80));
            check("any bytes survive", true, framing.Read(sent, sent.Length).Single().SequenceEqual(all));
            byte[] twice = Hex.Parse("f07d00").Concat(wrapped).Concat(new byte[] { 0x90, 1, 2, 0xF8 }).Concat(wrapped).ToArray();
            check("a cut off message doesn't spoil the next", 2, framing.Read(twice, twice.Length).Count);
            check("other devices' messages are ignored", 0, framing.Read(new byte[] { 0xF0, 0x41, 1, 2, 0xF7 }, 5).Count);

            // Also in the phone app's CableProtocolTest.kt.
            check("what the cable is for next", "506164010802", Hex.Text(Wired.NextMessage(CableNext.Tethering)));

            check("tethering, the older kind", true, Tethering.IsAdapter("Remote NDIS based Internet Sharing Device #2"));
            check("tethering, the newer kind", true, Tethering.IsAdapter("UsbNcm Host Device"));
            check("tethering, with a phone maker's driver", true, Tethering.IsAdapter("SAMSUNG Mobile USB Remote NDIS Network Device"));
            check("not Wi-Fi", false, Tethering.IsAdapter("Intel(R) Wi-Fi 6 AX201 160MHz"));
            IPAddress own = IPAddress.Parse("192.168.42.10"), mask = IPAddress.Parse("255.255.255.0");
            check("a phone on the cable's network", true, Tethering.IsSameNetwork(own, mask, IPAddress.Parse("192.168.42.129")));
            check("a phone on another network", false, Tethering.IsSameNetwork(own, mask, IPAddress.Parse("192.168.1.129")));

            check("names", "Wired (WinUSB), Wired (MIDI), Wired (USB Tethering), Bluetooth, Wi-Fi",
                string.Join(", ", new[] { "usb:x", "midi:phone", "tether:ab", "bluetooth:ab", "ab" }.Select(Wired.ConnectionOf)));
        }
    }
}
