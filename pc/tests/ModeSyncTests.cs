using System;
using System.Linq;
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
            pc.Hear(theirs, isTheirsNew);
            return pc.Mode + (pc.IsNew ? ", new" : "") + adopted;
        }

        /// <summary>The phone's half, as in its ModeSync.kt.</summary>
        public sealed class Phone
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
                            pc.Hear(phone.Mode, phone.IsNew);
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
                    if (toPc.Count > 0 && (isOver || random.Next(2) == 0)) { var m = toPc.Dequeue(); pc.Hear(m.Item1, m.Item2); }
                }
                while (toPhone.Count > 0) { var m = toPhone.Dequeue(); phone.Hear(m.Item1, m.Item2); }
                while (toPc.Count > 0) { var m = toPc.Dequeue(); pc.Hear(m.Item1, m.Item2); }
                for (int i = 0; i < 3; i++)
                {
                    phone.Hear(pc.Mode, pc.IsNew);
                    pc.Hear(phone.Mode, phone.IsNew);
                }
                ConnectionMode end = pc.Mode;
                if (end != phone.Mode || pc.IsNew || phone.IsNew) fights++;

                // Once it's quiet, a single choice always gets through.
                ConnectionMode last = All[random.Next(All.Length)];
                pc.Pick(last);
                phone.Hear(pc.Mode, pc.IsNew);
                pc.Hear(phone.Mode, phone.IsNew);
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
            check("tells the phone that automatic takes tethering", (byte)2, new ModeSync(ConnectionMode.Automatic, false, delegate { }).State(false)[2]);
            check("Bluetooth from an older version", true, ModeSync.Allows(ConnectionMode.WiFi, "bluetooth:x"));
            check("but not next to a plain controller", false, ModeSync.Allows(ConnectionMode.Plain, "bluetooth:x"));
        }

        public static void Run(Action<string, object, object> check)
        {
            Func<string, bool, string> greyed = (current, lacksAdmin) => string.Join(" ", Enum.GetValues(typeof(ConnectionMode)).Cast<ConnectionMode>().Where(m => !ModeSync.IsPossible(m, current, lacksAdmin)));
            check("an administrator can use everything", "", greyed("1122334455667788", false));
            check("without the rights, WinUSB can't be chosen", "WinUsb", greyed("1122334455667788", true));
            check("nor from MIDI", "WinUsb", greyed(Wired.MidiPrefix + "x", true));
            check("a phone that's already on it stays there", "", greyed(Wired.UsbPrefix + "x", true));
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
                        pc.Hear(phone, isNew);
                    }
                    check("they end up the same, " + isPcNew + " " + isPhoneNew, (isPcNew && !isPhoneNew ? midi : wifi) + " False False",
                        (pc.Mode == phone ? phone.ToString() : "different") + " " + pc.IsNew + " " + isNew);
                }

            EveryChange(check);
            FastChanges(check);

            Allowed(check);

            string saved = "";
            var sync = new ModeSync(ConnectionMode.Automatic, false, (m, n) => saved = m + " " + n);
            sync.Pick(midi);
            check("saves a choice", "Midi True", saved);
            check("and tells the phone", "2 1 0", string.Join(" ", sync.State(false)));
            check("or that there's no place for it, which older versions take for an old mode", "2 2 3", string.Join(" ", sync.State(true)));
            check("which doesn't count as told", true, sync.IsNew);
            byte[] who = Hex.Parse("0100800a1b2c3d4e5f6072590000");
            check("a phone says who it is over Bluetooth", "0a1b2c3d4e5f6072", ModeSync.IdentityOf(who));
            check("and what it is", "- False True", string.Join(" ", new byte[] { 0, 2, 1 }.Select(kind =>
            {
                var said = (byte[])who.Clone();
                said[12] = kind;
                return (ModeSync.IsTablet(said) == null ? "-" : ModeSync.IsTablet(said).ToString()) + (ModeSync.IdentityOf(said) == null ? "!" : "");
            })));
            check("and whether it understands player numbers, next to the rest", "False False - / False True True / True False False", string.Join(" / ", new byte[] { 0x00, 0x11, 0x22 }.Select(kind =>
            {
                var said = (byte[])who.Clone();
                said[12] = kind;
                return ModeSync.HearsFeedback(said) + " " + ModeSync.WantsBack(said) + " " + (ModeSync.IsTablet(said) == null ? "-" : ModeSync.IsTablet(said).ToString());
            })));
            who[5] ^= 1;
            check("also with the times for the latency test, in its first and last byte", "0a1b2c3d4e5f6072", ModeSync.IdentityOf(Hex.Parse("0134800a1b2c3d4e5f6072590012")));
            check("not if that got damaged", true, ModeSync.IdentityOf(who) == null);
            check("and input isn't that", true, ModeSync.IdentityOf(Hex.Parse("0107f80a1b2c3d4e5f6072590000")) == null);
            check("nor from an older app", true, ModeSync.IdentityOf(new byte[14]) == null);
            check("which phones can say it", "True False", ModeSync.KnowsItself(Hex.Parse("0107f808" + new string('0', 20))) + " " + ModeSync.KnowsItself(Hex.Parse("01077808" + new string('0', 20))));
            check("over Bluetooth in one byte", (byte)0x12, sync.BluetoothMessage);
            check("hears the phone", true, sync.Hear(new byte[] { 4, 1, 0 }));
            check("and takes it over", wifi, sync.Mode);
            check("ignores a mode it doesn't know", false, sync.Hear(new byte[] { 7, 1, 0 }));
            check("and a message of another size", false, sync.Hear(new byte[] { 1, 1 }));

            check("a plain controller is left alone", false, new ModeSync(ConnectionMode.Plain, false, delegate { }).MayUseBluetooth);
            check("tethering that's missing", true, ModeSync.Waiting(ConnectionMode.Tethering, true).StartsWith("Waiting for USB Tethering"));
            check("automatic doesn't ask for it", false, ModeSync.Waiting(ConnectionMode.Automatic, true).Contains("Tethering"));
            check("which doesn't matter on Wi-Fi", true, ModeSync.Waiting(wifi, true).StartsWith("Waiting for Wi-Fi"));
        }
    }
}
