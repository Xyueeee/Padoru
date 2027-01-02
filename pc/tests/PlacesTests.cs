using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    static class PlacesTests
    {
        const string A = "aaaaaaaaaaaaaaaa", B = "bbbbbbbbbbbbbbbb";

        static string Text(IEnumerable<Place> places)
        {
            return string.Join(", ", places.Select(p => p.Number + " " + p.Kind + " " + (p.Name ?? p.Device ?? "-") + (p.CanMoveUp ? " up" : "") + (p.CanMoveDown ? " down" : "")));
        }

        static Player Used(int place, string connection) { return new Player { Place = place, Connection = connection, State = XboxReport.Neutral }; }

        public static void Run(Action<string, object, object> check)
        {
            var visits = new Visits();
            Func<string, int, Player> at = (connection, place) => new Player { Connection = connection, Place = place };
            Func<Player[], string> changes = now => string.Join("; ", visits.Changes(now, c => c.Split('/')[0], c => c.Split('/')[1]).Select(c => c.Key + ": " + c.Value));
            check("a phone that connected", "a: Connected as player 1: Wi-Fi.", changes(new[] { at("a/Wi-Fi", 1), at(null, 2) }));
            check("nothing new", "", changes(new[] { at("a/Wi-Fi", 1) }));
            check("a phone that switched, and another one", "a: Changed to Cable.; b: Connected as player 2: Wi-Fi.", changes(new[] { at("a/Cable", 1), at("b/Wi-Fi", 2) }));
            check("another place isn't another connection", "", changes(new[] { at("b/Wi-Fi", 1), at("a/Cable", 2) }));
            check("phones that left", "a: Disconnected.; b: Disconnected.", changes(new Player[0]));
            check("a phone that came back", "a: Connected as player 1: Cable.", changes(new[] { at("a/Cable", 1) }));
            visits = new Visits();
            string who = "x";
            Func<string> change = () => string.Join("; ", visits.Changes(new[] { at("c", 1) }, c => who, c => "MIDI").Select(c => c.Key + ": " + c.Value));
            check("a phone that didn't say who it is yet", "x: Connected as player 1: MIDI.", change());
            who = "a";
            check("isn't another one once it does", "", change());
            var none = new List<Controller>();
            Func<string, string> same = c => c;
            check("all 4 places are always there", "1 Free -, 2 Free -, 3 Free -, 4 Free -", Text(Places.List(new Player[0], none, same)));
            check("a controller that's ready for a phone", "1 Ready -, 2 Free -, 3 Free -, 4 Free -", Text(Places.List(new[] { Used(1, null) }, none, same)));
            check("phones can trade places", "1 Phone " + A + " down, 2 Phone " + B + " up down, 3 Free -, 4 Free -", Text(Places.List(new[] { Used(1, A), Used(2, B) }, none, same)));
            var real = new List<Controller> { new Controller { Place = 2, Name = "8BitDo" } };
            check("but not with a real controller", "1 Phone " + A + " down, 2 Other 8BitDo, 3 Phone " + B + " up down, 4 Free -",
                Text(Places.List(new[] { Used(1, A), Used(3, B) }, real, same)));
            check("free places can be taken", "3 Phone " + A + " up down", Text(Places.List(new[] { Used(3, A) }, none, same).Where(p => p.Kind == PlaceKind.Phone)));
            check("nowhere to go", "1 Phone " + A + ", 2 Other 8BitDo, 3 Other 8BitDo, 4 Other 8BitDo",
                Text(Places.List(new[] { Used(1, A) }, new[] { 2, 3, 4 }.Select(n => new Controller { Place = n, Name = "8BitDo" }), same)));
            real.Add(new Controller { Place = 0, Name = "New" });
            real.Add(new Controller { Place = 2, Name = "Blinks" });
            check("one that Windows didn't number yet isn't shown at a wrong place", "2 Other 8BitDo", Text(Places.List(new Player[0], real, same).Where(p => p.Kind == PlaceKind.Other)));
            check("virtual controllers without a number neither", 4, Places.List(new[] { Used(0, A) }, none, same).Count(p => p.Kind == PlaceKind.Free));

            var state = new byte[XboxReport.Size];
            state[1] = 0x10;
            state[2] = 255;
            state[3] = 51;
            BitConverter.GetBytes((short)-32767).CopyTo(state, 4);
            BitConverter.GetBytes((short)16384).CopyTo(state, 6);
            check("buttons by name", "True False", XboxReport.IsPressed(state, "A") + " " + XboxReport.IsPressed(state, "B"));
            check("triggers in percent", "100 20", XboxReport.Trigger(state, false) + " " + XboxReport.Trigger(state, true));
            check("rounded like the value from 0 to 1", 24, XboxReport.Trigger(new byte[] { 0, 0, 60, 0 }, false));
            check("sticks from -100 to 100", "-100 50 0 0", string.Join(" ", XboxReport.Stick(state, false).Concat(XboxReport.Stick(state, true))));
            check("everything from 0 to 1, or from -1 to 1", "1 0 1 0.2 -1 0.5 0", string.Join(" ",
                new[] { "A", "B", "LT", "RT", "LX", "LY", "RX" }.Select(n => XboxReport.Level(state, n).ToString("0.##", System.Globalization.CultureInfo.InvariantCulture))));
            check("every button can be shown", 15, XboxReport.Names.Distinct().Count());

            check("nothing to do while it works", null, Advice.For(ConnectionMode.Automatic, "Wi-Fi", false, false, false));
            check("the cable is suggested only to a phone that isn't on it", "True True", (Advice.For(ConnectionMode.Automatic, Wired.ConnectionOf(Wired.UsbPrefix + "1"), false, false, true) == null)
                + " " + (Advice.For(ConnectionMode.Automatic, "Wi-Fi", false, false, true) != null));
            check("a stuck cable is said also while it plays over Wi-Fi", true, Advice.For(ConnectionMode.Automatic, "Wi-Fi", true, false, false).Contains("Unplug the cable"));
            check("a new choice that it doesn't know yet", true, Advice.For(ConnectionMode.WiFi, null, false, true, false).Contains("once it connects"));
            check("what to do to connect", true, Advice.For(ConnectionMode.Midi, null, false, false, false).Contains("choose MIDI"));
            check("a cable that needs setting up", true, Advice.For(ConnectionMode.WinUsb, null, false, false, true).Contains("Set up"));
            check("the list already says who plays how", "2 phones connected.", Advice.WithoutPlayers("2 phones connected.\nP1: Wi-Fi, P2: Cable (MIDI)"));
            check("what else there is to say stays", "1 phone connected.\nRemove one.", Advice.WithoutPlayers("1 phone connected.\nP4: Wi-Fi\nRemove one."));
            check("other news stay as they are", "Couldn't install.\nPlease retry.", Advice.WithoutPlayers("Couldn't install.\nPlease retry."));
            string[] ways = { Wired.UsbPrefix, Wired.MidiPrefix, Wired.TetherPrefix, Wired.BluetoothPrefix, "0123456789abcdef", null };
            check("every connection has its own icon", 6, ways.Select(w => string.Concat(ConnectionIcon.Of(w, ConnectionMode.Automatic))).Distinct().Count());
            check("all cables have the same one, with a small one that differs", "1 3", ways.Take(3).Select(w => ConnectionIcon.Of(w, ConnectionMode.Automatic)[0]).Distinct().Count()
                + " " + ways.Take(3).Select(w => ConnectionIcon.Of(w, ConnectionMode.Automatic)[1]).Distinct().Count());
            check("a plain controller isn't shown as disconnected", ConnectionIcon.Of(Wired.BluetoothPrefix, ConnectionMode.Plain)[0], ConnectionIcon.Of(null, ConnectionMode.Plain)[0]);
            foreach (ConnectionMode mode in Enum.GetValues(typeof(ConnectionMode)))
                check("there's something to do for " + mode, true, Advice.For(mode, null, false, false, false).Length > 10);
        }
    }
}
