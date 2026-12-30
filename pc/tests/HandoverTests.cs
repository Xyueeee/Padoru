using System;

namespace Padoru
{
    static class HandoverTests
    {
        const string Phone = "0102030405060708", Usb = "usb:1", Midi = "midi:1", Bluetooth = "bluetooth:1";

        public static void Run(Action<string, object, object> check)
        {
            long now = 0;
            var handover = new Handover(() => now);
            Func<ConnectionMode, string, bool> takes = (mode, connection) => handover.Takes(Phone, mode, connection);
            Action<ConnectionMode, string, int> run = (mode, connection, ms) => { for (long end = now + ms; now < end; now += 100) takes(mode, connection); };

            check("what the user chose always counts", true, takes(ConnectionMode.WinUsb, Usb));
            run(ConnectionMode.WinUsb, Usb, 5000);
            check("the old connection plays on after another is chosen", true, takes(ConnectionMode.Midi, Usb));
            now += 60000;
            check("for as long as the new one isn't there", true, takes(ConnectionMode.Midi, Phone));
            takes(ConnectionMode.Midi, Midi);
            run(ConnectionMode.Midi, Midi, Handover.SteadyMs - 100);
            check("and a moment longer, until that's steady", true, takes(ConnectionMode.Midi, Phone));
            run(ConnectionMode.Midi, Midi, 200);
            check("then only the new one counts", "False True", takes(ConnectionMode.Midi, Phone) + " " + takes(ConnectionMode.Midi, Midi));
            now += Handover.QuietMs;
            check("if it's lost, another may help out", true, takes(ConnectionMode.Midi, Phone));
            takes(ConnectionMode.Midi, Midi);
            check("until it's steady again", true, takes(ConnectionMode.Midi, Phone));

            var taking = new Handover(() => now);
            check("a phone that isn't there doesn't need its cable", false, taking.NeedsOnly(Phone, Wired.MidiPrefix));
            taking.Takes(Phone, ConnectionMode.WinUsb, Midi);
            check("one that only plays over MIDI does", true, taking.NeedsOnly(Phone, Wired.MidiPrefix));
            taking.Takes(Phone, ConnectionMode.WinUsb, Bluetooth);
            check("but not once another connection helps out", false, taking.NeedsOnly(Phone, Wired.MidiPrefix));
            var leaving = new Handover(() => now);
            for (int i = 0; i < 30; i++, now += 100) leaving.Takes(Phone, ConnectionMode.WinUsb, Usb);
            check("nothing could help out yet", false, leaving.HasOther(Phone, Usb));
            check("one that isn't needed doesn't count", false, leaving.Takes(Phone, ConnectionMode.WinUsb, Bluetooth));
            check("but it could help out", true, leaving.HasOther(Phone, Usb));
            check("another phone's can't", false, leaving.HasOther("other", Usb));
            leaving.LetGo(Phone, Midi);
            check("only the chosen one can let go", false, leaving.Takes(Phone, ConnectionMode.WinUsb, Bluetooth));
            leaving.LetGo(Phone, Usb);
            check("once that does, the other one counts at once", true, leaving.Takes(Phone, ConnectionMode.WinUsb, Bluetooth));
            leaving.Takes(Phone, ConnectionMode.WinUsb, Usb);
            check("also while the last input still comes from the first", true, leaving.Takes(Phone, ConnectionMode.WinUsb, Bluetooth));
            now += Handover.QuietMs;
            check("one that went quiet can't help out", false, leaving.HasOther(Phone, Usb));

            run(ConnectionMode.Midi, Midi, 5000);
            check("a new choice starts over", true, takes(ConnectionMode.WiFi, Midi));
            run(ConnectionMode.WiFi, Phone, 5000);
            check("tethering isn't Wi-Fi", false, takes(ConnectionMode.WiFi, Wired.TetherPrefix + Phone));
            check("Bluetooth goes too, once it isn't needed", false, takes(ConnectionMode.WiFi, Bluetooth));
            check("other phones don't matter", true, handover.Takes("other", ConnectionMode.WiFi, Bluetooth));

            foreach (string any in new[] { Usb, Midi, Phone, Bluetooth, Wired.TetherPrefix + Phone })
            {
                run(ConnectionMode.Automatic, any, 5000);
                check("when automatic, everything counts, " + any, true, takes(ConnectionMode.Automatic, Bluetooth) && takes(ConnectionMode.Automatic, Phone));
            }
            check("games see a plain controller by itself, so it never counts twice", false, takes(ConnectionMode.Plain, Bluetooth));
            check("what it used before may help until it's one", true, takes(ConnectionMode.Plain, Phone));
        }
    }
}
