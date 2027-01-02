using System;

namespace Padoru
{
    static class UsbPhonesTests
    {
        public static void Run(Action<string, object, object> check)
        {
            check("the question of the latency test", "506164010d2a", Hex.Text(UsbPhones.QuestionOf(42)));
            check("its answer", "2a3412", Hex.Text(UsbPhones.AnswerIn(Hex.Parse("506164010e2a3412"))));
            check("not something else of that size", true, UsbPhones.AnswerIn(Hex.Parse("5061640108020304")) == null && UsbPhones.AnswerIn(new byte[UsbPhones.ReportSize]) == null);
            check("accessory mode", true, UsbPhones.IsAccessory(@"USB\VID_18D1&PID_2D00\ABC"));
            check("accessory mode with debugging, as a path", true, UsbPhones.IsAccessory(@"\\?\usb#vid_18d1&pid_2d01&mi_00#7&1&0&0000#{x}"));
            check("another Google device isn't", false, UsbPhones.IsAccessory(@"USB\VID_18D1&PID_4EE8\ABC"));

            var data = new[] { @"USB\MS_COMP_MTP", @"USB\Class_ff&SubClass_ff&Prot_00" };
            check("the accessory's data", true, UsbSetup.IsAccessoryData(@"USB\VID_18D1&PID_2D01&MI_00\7&1&0&0000", data));
            // What phones say about themselves over USB.
            foreach (string[] said in new[] { new[] { "OPPO A96", "OPPO A96" }, new[] { "SAMSUNG_Android", "SAMSUNG Android" }, new[] { " Pixel 9 ", "Pixel 9" }, new[] { "Android", null }, new[] { "MTP", null }, new[] { "", null } })
                check("the phone's name from \"" + said[0] + "\"", said[1], UsbSetup.NameFrom(said[0]));
            // What the cable's setup calls a phone: its name here, then what Windows knows, and only then what its driver is called.
            check("a phone's name here comes first", "My phone", UsbSetup.NameToShow("My phone", "OPPO A96", "OPPO A96", false));
            check("a phone in MIDI mode has its own name", "OPPO A96", UsbSetup.NameToShow(null, "OPPO A96", "2- MIDI function", true));
            check("a phone without a name here yet", "OPPO A96", UsbSetup.NameToShow(DeviceBook.Unnamed, "OPPO A96", "MIDI function", true));
            check("a driver's name that's the phone's", "Pixel 9", UsbSetup.NameToShow(null, null, "Pixel 9", false));
            check("never just \"MIDI function\"", "Android phone", UsbSetup.NameToShow(null, null, "MIDI function", true));
            check("not its debugging", false, UsbSetup.IsAccessoryData(@"USB\VID_18D1&PID_2D01&MI_01\7&1&0&0001",
                new[] { @"USB\MS_COMP_WINUSB", @"USB\Class_ff&SubClass_42&Prot_01" }));
            check("not the whole phone", false, UsbSetup.IsAccessoryData(@"USB\VID_18D1&PID_2D01\ABC", new[] { @"USB\COMPOSITE" }));
            check("not a phone in file transfer", false, UsbSetup.IsAccessoryData(@"USB\VID_22D9&PID_2765&MI_00\7&1&0&0000", data));

            check("a phone's version", "0419", UsbSetup.Version(new[] { @"USB\VID_22D9&PID_2765&REV_0419&MI_00", @"USB\VID_22D9&PID_2765&MI_00" }));
            check("or none", true, UsbSetup.Version(new[] { @"USB\VID_22D9&PID_2765" }) == null);
            var media = new Guid("4D36E96C-E325-11CE-BFC1-08002BE10318");
            string[] bare = { @"USB\COMPAT_VID_18D1&Class_FF&SubClass_FF&Prot_00" };
            check("follows a phone into accessory mode without a driver, as with debugging off", true,
                UsbSetup.CanSwitch(Guid.Empty, "OPPO A96", @"USB\VID_18D1&PID_2D00\ABC", bare));
            check("but not an unknown device without one", false, UsbSetup.CanSwitch(Guid.Empty, "Thing", @"USB\VID_1234&PID_2D00\ABC", bare));
            string[] mark = { UsbSetup.Interface.ToString("B") };
            check("a phone on WinUSB is ours", true, UsbSetup.IsOurs(mark, "WINUSB"));
            check("but not once Windows put its file transfer driver back", false, UsbSetup.IsOurs(mark, "WUDFWpdMtp"));
            check("nor another app's WinUSB device", false, UsbSetup.IsOurs(null, "WINUSB"));
            check("a phone in MIDI mode", true, UsbSetup.IsMidi(media, "MIDI function"));
            check("a second phone in MIDI mode", true, UsbSetup.IsMidi(media, "2- MIDI function"));
            check("a MIDI mode, also with another driver", true, UsbSetup.IsMidiMode(new[] { @"USB\COMPAT_VID_18d1&Class_01", @"USB\Class_01&SubClass_01&Prot_00" }));
            check("file transfer isn't", false, UsbSetup.IsMidiMode(data));
            check("automatic takes a phone on the cable", true, UsbPhones.MayInvite(ConnectionMode.Automatic, false));
            check("unless that ends tethering", false, UsbPhones.MayInvite(ConnectionMode.Automatic, true));
            check("which the user can still choose", true, UsbPhones.MayInvite(ConnectionMode.WinUsb, true));
            check("but not while it's wireless", false, UsbPhones.MayInvite(ConnectionMode.WiFi, false));
            check("nor for MIDI or tethering", "False False", UsbPhones.MayInvite(ConnectionMode.Midi, false) + " " + UsbPhones.MayInvite(ConnectionMode.Tethering, false));
            var known = new[] { "ABC" };
            check("a known phone that only shows its debugging", true, UsbSetup.IsOnlyDebugging("ABC", known, new[] { "ABC", "XYZ" }));
            check("not one that shows more", false, UsbSetup.IsOnlyDebugging("ABC", known, new[] { "ABC", "ABC" }));
            check("not a phone the user didn't choose", false, UsbSetup.IsOnlyDebugging("XYZ", known, new[] { "ABC", "XYZ" }));
            check("not a phone without a serial number", false, UsbSetup.IsOnlyDebugging(null, known, new[] { "ABC", null }));
            var net = new Guid("4D36E972-E325-11CE-BFC1-08002BE10318");
            const string Samsung = "SAMSUNG Mobile USB Remote NDIS Network Device";
            check("a phone that's tethering", true, UsbSetup.IsTetheringPhone(net, Samsung, "ABC", known));
            check("not something else that shares a network", false, UsbSetup.IsTetheringPhone(net, Samsung, "XYZ", known));
            check("not a USB network card", false, UsbSetup.IsTetheringPhone(net, "Realtek USB GbE Family Controller", "ABC", known));
            check("not a headset", false, UsbSetup.IsMidi(media, "USB Audio Device"));

            // Also in the phone app's CableProtocolTest.kt. If it changes here, change it there.
            byte[] xbox = XboxReport.FromPhone(Hex.Parse("01010008ff7f00000000000000ff"));
            check("understands the phone's cable report", "A, RT, Left stick", xbox == null ? "nothing" : XboxReport.Pressed(xbox));

            check("ordinary starts aren't USB setup", true, UsbSetup.Handle(new string[0]) == null);
        }
    }
}
