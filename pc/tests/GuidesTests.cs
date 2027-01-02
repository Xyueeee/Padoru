using System;
using System.Linq;

namespace Padoru
{
    static class GuidesTests
    {
        public static void Run(Action<string, object, object> check)
        {
            const string wifi = "0123456789abcdef", other = "fedcba9876543210";
            string usb = Wired.UsbPrefix + "1", midi = Wired.MidiPrefix + "1", tether = Wired.TetherPrefix + wifi, bluetooth = Wired.BluetoothPrefix + "1";
            check("the mode that keeps a phone where it is now", "WinUsb Midi Tethering WiFi Bluetooth",
                string.Join(" ", new[] { usb, midi, tether, wifi, bluetooth }.Select(ModeSync.Of)));

            Guide[] all = Guides.All("GAMING-PC");
            check("a guide for every way to connect", "WiFi Bluetooth WinUsb Midi Tethering", string.Join(" ", all.Select(g => g.Mode)));
            check("each step has something to read and to look at", true, all.SelectMany(g => g.Steps).All(s => s.Title.Length > 5 && s.Text.Length > 10 && s.Picture != null));
            check("short enough to follow", true, all.All(g => g.Steps.Length >= 2 && g.Steps.Length <= 4));
            check("says which PC to pick", true, all[0].Steps.Any(s => s.Text.Contains("GAMING-PC")));
            check("in words that fit phones with v1.3 too, which show text there instead of icons", false, all.SelectMany(g => g.Steps).Any(s => s.Text.Contains("icons")));
            check("where it matters", "WiFi Bluetooth Tethering", string.Join(" ", all.Where(g => g.Steps.Any(s => s.Text.Contains("the top of the screen"))).Select(g => g.Mode)));
            check("the phone's settings can't be opened from here, but Windows' can", "Bluetooth WinUsb",
                string.Join(" ", all.Where(g => g.Steps.Any(s => s.Action != GuideAction.None)).Select(g => g.Mode)));

            Guide byWifi = all[0], byUsb = all[2];
            check("nobody came yet", null, byWifi.Arrived(new[] { wifi }, new[] { wifi }));
            check("a new phone came", other, byWifi.Arrived(new[] { wifi }, new[] { wifi, other }));
            check("but not the way that this is about", null, byWifi.Arrived(new[] { wifi }, new[] { wifi, usb }));
            check("a phone that's here already can get another way", usb, byUsb.Arrived(new[] { wifi }, new[] { usb }));

            long time = 0;
            string owner = usb; // Until the phone says who it is, a connection only stands for itself.
            Func<string, string> deviceOf = c => c == wifi ? wifi : c == other ? other : owner;
            var arrival = new Arrival(byUsb, new[] { other }, deviceOf, () => time);
            check("while adding, nobody came yet", null, arrival.Look(new[] { other }));
            check("until a phone comes in this way", usb, arrival.Look(new[] { other, usb }));
            owner = wifi;
            check("it can say who it is after that", usb, arrival.Look(new[] { other, usb }));
            check("it can change to another way while the first one settles", bluetooth, arrival.Look(new[] { other, bluetooth }));
            check("and back", usb, arrival.Look(new[] { other, usb }));
            time += 1000;
            check("or be away for a moment", usb, arrival.Look(new[] { other }));
            time += Arrival.GoneMs - 1001;
            check("which can take a while", usb, arrival.Look(new[] { other }));
            check("then it's back", usb, arrival.Look(new[] { other, usb }));
            time += Arrival.GoneMs;
            check("one that's gone for longer left", null, arrival.Look(new[] { other }));
            check("and can come again", usb, arrival.Look(new[] { other, usb }));

            check("what's set up for a phone", "WiFi: Ready|Bluetooth: Ready|WinUsb: Ready|Midi: Choose it on the phone|Tethering: Turn it on on the phone", Text(Ways.Of(true, true, true, null)));
            check("and what isn't", "WiFi: Needs pairing|Bluetooth: Needs pairing|WinUsb: Needs setup|Midi: Choose it on the phone|Tethering: Needs pairing",
                Text(Ways.Of(false, false, false, null)));
            check("its cable was never seen", true, Text(Ways.Of(true, false, null, null)).Contains("WinUsb: Needs setup"));
            check("what it uses now is said instead", "Midi", string.Join(" ", Ways.Of(true, false, null, midi).Where(w => w.IsUsed).Select(w => w.Mode)));
            const string file = "About this file.\n\n= Cable\n\n? One?\nFirst line.\nSecond line.\n@phone HELP_WINUSB\n@pc WinUsb 1\n@words usb wire\n\n? Two?\nAnswer.\n\n= Playing\n\n? Three?\nYes.\n";
            Func<string, string> read = text => string.Join("; ", Help.Read(text).Select(t => t.Group + "|" + t.Question + "|" + t.Answer.Replace("\n", "/") + "|" + t.Mode + "|" + t.Step + "|" + t.Words));
            check("reads the help", "Cable|One?|First line./Second line.|WinUsb|1|usb wire; Cable|Two?|Answer.||0|; Playing|Three?|Yes.||0|", read(file));
            check("also with the line ends of Windows", read(file), read(file.Replace("\n", "\r\n")));
            foreach (Topic topic in Help.All)
            {
                check("help says something: " + topic.Question, true, topic.Question.Length > 5 && topic.Answer.Length > 20 && !topic.Answer.Contains("  "));
                check("and leads to a step that exists: " + topic.Question, true, topic.Mode == null || topic.Step < all.First(g => g.Mode == topic.Mode).Steps.Length);
            }
            check("help for the same thing is together", Help.All.Select(t => t.Group).Distinct().Count(), 1 + Help.All.Zip(Help.All.Skip(1), (a, b) => a.Group != b.Group).Count(d => d));
            Func<string, string> found = text => Help.All.Count(t => Help.Finds(t, text)) + " " + Help.All.Count(t => Help.IsInAnswer(t, text));
            check("an empty search finds everything and opens nothing", Help.All.Length + " 0", found(" "));
            check("one letter opens nothing", "0", found("e").Split(' ')[1]);
            check("found in an answer, which opens it", "1 1", found("5 GHZ"));
            check("found in a question, which is seen already", "1 0", found("friends play"));
            check("nothing found", "0 0", found("zebra"));
            check("not the middle of a word, as most answers have a 'with'", false, Help.All.Any(t => Help.Finds(t, "ith")));
            check("Wi-Fi with and without the hyphen", found("wi-fi").Split(' ')[0], found("wifi").Split(' ')[0]);
            check("also typed as two words", true, Help.Finds(Help.All.First(t => Help.Finds(t, "wifi")), "wi fi"));
            check("two letters already leave out most of them", true, Help.All.Count(t => Help.Finds(t, "wi")) < Help.All.Length / 2);
            check("USB also finds WinUSB", true, Help.Finds(Help.All.First(t => t.Question == "How do I set up WinUSB?"), "usb"));
            check("punctuation doesn't matter", found("macro"), found("macro?"));
            foreach (string asked in new[] { "game wont detect", "game won't detect", "doesn\u2019t detect", "ghost controller", "uninstall", "virus", "ps5" })
                check("finds what people ask: " + asked, true, Help.All.Any(t => Help.Finds(t, asked)));
            check("words that can't be seen open nothing", "1 0", found("smartscreen"));
            foreach (ConnectionMode mode in Enum.GetValues(typeof(ConnectionMode)))
                foreach (string now in new[] { usb, midi, tether, wifi, bluetooth, null })
                {
                    Topic what = Help.Switching(mode, now, true, true);
                    bool isThere = mode == ConnectionMode.Automatic || now != null && ModeSync.Of(now) == mode;
                    check("says what to do until " + mode + " works, on " + now, isThere, what == null);
                    if (what == null) continue;
                    check("with a guide", true, what.Mode != null && what.Step < all.First(g => g.Mode == what.Mode).Steps.Length);
                    check("and that nothing is lost meanwhile", now != null, what.Answer.StartsWith("Still on "));
                }
            check("USB Tethering has to go off before WinUSB, which only the phone can do", "True False False", string.Join(" ", new[] { tether, midi, null }
                .Select(now => Help.Switching(ConnectionMode.WinUsb, now, true, true).Answer.Contains("Turn off USB Tethering"))));
            check("nor before Wi-Fi, as Windows can leave that", "True False", string.Join(" ", new[] { tether, midi }.Select(now => Help.Switching(ConnectionMode.WiFi, now, true, true).Answer.Contains("Turn off USB Tethering"))));
            check("but a phone that isn't set up needs that first", true, Help.Switching(ConnectionMode.WinUsb, tether, true, false).Answer.Contains("set up for WinUSB first"));
            check("a phone that isn't paired has more to do", false, Help.Switching(ConnectionMode.WiFi, midi, true, true).Answer == Help.Switching(ConnectionMode.WiFi, midi, false, true).Answer);
            var book = new DeviceBook();
            book.Identify(bluetooth, wifi, "Phone");
            check("a phone that used Bluetooth", "True False", book.WasOn(wifi, Wired.BluetoothPrefix) + " " + book.WasOn(other, Wired.BluetoothPrefix));
            check("one from before v1.3, which only has a stand-in", true, book.WasOn(bluetooth, Wired.BluetoothPrefix));
            check("in words", true, Text(Ways.Of(true, false, null, midi)).Contains("Midi: Connected"));
        }

        static string Text(Way[] ways) { return string.Join("|", ways.Select(w => w.Mode + ": " + w.State)); }
    }
}
