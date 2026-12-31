using System;
using System.IO;
using System.Linq;

namespace Padoru
{
    static class DeviceBookTests
    {
        const string A = "0102030405060708", B = "1112131415161718";
        const ConnectionMode Automatic = ConnectionMode.Automatic, WiFi = ConnectionMode.WiFi, Midi = ConnectionMode.Midi, WinUsb = ConnectionMode.WinUsb;

        /// <summary>A phone that doesn't take anything can leave a message in the cable, which is read much later.</summary>
        static void OldMessages(Action<string, object, object> check)
        {
            const string id = "0102030405060708", cable = "usb:x";
            var old = new byte[] { (byte)'P', (byte)'a', (byte)'d', 1, 9, (byte)ConnectionMode.WinUsb, 1, 0, 1, 2, 3, 4, 5, 6, 7, 8 };
            var book = new DeviceBook();
            book.Add(id, "Phone").Modes.Hear(ConnectionMode.WiFi, true);
            book.IsPlaying = phone => phone == id;
            check("an old message is still understood", true, book.HearCable(cable, old, "serial", true));
            check("but doesn't interrupt the connection in use", ConnectionMode.WiFi, book.ModeOf(id));
            check("it still says which phone is on the cable", id + " serial", book.DeviceOf(cable) + " " + book.Find(id).Serial);
            book.HearCable(cable, old, "serial");
            check("a phone is also known by its serial number, before it says anything", id + " " + id + " -",
                book.WhoIs(cable, null) + " " + book.WhoIs("usb:other", "serial") + " " + (book.WhoIs("usb:other", "") ?? "-"));
            check("one that isn't old counts", ConnectionMode.WinUsb, book.ModeOf(id));
            book.Find(id).Modes.Hear(ConnectionMode.WiFi, true);
            book.IsPlaying = delegate { return false; };
            book.HearCable(cable, old, "serial", true);
            check("without another connection, it's all there is", ConnectionMode.WinUsb, book.ModeOf(id));
        }

        /// <summary>A removed phone stays away on every connection, until the user asks for it on the phone.</summary>
        static void Removed(Action<string, object, object> check)
        {
            const string id = "0102030405060708", serial = "R5AB12CD34E", midi = "midi:x";
            Func<byte, byte[]> says = kind => new byte[] { (byte)'P', (byte)'a', (byte)'d', 1, 9, 0, 0, kind, 1, 2, 3, 4, 5, 6, 7, 8 };
            string path = Path.Combine(Path.GetTempPath(), "padoru-removed-" + Guid.NewGuid().ToString("N") + ".dat");
            try
            {
                var book = new DeviceBook(path);
                book.HearCable(midi, says(2), serial);
                book.Identify(Wired.BluetoothPrefix + "001122334455", id, "OPPO");
                book.Remove(id);
                check("a removed phone isn't listed", 0, book.Devices.Length);
                check("how it was used over Bluetooth is still known, to hide it when this app closes", ConnectionMode.Automatic, book.ModeOnBluetooth(Wired.BluetoothPrefix + "001122334455"));
                check("but not for a phone that was never here", null, book.ModeOnBluetooth(Wired.BluetoothPrefix + "554433221100"));
                check("its input doesn't count, also before it says anything new", true, book.IsRemoved(midi));
                book.HearCable(midi, says(2), serial);
                check("it doesn't come back by talking", 0, book.Devices.Length);
                check("it's told so", "0 4 3", string.Join(" ", book.StateFor(midi)));
                check("its cable isn't used", ConnectionMode.Plain, book.ModeOfSerial(serial));
                book = new DeviceBook(path);
                book.Reopened(midi);
                book.Recognise(midi, serial);
                check("also after a restart, by its serial number", "0 True", book.Devices.Length + " " + book.IsRemoved(midi));
                book.Identify(Wired.BluetoothPrefix + "001122334455", id, "OPPO");
                check("and over Bluetooth", "0 True", book.Devices.Length + " " + book.IsRemoved(Wired.BluetoothPrefix + "001122334455"));
                check("another phone is still welcome", "False", "" + book.IsRemoved("midi:y"));
                book.HearCable(midi, says(0x12), serial, true);
                check("an old request in the cable doesn't count", 0, book.Devices.Length);
                book.HearCable(midi, says(0x12), serial);
                check("it's back once the user asks on the phone", "1 False", book.Devices.Length + " " + book.IsRemoved(midi));
                check("with its name, which it can't say on the cable", "OPPO", book.Find(id).Name);
                check("and its Bluetooth address, which it can't say there either", Wired.BluetoothPrefix + "001122334455", book.Find(id).Bluetooth);
                check("also after a restart", 1, new DeviceBook(path).Devices.Length);
                book.Remove(id);
                book.MayReturn = true;
                book.HearCable(midi, says(2), serial);
                check("or while a phone is added here", 1, book.Devices.Length);
                book.MayReturn = false;
                book.Remove(id);
                book.Add(id, "OPPO");
                check("or once it's paired again", "1 False", book.Devices.Length + " " + book.IsRemoved(midi));
                book.Find(id).Serial = serial;
                book.Remove(id);
                book.Identify(Wired.BluetoothPrefix + "001122334455", id, "OPPO", null, true);
                book.Find(id).Modes.Pick(ConnectionMode.Bluetooth);
                check("back over Bluetooth, its cable is left alone", ConnectionMode.Bluetooth, book.ModeOfSerial(serial));
                check("also after a restart", ConnectionMode.Bluetooth, new DeviceBook(path).ModeOfSerial(serial));
                book.Add(id, DeviceBook.Unnamed);
                book.Identify(Wired.BluetoothPrefix + "001122334455", id, "OPPO");
                check("a real name replaces what stood in for it", "OPPO", book.Find(id).Name);
                book.Add(id, "My phone");
                book.Identify(Wired.BluetoothPrefix + "001122334455", id, "OPPO");
                check("but not another real one", "My phone", book.Find(id).Name);
                check("a tablet that asks is still one", true, ModeSync.IsTablet((byte)0x11));
            }
            finally { File.Delete(path); }
        }

        /// <summary>Unpaired on the phone, it isn't listed any more, but its cable is still its own once it's back.</summary>
        static void Forgotten(Action<string, object, object> check)
        {
            const string id = "0102030405060708", serial = "R5AB12CD34E", bluetooth = Wired.BluetoothPrefix + "001122334455";
            string path = Path.Combine(Path.GetTempPath(), "padoru-forgotten-" + Guid.NewGuid().ToString("N") + ".dat");
            try
            {
                var book = new DeviceBook(path);
                book.Identify(bluetooth, id, "Phone");
                book.Find(id).Serial = serial;
                book.Forget(id);
                check("a forgotten phone isn't listed, nor kept away", "0 False", book.Devices.Length + " " + book.IsRemoved(bluetooth));
                check("its cable is free for any use", ConnectionMode.Automatic, book.ModeOfSerial(serial));
                book.Add(id, "Phone").Modes.Pick(WiFi);
                check("paired again for Wi-Fi, its cable is left alone", WiFi, book.ModeOfSerial(serial));
                check("its Bluetooth address is known too", bluetooth, book.Find(id).Bluetooth);
                book.Forget(id);
                book = new DeviceBook(path);
                check("a restart doesn't list it", 0, book.Devices.Length);
                book.Add(id, "Phone").Modes.Pick(WiFi);
                check("and keeps its cable too", WiFi, book.ModeOfSerial(serial));
                book.Forget(id);
                book.Add("1112131415161718", "Other").Serial = serial;
                book.Add(id, "Phone");
                check("unless another entry has that cable by now", "1112131415161718", book.WhoIs("usb:x", serial));
            }
            finally { File.Delete(path); }
        }

        public static void Run(Action<string, object, object> check)
        {
            OldMessages(check);
            Removed(check);
            Forgotten(check);
            Connections(check);
            OverBluetooth(check);
            Modes(check);
            Serials(check);
            Saved(check);
            SameBluetooth(check);
            Doubles(check);
            Moves(check);
        }

        /// <summary>Nobody is asked whether two entries are one phone. A wrong guess undoes itself, and costs no pairing.</summary>
        static void Doubles(Action<string, object, object> check)
        {
            const string one = "1111111111111111", two = "2222222222222222";
            string path = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid() + ".dat"), gone = "";
            Func<DeviceBook, string> list = b => string.Join(" ", b.Devices.Select(d => d.Id[0] + ":" + d.Name));
            try
            {
                var book = new DeviceBook(path) { OnReplaced = id => gone += id };
                book.Add(one, "S24+");
                book.Add("3333333333333333", "Pixel");
                book.Add(two, "S24+");
                book.MergeDoubles();
                check("while neither plays, it's not clear which one to keep", 3, book.Devices.Length);
                book.Find(one).Modes.Pick(WiFi);
                book.IsPlaying = id => id == two;
                book.MergeDoubles();
                check("the one that plays takes over the place of its old entry", "2:S24+ 3:Pixel", list(book));
                check("which stays paired, as the name alone doesn't prove it", "", gone);
                check("and is known as merged", true, book.IsMerged(one));
                book = new DeviceBook(path);
                check("also after a restart", "True 2:S24+ 3:Pixel", book.IsMerged(one) + " " + list(book));

                book.IsPlaying = id => id == one;
                book.Hear(one, new byte[] { (byte)WiFi, 0, 0 });
                check("a merged one that connects is back with its name", "2:S24+ 3:Pixel 1:S24+", list(book));
                book.MergeDoubles();
                check("alone, it's still one entry", "1:S24+ 3:Pixel", list(book));
                book.IsPlaying = delegate { return true; };
                book.Hear(two, new byte[] { (byte)WiFi, 0, 0 });
                book.MergeDoubles();
                check("two that play at once are two phones", 3, book.Devices.Length);
                book = new DeviceBook(path) { IsPlaying = id => id == two };
                book.MergeDoubles();
                check("from then on, for good", 3, book.Devices.Length);

                book = new DeviceBook { IsPlaying = id => id == two };
                book.Add(one, "S24+").Serial = "SERIAL1";
                book.Add(two, "S24+").Serial = "SERIAL2";
                book.MergeDoubles();
                check("so are two with their own serial numbers", 2, book.Devices.Length);
                book.Find(two).Serial = null;
                book.Find(one).Bluetooth = "bluetooth:1";
                book.Find(two).Bluetooth = "bluetooth:2";
                book.MergeDoubles();
                check("or their own Bluetooth addresses", 2, book.Devices.Length);
                book.Find(two).Bluetooth = null;
                book.MergeDoubles();
                check("what belongs to the old one isn't taken, as it can be another phone", "1 -", book.Devices.Length + " " + (book.Find(two).Serial ?? "") + (book.Find(two).Bluetooth ?? "-"));
                check("what to unpair with it", one, string.Join(" ", book.Find(two).Merged));
                book.Forget(two);
                check("removed with it", false, book.IsMerged(one));

                book = new DeviceBook { IsPlaying = id => id == one };
                book.Add(one, "S24+");
                book.Add("3333333333333333", "Pixel");
                book.Add(two, "S24+");
                book.MergeDoubles();
                check("an old entry further down doesn't move the one that plays, as its player number depends on that", "1:S24+ 3:Pixel", list(book));

                book = new DeviceBook { IsPlaying = id => id == one };
                book.Add(one, "S24+");
                book.Add("3333333333333333", "Pixel");
                book.Add(two, "S24+");
                book.TakeOver(two, true); // It was just paired.
                book.MergeDoubles();
                check("one that's paired while its double plays is another phone, also before it plays", "1:S24+ 3:Pixel 2:S24+", list(book));

                book = new DeviceBook { IsPlaying = id => id == two };
                book.Add(two, "S24+");
                book.Add(one, "S24+");
                book.MergeDoubles();
                for (int i = 0; i < 2; i++)
                {
                    book.Hear(one, new byte[] { (byte)WiFi, 0, 0 });
                    book.MergeDoubles();
                    check("one that's turned away while all places are taken isn't joined again and again", 2, book.Devices.Length);
                }

                book = new DeviceBook { IsPlaying = id => id == two };
                book.Add(one, "Phone");
                book.Add(two, "Phone");
                book.MergeDoubles();
                check("that's what they're called while the name isn't known", 2, book.Devices.Length);

                book = new DeviceBook();
                book.Add(one, "S24+").Modes.Pick(WiFi);
                book.Add(two, "S24+");
                book.TakeOver(two, true);
                check("a phone that just paired keeps what was chosen before", "2 WiFi", string.Join(" ", book.Devices.Select(d => d.Id[0] + " " + d.Modes.Mode)));
            }
            finally
            {
                File.Delete(path);
            }
        }

        /// <summary>A Bluetooth address belongs to one phone, whichever app it has.</summary>
        static void SameBluetooth(Action<string, object, object> check)
        {
            const string there = "bluetooth:0a1b2c3d4e5f";
            string gone = "", path = Path.GetTempFileName();
            File.WriteAllText(path, A + " 0 - - Galaxy\n"); // As saved before this was known.
            var book = new DeviceBook(path);
            book.Identify(there, A, "Galaxy");
            book.Find(A).Modes.Pick(WiFi);
            book.Find(A).Modes.Let(false, true);
            book = new DeviceBook(path, Usual(Automatic)) { OnReplaced = id => gone += id };
            check("everything is still there after a restart", A + " WiFi True False True Galaxy",
                string.Join(" ", book.Devices.Select(d => string.Join(" ", d.Id, d.Modes.Mode, d.Modes.IsNew, d.Modes.MayMoveUp, d.Modes.MayMoveDown, d.Name))));
            book.IsPlaying = id => id == A;
            book.Identify(there, B, "Galaxy");
            check("while the old one plays, nothing is taken from it", 2, book.Devices.Length);
            book.IsPlaying = delegate { return false; };
            book.Forget(B);
            book.Identify(there, B, "Galaxy");
            check("the same phone with its app installed again takes over its entry", B + " WiFi True False True Galaxy " + A,
                string.Join(" ", book.Devices.Select(d => string.Join(" ", d.Id, d.Modes.Mode, d.Modes.IsNew, d.Modes.MayMoveUp, d.Modes.MayMoveDown, d.Name))) + " " + gone);
            book.Identify("bluetooth:000000000009", "0000000000000009", "Galaxy");
            check("another phone of the same model stays another", 2, book.Devices.Length);
            book.Hear(B, new byte[] { (byte)WiFi, 0, 1 });
            check("one says that it's a tablet", "True False", string.Join(" ", new DeviceBook(path).Devices.Select(d => d.IsTablet)));
            book.Hear(B, new byte[] { (byte)WiFi, 0, 0 });
            check("an older app doesn't say", true, book.Find(B).IsTablet);
            book.Identify(there, B, "Galaxy", ModeSync.IsTablet(Hex.Parse("0100800a1b2c3d4e5f6072590200")));
            book.LetOpen(book.Find(B), true);
            check("only the phone that the user chose opens by itself", "False True", string.Join(" ", new DeviceBook(path).Devices.OrderBy(d => d.Id == B).Select(d => d.OpensApp)));
            check("nor is it one for good, as some fold", false, book.Find(B).IsTablet);
            File.Delete(path);
        }

        static void Moves(Action<string, object, object> check)
        {
            var book = new DeviceBook();
            ModeSync modes = book.Add(A, "Phone").Modes;
            check("may switch both ways at first", "0 0 2", string.Join(" ", book.StateFor(A)));
            modes.Let(false, true);
            check("not up", "0 16 2", string.Join(" ", book.StateFor(A)));
            modes.Let(true, false);
            check("not down", "0 32 2", string.Join(" ", book.StateFor(A)));
            modes.Let(false, false);
            check("neither, also over Bluetooth", "0 48 2 67", string.Join(" ", book.StateFor(A)) + " " + modes.BluetoothClaim);
            modes.Pick(WiFi);
            check("a new mode goes first, as older versions look for exactly that", (byte)1, book.StateFor(A)[1]);
            modes.Hear(WiFi, false);
            check("and then this again", (byte)48, book.StateFor(A)[1]);
            book.IsReplaced = delegate { return true; };
            check("a phone without a place is only told that", "4 2 3", string.Join(" ", book.StateFor(A)));
        }

        static ModeSync Usual(ConnectionMode mode, bool isNew = false) { return new ModeSync(mode, isNew, delegate { }); }

        /// <summary>What a phone says over the cable.</summary>
        static byte[] Says(string id, ConnectionMode mode, bool isNew)
        {
            return Hex.Parse("5061640109" + ((int)mode).ToString("x2") + (isNew ? "01" : "00") + "00" + id);
        }

        static void OverBluetooth(Action<string, object, object> check)
        {
            const string id = "0a1b2c3d4e5f6071", there = "bluetooth:0a1b2c3d4e5f";
            var book = new DeviceBook();
            book.Add(there, "OPPO A96 (Bluetooth)");
            book.Identify(there, id, "OPPO A96");
            check("one phone is one entry", id + " OPPO A96", string.Join(",", book.Devices.Select(d => d.Id + " " + d.Name)));
            check("on Bluetooth too", id, book.DeviceOf(there));
            book.Add(id, "My phone");
            book.Identify(there, id, "OPPO A96");
            check("Windows' name doesn't replace a better one", "My phone", book.Find(there).Name);
            book.Identify("bluetooth:000000000009", "0000000000000009", "OPPO A96");
            check("two phones with the same name stay two", 2, book.Devices.Length);
        }

        static void Connections(Action<string, object, object> check)
        {
            var book = new DeviceBook();
            check("Wi-Fi uses the phone's own id", A, book.DeviceOf(A));
            check("so does tethering", A, book.DeviceOf(Wired.TetherPrefix + A));
            check("a cable is a phone of its own at first", "usb:1", book.DeviceOf("usb:1"));
            check("which is asked who it is, as it may not say that again by itself", "5061640109060000", Hex.Text(book.CableMessage("usb:1")));
            foreach (ConnectionMode theirs in Enum.GetValues(typeof(ConnectionMode)))
            {
                var phone = new ModeSyncTests.Phone { Mode = theirs, IsNew = theirs != ConnectionMode.Plain };
                phone.Hear((ConnectionMode)book.CableMessage("usb:1")[5], book.CableMessage("usb:1")[6] == 1);
                check("which changes nothing on a phone in " + theirs, theirs + " " + (theirs != ConnectionMode.Plain), phone.Mode + " " + phone.IsNew);
            }
            check("until the phone says who it is", true, book.HearCable("usb:1", Says(A, Automatic, false)));
            check("it's that one from then on", A, book.DeviceOf("usb:1"));
            check("and is told the mode", "5061640109000002", Hex.Text(book.CableMessage("usb:1")));
            book.HearCable("usb:1", Says(B, Automatic, false));
            check("another phone can be on it later", B, book.DeviceOf("usb:1"));
            book.Reopened("usb:1");
            check("a port that opens again can have any phone on it", "usb:1", book.DeviceOf("usb:1"));
            check("input isn't a mode", false, book.HearCable("usb:1", Hex.Parse("01010008ff7f00000000000000ff")));
            check("nor is one that doesn't exist", false, book.HearCable("usb:1", Hex.Parse("50616401090701000102030405060708")));
            check("ids", "True False False False", string.Join(" ", new[] { A, "usb:1", "bluetooth:1", A + "00" }.Select(DeviceBook.IsId)));
            book.IsReplaced = c => c == Wired.TetherPrefix + A;
            check("tells only the phone that was refused", "3 2", book.StateFor(Wired.TetherPrefix + A)[2] + " " + book.StateFor(B)[2]);
        }

        static void Modes(Action<string, object, object> check)
        {
            string adopted = "";
            var book = new DeviceBook(null, Usual(Automatic)) { OnAdopted = (d, before) => adopted += d.Id[0] + ":" + before + ">" + d.Modes.Mode + " " };
            for (int i = 0; i < 100; i++)
            {
                book.Hear(A, new byte[] { (byte)WiFi, 0, 0 });
                book.HearCable("midi:1", Says(B, Midi, false));
            }
            check("each phone has a mode of its own", "WiFi Midi", book.ModeOf(A) + " " + book.ModeOf("midi:1"));
            check("which they never change back and forth", "0:Automatic>WiFi 1:Automatic>Midi ", adopted);
            book.Find(A).Modes.Pick(ConnectionMode.Tethering);
            check("a choice for one doesn't touch the other", "True False Midi", book.Find(A).Modes.IsNew + " " + book.Find(B).Modes.IsNew + " " + book.ModeOf(B));
            check("and only that one is told", "3 1, 2 0", string.Join(", ", new[] { A, B }.Select(p => book.StateFor(p)[0] + " " + book.StateFor(p)[1])));
            check("whichever connection it's on", ConnectionMode.Tethering, book.ModeOf(Wired.TetherPrefix + A));
            check("an unknown one gets the usual mode", Automatic, book.ModeOf("usb:9"));
            check("a phone remembers how it used the cable", "Tethering Midi", book.Find(A).Cable + " " + book.Find(B).Cable);
            book.Find(B).Modes.Pick(WiFi);
            check("also once it's wireless", WiredType.Midi, book.Find(B).Cable);

            ModeSync usual = Usual(WiFi, true);
            book = new DeviceBook(null, usual);
            book.Hear(A, new byte[] { 0, 0, 0 });
            check("what was chosen before any phone was there goes to the first one", "WiFi True", book.ModeOf(A) + " " + book.Find(A).Modes.IsNew);
            book.Hear(B, new byte[] { 0, 0, 0 });
            check("but only to that one", "Automatic False", book.ModeOf(B) + " " + usual.IsNew);
            check("a mode from the network that doesn't exist changes nothing", WiFi, Broken(book));
        }

        static ConnectionMode Broken(DeviceBook book)
        {
            book.Hear(A, new byte[] { 99, 1, 0 });
            book.Hear(A, new byte[0]);
            return book.ModeOf(A);
        }

        /// <summary>Phones don't have to have a serial number, or one of their own.</summary>
        static void Serials(Action<string, object, object> check)
        {
            var book = new DeviceBook(null, Usual(Automatic));
            book.HearCable("usb:1", Says(A, WinUsb, false), "S1");
            check("the cable tells which serial number a phone has", WinUsb, book.ModeOfSerial("S1"));
            check("another one has the usual mode", Automatic, book.ModeOfSerial("S2"));
            book.HearCable("usb:2", Says(B, Midi, false), null);
            check("so has a phone without one", Automatic + " " + Automatic, book.ModeOfSerial(null) + " " + book.ModeOfSerial(""));
            book.HearCable("usb:2", Says(B, Midi, false), "S1");
            check("if two say the same, the last one counts", Midi, book.ModeOfSerial("S1"));
            check("the old one lost it, as such a short one doesn't say that it's the same phone", true, book.Find(A).Serial == null);
            book.HearCable("midi:1", Says(B, Midi, false), null);
            check("a connection that doesn't know it changes nothing", "S1", book.Find(B).Serial);

            Reinstalled(check);

            string[] all = { "S1", "S2", "S3", "" };
            book = new DeviceBook(null, Usual(Automatic));
            book.HearCable("usb:1", Says(A, WinUsb, false), "S1");
            check("changing a phone's use of the cable leaves the others alone", "S1", string.Join(",", book.SerialsFor(book.Find(A), all)));
            book.Hear(B, new byte[] { 0, 0, 0 });
            check("one that was never on it could be any that isn't known", "S2,S3,", string.Join(",", book.SerialsFor(book.Find(B), all)));
            check("so can the first one ever", 4, new DeviceBook().SerialsFor(null, all).Count);
        }

        /// <summary>Reinstalling the app can give a phone another id. It should stay the same entry, with all that was chosen for it.</summary>
        static void Reinstalled(Action<string, object, object> check)
        {
            Func<DeviceBook> known = () =>
            {
                var made = new DeviceBook(null, Usual(Automatic));
                made.HearCable("usb:1", Says(A, WinUsb, false), "XK20AB71CD");
                made.Add(A, "Pixel");
                made.Add("2122232425262728", "Other");
                return made;
            };
            string gone = "";
            DeviceBook book = known();
            book.OnReplaced = id => gone += id;
            book.HearCable("usb:2", Says(B, Automatic, false), "XK20AB71CD");
            check("it takes the old one's place, name and mode", "11 Pixel WinUsb True,21 Other Automatic False",
                string.Join(",", book.Devices.Select(d => d.Id.Substring(0, 2) + " " + d.Name + " " + d.Modes.Mode + " " + d.Modes.IsNew)));
            check("and the old one's pairing can go", A, gone);
            book = known();
            book.HearCable("usb:2", Says(B, Midi, true), "XK20AB71CD");
            check("but what was just chosen on the phone wins", Midi, book.ModeOf(B));

            book = known();
            book.IsPlaying = id => id == A;
            book.HearCable("usb:2", Says(B, Automatic, false), "XK20AB71CD");
            check("a phone that's playing is another one", "3 True", book.Devices.Length + " " + (book.Find(A).Serial == null));
            book = known();
            book.Add(B, "Galaxy");
            book.HearCable("usb:2", Says(B, Automatic, false), "XK20AB71CD");
            check("so is one with another name", 3, book.Devices.Length);
            foreach (string common in new[] { "0123456789ABCDEF", "0000000000", "unknown" })
            {
                book = new DeviceBook(null, Usual(Automatic));
                book.HearCable("usb:1", Says(A, WinUsb, false), common);
                book.HearCable("usb:2", Says(B, WinUsb, false), common);
                check("some makers give all phones the same serial number, " + common, 2, book.Devices.Length);
            }

            book = known();
            book.Add(B, "Pixel");
            book.Replace("nobody", B);
            book.Replace(A, A);
            check("replacing nothing changes nothing", 3, book.Devices.Length);
        }

        static void Saved(Action<string, object, object> check)
        {
            string folder = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid()), path = Path.Combine(folder, "devices.txt");
            try
            {
                var book = new DeviceBook(path, Usual(WiFi));
                check("nobody is known at first", 0, book.Devices.Length);
                check("just looking writes nothing", false, File.Exists(path));
                check("a new phone starts with the mode that was used so far", WiFi, book.Add(A, "My phone").Modes.Mode);
                book.Add(B, "Two\nlines").Modes.Pick(Midi);
                check("a phone is only added once", true, book.Add(A, "Renamed") == book.Devices[0]);
                book.Add(A, null);
                book.HearCable("usb:1", Says(A, WiFi, false), "S 1");
                book.HearCable("usb:2", Says(B, WiFi, false), "S2");
                book.Add("bluetooth:0a1b2c3d4e5f", "Other");
                book = new DeviceBook(path, Usual(Automatic));
                check("all of it is remembered, in order, without being asked to",
                    A + " WiFi False  Renamed, " + B + " Midi True S2 Two lines, bluetooth:0a1b2c3d4e5f WiFi False  Other", Text(book));
                check("saving leaves nothing else behind", 1, Directory.GetFiles(folder).Length);
                DateTime saved = File.GetLastWriteTimeUtc(path);
                book.HearCable("usb:2", Says(B, WiFi, false), "S2");
                book.Hear(A, new byte[] { (byte)WiFi, 0, 0 });
                check("phones repeat themselves, but it's only written when something changed", saved, File.GetLastWriteTimeUtc(path));

                book.Arrange(new[] { "bluetooth:0a1b2c3d4e5f", A });
                check("the order can be changed, and others stay where they are", "bl,11,01", string.Join(",", new DeviceBook(path, Usual(Automatic)).Devices.Select(d => d.Id.Substring(0, 2))));
                check("what's first counts as first", "0 2 -1", book.RankOf("bluetooth:0a1b2c3d4e5f") + " " + book.RankOf(A) + " " + book.RankOf("nobody"));
                saved = File.GetLastWriteTimeUtc(path);
                book.Arrange(new[] { "bluetooth:0a1b2c3d4e5f", "nobody", A });
                check("the same order isn't saved again", saved, File.GetLastWriteTimeUtc(path));
                book.Arrange(new[] { A, "bluetooth:0a1b2c3d4e5f" });

                book.Forget(A);
                book.Forget("nobody");
                check("a phone can be forgotten", "11 bl", string.Join(" ", new DeviceBook(path, Usual(Automatic)).Devices.Select(d => d.Id.Substring(0, 2))));
                book.HearCable("usb:1", Says(A, Midi, false), "S1");
                check("and comes back with its own mode if it's still there", Midi, book.ModeOfSerial("S1"));

                File.WriteAllLines(path, new[] { A + " 4 - - Good", "junk", B + " 99 - - No such mode", A + " 5 - - Twice", " 4 - - Nobody" });
                book = new DeviceBook(path, Usual(Automatic));
                check("a damaged file keeps what's readable", A + " WiFi False  Good", Text(book));
                check("and is set aside", 5, File.ReadAllLines(path + ".damaged").Length);
                File.WriteAllBytes(path, new byte[] { 0, 255, 254, 13, 10, 0 });
                check("complete junk is no problem either", 0, new DeviceBook(path, Usual(Automatic)).Devices.Length);

                File.WriteAllText(path, A + " 4 - - Good");
                using (File.Open(path, FileMode.Open, FileAccess.Read, FileShare.None))
                    book = new DeviceBook(path, Usual(Automatic));
                check("a file that can't be read right now stops nothing", 0, book.Devices.Length);
                book.Add(B, "New");
                check("nor is it overwritten", A + " 4 - - Good", File.ReadAllText(path));
                new DeviceBook(Path.Combine(path, "impossible"), Usual(Automatic)).Add(A, "Can't be saved");
            }
            finally
            {
                Directory.Delete(folder, true);
            }
        }

        static string Text(DeviceBook book)
        {
            return string.Join(", ", book.Devices.Select(d => d.Id + " " + d.Modes.Mode + " " + d.Modes.IsNew + " " + d.Serial + " " + d.Name));
        }
    }
}
