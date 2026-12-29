using System;
using System.Collections.Generic;

namespace Padoru
{
    /// <summary>The rules are also in the phone app's ModeSyncTest.kt, from the other side.</summary>
    static class ModeSyncTests
    {
        static string After(ConnectionMode mode, bool isNew, ConnectionMode theirs, bool isTheirsNew)
        {
            string adopted = "";
            var pc = new ModeSync(mode, isNew, delegate { }) { OnAdopted = before => adopted = ", was " + before };
            pc.Hear("phone", theirs, isTheirsNew);
            return pc.Mode + (pc.IsNew ? ", new" : "") + adopted;
        }

        /// <summary>The phone's half, as in its ModeSync.kt.</summary>
        sealed class Phone
        {
            public ConnectionMode Mode;
            public bool IsNew;

            public void Hear(ConnectionMode theirs, bool isTheirsNew)
            {
                if (theirs == Mode) IsNew = false;
                else if (isTheirsNew && !IsNew) Mode = theirs;
            }
        }

        static readonly ConnectionMode[] All = (ConnectionMode[])Enum.GetValues(typeof(ConnectionMode));

        /// <summary>From every mode to every other, changed on either side.</summary>
        static void EveryChange(Action<string, object, object> check)
        {
            foreach (ConnectionMode from in All)
                foreach (ConnectionMode to in All)
                    foreach (bool isOnPc in new[] { false, true })
                    {
                        var pc = new ModeSync(from, false, delegate { });
                        var phone = new Phone { Mode = from };
                        if (isOnPc) pc.Pick(to);
                        else
                        {
                            phone.Mode = to;
                            phone.IsNew = true;
                        }
                        // The connection they had has to last until the other side knows.
                        check("can still be told, " + from + " to " + to, true, !isOnPc || pc.MayUseBluetooth);
                        for (int i = 0; i < 2; i++)
                        {
                            phone.Hear(pc.Mode, pc.IsNew);
                            pc.Hear("phone", phone.Mode, phone.IsNew);
                        }
                        phone.Hear(pc.Mode, pc.IsNew);
                        check(from + " to " + to + (isOnPc ? " on the PC" : " on the phone"), to + " " + to + " False False",
                            pc.Mode + " " + phone.Mode + " " + pc.IsNew + " " + phone.IsNew);
                        check("says what to do for " + to, true, ModeSync.Waiting(to, true).Contains("\n"));
                    }
        }

        /// <summary>Someone keeps changing it on both sides, while most messages arrive late or never.</summary>
        static void FastChanges(Action<string, object, object> check)
        {
            var random = new Random(1);
            int fights = 0, lost = 0;
            for (int round = 0; round < 500; round++)
            {
                var pc = new ModeSync(All[random.Next(All.Length)], false, delegate { });
                var phone = new Phone { Mode = All[random.Next(All.Length)] };
                var toPhone = new Queue<Tuple<ConnectionMode, bool>>();
                var toPc = new Queue<Tuple<ConnectionMode, bool>>();
                for (int i = 0; i < 200; i++)
                {
                    bool isOver = i >= 160;
                    if (!isOver && random.Next(3) == 0) pc.Pick(All[random.Next(All.Length)]);
                    if (!isOver && random.Next(3) == 0)
                    {
                        phone.Mode = All[random.Next(All.Length)];
                        phone.IsNew = true;
                    }
                    if (isOver || random.Next(2) == 0) toPhone.Enqueue(Tuple.Create(pc.Mode, pc.IsNew));
                    if (isOver || random.Next(2) == 0) toPc.Enqueue(Tuple.Create(phone.Mode, phone.IsNew));
                    if (toPhone.Count > 0 && (isOver || random.Next(2) == 0)) { var m = toPhone.Dequeue(); phone.Hear(m.Item1, m.Item2); }
                    if (toPc.Count > 0 && (isOver || random.Next(2) == 0)) { var m = toPc.Dequeue(); pc.Hear("phone", m.Item1, m.Item2); }
                }
                while (toPhone.Count > 0) { var m = toPhone.Dequeue(); phone.Hear(m.Item1, m.Item2); }
                while (toPc.Count > 0) { var m = toPc.Dequeue(); pc.Hear("phone", m.Item1, m.Item2); }
                for (int i = 0; i < 3; i++)
                {
                    phone.Hear(pc.Mode, pc.IsNew);
                    pc.Hear("phone", phone.Mode, phone.IsNew);
                }
                ConnectionMode end = pc.Mode;
                if (end != phone.Mode || pc.IsNew || phone.IsNew) fights++;

                // Once it's quiet, a single choice always gets through.
                ConnectionMode last = All[random.Next(All.Length)];
                pc.Pick(last);
                phone.Hear(pc.Mode, pc.IsNew);
                pc.Hear("phone", phone.Mode, phone.IsNew);
                if (pc.Mode != last || phone.Mode != last || pc.IsNew) lost++;
            }
            check("they never keep fighting", 0, fights);
            check("the last choice counts", 0, lost);
        }

        static void Allowed(Action<string, object, object> check)
        {
            string[] phones = { "usb:x", "midi:x", "tether:x", "x" }; // In the order of the modes.
            foreach (ConnectionMode mode in All)
                for (int i = 0; i < phones.Length; i++)
                    check(phones[i] + " in " + mode, mode == ConnectionMode.Automatic || (int)mode == i + 1, ModeSync.Allows(mode, phones[i]));
            check("tells the phone that automatic takes tethering", (byte)2, new ModeSync(ConnectionMode.Automatic, false, delegate { }).StateFor("x")[2]);
            check("Bluetooth from an older version", true, ModeSync.Allows(ConnectionMode.WiFi, PhonePad.Id));
            check("but not next to a plain controller", false, ModeSync.Allows(ConnectionMode.Plain, PhonePad.Id));
        }

        static void TwoPhones(Action<string, object, object> check)
        {
            long now = 0;
            int changes = 0;
            var pc = new ModeSync(ConnectionMode.Automatic, false, delegate { changes++; }, () => now) { OnAdopted = delegate { } };
            for (int i = 0; i < 100; i++, now += 150)
            {
                pc.Hear("one", ConnectionMode.WiFi, false);
                pc.Hear("two", ConnectionMode.Midi, false);
            }
            check("two phones don't fight", "WiFi 1", pc.Mode + " " + changes);
            pc.Hear("two", ConnectionMode.Midi, true);
            pc.Hear("one", ConnectionMode.WiFi, false);
            check("a new choice counts from any phone", ConnectionMode.Midi, pc.Mode);
            pc.Pick(ConnectionMode.Tethering);
            pc.Hear("one", ConnectionMode.Tethering, false);
            pc.Hear("two", ConnectionMode.Midi, false);
            check("nor against a choice made here", "Tethering False", pc.Mode + " " + pc.IsNew);
            pc.Follow("two");
            check("the mode of a phone that starts counts at once", ConnectionMode.Midi, pc.Mode);
            pc.Hear("one", ConnectionMode.WiFi, false);
            check("and that of the one before doesn't any more", ConnectionMode.Midi, pc.Mode);
            pc.Follow("one");
            now += 3000;
            pc.Hear("two", ConnectionMode.Midi, false);
            check("the other one counts once the first is gone", ConnectionMode.Midi, pc.Mode);
        }

        static void Bluetooth(Action<string, object, object> check)
        {
            var pc = new ModeSync(ConnectionMode.Automatic, false, delegate { });
            check("an older phone says nothing over Bluetooth", false, pc.HearBluetooth(Hex.Parse("0101070800000000000000000000")));
            check("a newer one does", true, pc.HearBluetooth(Hex.Parse("01017f0800000000000000000000")));
            check("and it's taken over", ConnectionMode.Plain, pc.Mode);
            check("without pressing anything", XboxReport.Pressed(XboxReport.FromPhone(Hex.Parse("0101070800000000000000000000"))),
                XboxReport.Pressed(XboxReport.FromPhone(Hex.Parse("01017f0800000000000000000000"))));
        }

        public static void Run(Action<string, object, object> check)
        {
            const ConnectionMode wifi = ConnectionMode.WiFi, midi = ConnectionMode.Midi;
            check("takes over what was just chosen on the phone", "WiFi, was Midi", After(midi, false, wifi, true));
            check("and what was chosen while they were apart", "WiFi, was Midi", After(midi, false, wifi, false));
            check("waits for the phone to take over a new choice", "Midi, new", After(midi, true, wifi, false));
            check("the phone goes first if both were changed", "WiFi, was Midi", After(midi, true, wifi, true));
            check("a choice isn't new once the phone has it", "Midi", After(midi, true, midi, false));

            // Both sides, talking until nothing changes.
            foreach (bool isPcNew in new[] { false, true })
                foreach (bool isPhoneNew in new[] { false, true })
                {
                    var pc = new ModeSync(midi, isPcNew, delegate { });
                    ConnectionMode phone = wifi;
                    bool isNew = isPhoneNew;
                    for (int i = 0; i < 3; i++)
                    {
                        if (pc.Mode == phone) isNew = false;
                        else if (pc.IsNew && !isNew) phone = pc.Mode;
                        pc.Hear("phone", phone, isNew);
                    }
                    check("they end up the same, " + isPcNew + " " + isPhoneNew, (isPcNew && !isPhoneNew ? midi : wifi) + " False False",
                        (pc.Mode == phone ? phone.ToString() : "different") + " " + pc.IsNew + " " + isNew);
                }

            EveryChange(check);
            FastChanges(check);

            Allowed(check);
            TwoPhones(check);
            Bluetooth(check);

            string saved = "";
            var sync = new ModeSync(ConnectionMode.Automatic, false, (m, n) => saved = m + " " + n);
            sync.Pick(midi);
            check("saves a choice", "Midi True", saved);
            check("says it over the cable", "50616401090201", Hex.Text(sync.CableMessage("phone")).Substring(0, 14));
            check("and over Bluetooth", (byte)0x12, sync.BluetoothMessage);
            check("hears the phone over the cable", true, sync.HearCable("phone", Hex.Parse("50616401090401000102030405060708")));
            check("and takes it over", wifi, sync.Mode);
            check("ignores a mode it doesn't know", false, sync.HearCable("phone", Hex.Parse("50616401090701000102030405060708")));
            check("knows which phone is on the cable", "0102030405060708", sync.DeviceOf("phone"));
            check("which can also be on the network", "0102030405060708", sync.DeviceOf("tether:0102030405060708"));
            sync.IsReplaced = phone => phone == "phone";
            check("tells a phone that another took over", "True False", (sync.StateFor("phone")[2] == 3) + " " + (sync.StateFor("other")[2] == 3));
            check("and other messages", false, sync.HearCable("phone", Hex.Parse("01010008ff7f00000000000000ff")));

            check("a plain controller is left alone", false, new ModeSync(ConnectionMode.Plain, false, delegate { }).MayUseBluetooth);
            check("tethering that's missing", true, ModeSync.Waiting(ConnectionMode.Tethering, true).StartsWith("Waiting for USB Tethering"));
            check("automatic doesn't ask for it", false, ModeSync.Waiting(ConnectionMode.Automatic, true).Contains("Tethering"));
            check("says how to use the cable", true, ModeSync.Connected(ConnectionMode.Automatic, "Wi-Fi", true).Contains("Set up"));
            check("not if it's set up", false, ModeSync.Connected(ConnectionMode.Automatic, "Wi-Fi", false).Contains("Set up"));
            check("nor while the cable is used", false, ModeSync.Connected(ConnectionMode.Automatic, "Wired (MIDI)", true).Contains("Set up"));
            check("nor if the user chose Wi-Fi", false, ModeSync.Connected(ConnectionMode.WiFi, "Wi-Fi", true).Contains("Set up"));
            check("which doesn't matter on Wi-Fi", true, ModeSync.Waiting(wifi, true).StartsWith("Waiting for Wi-Fi"));
        }
    }
}
