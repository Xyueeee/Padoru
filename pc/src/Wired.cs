using System;
using System.IO;

namespace Padoru
{
    /// <summary>The ways to use the cable. The numbers are saved, so don't change them.</summary>
    enum WiredType { WinUsb = 0, Midi = 1, Tethering = 2 }

    /// <summary>What the user wants to use the cable for next. Must match the phone app's CableProtocol.kt.</summary>
    enum CableNext { Files = 0, Midi = 1, Tethering = 2 }

    /// <summary>Which way of using the cable the user picked, and how phones on it are told apart from others.</summary>
    static class Wired
    {
        /// <summary>What the ids of wired phones start with.</summary>
        public const string UsbPrefix = "usb:", MidiPrefix = "midi:", TetherPrefix = "tether:";

        /// <summary>
        /// Said to phones before letting go of them, or null. Only the user can change a phone's USB mode, but the phone app
        /// can open the right place for it.
        /// </summary>
        public static byte[] Goodbye
        {
            get { return goodbye; }
            set { goodbye = value; }
        }

        public static byte[] NextMessage(CableNext next)
        {
            return new byte[] { (byte)'P', (byte)'a', (byte)'d', 1, 8, (byte)next };
        }

        static volatile byte[] goodbye;
        static volatile WiredType current = WiredType.WinUsb;

        public static WiredType Current { get { return current; } }

        static string SettingPath
        {
            get { return Path.Combine(Path.GetDirectoryName(Pairings.DefaultPath), "wired.txt"); }
        }

        public static void Load()
        {
            try
            {
                int saved;
                if (int.TryParse(File.ReadAllText(SettingPath), out saved) && Enum.IsDefined(typeof(WiredType), saved)) current = (WiredType)saved;
            }
            catch (IOException) { } // Never picked.
            catch (UnauthorizedAccessException) { }
        }

        public static void Pick(WiredType type)
        {
            current = type;
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(SettingPath));
                File.WriteAllText(SettingPath, ((int)type).ToString());
            }
            catch (IOException e) { Log.Write("Couldn't save the wired type: " + e.Message); }
            catch (UnauthorizedAccessException e) { Log.Write("Couldn't save the wired type: " + e.Message); }
        }

        /// <summary>How the phone with this id is connected.</summary>
        public static string ConnectionOf(string phone)
        {
            return phone.StartsWith(UsbPrefix) ? "Wired (WinUSB)" : phone.StartsWith(MidiPrefix) ? "Wired (MIDI)"
                : phone.StartsWith(TetherPrefix) ? "Wired (USB Tethering)" : phone == PhonePad.Id ? phone : "Wi-Fi";
        }
    }
}
