namespace Padoru
{
    /// <summary>The ways to use the cable. The numbers are saved, so don't change them.</summary>
    enum WiredType { WinUsb = 0, Midi = 1, Tethering = 2 }

    /// <summary>What the user wants to use the cable for next. Must match the phone app's CableProtocol.kt.</summary>
    enum CableNext { Files = 0, Midi = 1, Tethering = 2 }

    /// <summary>How connections are told apart by their ids.</summary>
    static class Wired
    {
        /// <summary>What the ids of connections start with. Those over Wi-Fi are just the phone's id.</summary>
        public const string UsbPrefix = "usb:", MidiPrefix = "midi:", TetherPrefix = "tether:", BluetoothPrefix = "bluetooth:";

        /// <summary>
        /// Said to a phone before letting go of its cable. Only the user can change a phone's USB mode, but the phone app can
        /// open the right place for it.
        /// </summary>
        public static byte[] NextMessage(CableNext next)
        {
            return new byte[] { (byte)'P', (byte)'a', (byte)'d', 1, 8, (byte)next };
        }

        /// <summary>What to call this connection.</summary>
        public static string ConnectionOf(string connection)
        {
            return connection.StartsWith(UsbPrefix) ? "Wired (WinUSB)" : connection.StartsWith(MidiPrefix) ? "Wired (MIDI)"
                : connection.StartsWith(TetherPrefix) ? "Wired (USB Tethering)" : connection.StartsWith(BluetoothPrefix) ? "Bluetooth" : "Wi-Fi";
        }
    }
}
