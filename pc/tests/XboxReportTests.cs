using System;
using System.Linq;

namespace Padoru
{
    static class XboxReportTests
    {
        static int failures;

        static int Main()
        {
            // Bit positions in Padoru's report, in the order of the phone app's Button enum.
            Button("A", 0, 0x1000);
            Button("B", 1, 0x2000);
            Button("X", 2, 0x4000);
            Button("Y", 3, 0x8000);
            Button("LB", 4, 0x0100);
            Button("RB", 5, 0x0200);
            Button("Back", 6, 0x0020);
            Button("Start", 7, 0x0010);
            Button("L3", 8, 0x0040);
            Button("R3", 9, 0x0080);
            Button("Guide", 10, 0x0400);

            int[] hats = { 1, 1 | 8, 8, 2 | 8, 2, 2 | 4, 4, 1 | 4, 0 };
            for (int hat = 0; hat < hats.Length; hat++)
                Check("hat " + hat, hats[hat], U16(XboxReport.FromPhone(Phone(hat: hat)), 0));

            byte[] sticks = XboxReport.FromPhone(Phone(lx: 32767, ly: 32767, rx: -32767, ry: -16384));
            Check("left stick right", 32767, S16(sticks, 4));
            Check("left stick down is negative on Xbox", -32767, S16(sticks, 6));
            Check("right stick left", -32767, S16(sticks, 8));
            Check("right stick up is positive on Xbox", 16384, S16(sticks, 10));

            byte[] triggers = XboxReport.FromPhone(Phone(lt: 255, rt: 128));
            Check("LT full", 255, (int)triggers[2]);
            Check("RT half", 128, (int)triggers[3]);

            Check("idle phone gives neutral pad", true, XboxReport.FromPhone(Phone()).SequenceEqual(XboxReport.Neutral));
            Check("nothing pressed", "", Pressed(Phone()));
            Check("buttons are listed", "A, Y, LB, Start, Guide", Pressed(Phone(buttons: 1 | 1 << 3 | 1 << 4 | 1 << 7 | 1 << 10)));
            Check("so are diagonals", "D-pad up, D-pad right", Pressed(Phone(hat: 1)));
            Check("and triggers and sticks", "LT, RT, Left stick, Right stick", Pressed(Phone(lt: 1, rt: 255, lx: -1, ry: 9000)));

            Check("other report ids are ignored", true, XboxReport.FromPhone(new byte[14]) == null);
            Check("short reports are ignored", true, XboxReport.FromPhone(new byte[] { 1, 0, 0 }) == null);

            WifiHostTests.Run(Check);
            MidiPortTests.Run(Check);
            PairingsTests.Run(Check);
            PersistentTests.Run(Check);
            WatcherTests.Run(Check);
            DeviceBookTests.Run(Check);
            ControllersTests.Run(Check);
            PlayersTests.Run(Check);
            FlashTests.Run(Check);
            FeedbackTests.Run(Check);
            RumbleTestTests.Run(Check);
            LatencyTests.Run(Check);
            UpdateRateTests.Run(Check);
            DriverInstallerTests.Run(Check);
            UsbPhonesTests.Run(Check);
            CableUseTests.Run(Check);
            HandoverTests.Run(Check);
            LinkLogTests.Run(Check);
            Check("nothing is used", false, XboxReport.IsUsed(XboxReport.Neutral));
            Check("a worn stick doesn't count", false, XboxReport.IsUsed(XboxReport.FromPhone(Phone(lx: 5000, ry: -5000, lt: 10))));
            Check("a button counts", true, XboxReport.IsUsed(XboxReport.FromPhone(Phone(buttons: 1))));
            Check("so does a stick", true, XboxReport.IsUsed(XboxReport.FromPhone(Phone(ry: -20000))));
            Check("and a trigger", true, XboxReport.IsUsed(XboxReport.FromPhone(Phone(rt: 60))));
            WiredTests.Run(Check);
            ModeSyncTests.Run(Check);
            LogTests.Run(Check);
            FocusKeeperTests.Run(Check);
            PhonePadTests.Run(Check);
            BluetoothPhonesTests.Run(Check);
            HidingTests.Run(Check);
            AdoptionsTests.Run(Check);
            PlacesTests.Run(Check);
            GuidesTests.Run(Check);
            SettingsTests.Run(Check);
            TransferTests.Run(Check);
            NetworkBookTests.Run(Check);
            SafeFileTests.Run(Check);

            Console.WriteLine(failures == 0 ? "All passed" : failures + " failed");
            return failures == 0 ? 0 : 1;
        }

        static void Button(string name, int bit, int expected)
        {
            Check(name, expected, U16(XboxReport.FromPhone(Phone(buttons: 1 << bit)), 0));
        }

        static string Pressed(byte[] phone) { return XboxReport.Pressed(XboxReport.FromPhone(phone)); }

        static byte[] Phone(int buttons = 0, int hat = 8, int lx = 0, int ly = 0, int rx = 0, int ry = 0, int lt = 0, int rt = 0)
        {
            return new[] { 1, buttons, buttons >> 8, hat, lx, lx >> 8, ly, ly >> 8, rx, rx >> 8, ry, ry >> 8, lt, rt }
                .Select(v => (byte)v).ToArray();
        }

        static int U16(byte[] r, int i) { return r == null ? -1 : BitConverter.ToUInt16(r, i); }
        static int S16(byte[] r, int i) { return r == null ? -1 : BitConverter.ToInt16(r, i); }

        static void Check(string name, object expected, object actual)
        {
            if (Equals(expected, actual)) return;
            failures++;
            Console.WriteLine("FAIL " + name + ": expected " + expected + ", got " + actual);
        }
    }
}
