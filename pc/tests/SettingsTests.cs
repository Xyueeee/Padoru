using System;
using System.IO;

namespace Padoru
{
    static class SettingsTests
    {
        public static void Run(Action<string, object, object> check)
        {
            Pages(check);
            string path = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid() + ".dat");
            try
            {
                check("settings at first", "System False", Text(new Settings(path)));
                new Settings(path) { Look = Look.Light, ShowsLog = true }.Save();
                check("settings last", "Light True", Text(new Settings(path)));
                File.WriteAllLines(path, new[] { "look 7", "log", "", "newer thing" });
                check("damaged settings count as not chosen", "System False", Text(new Settings(path)));
            }
            finally
            {
                File.Delete(path);
            }
            const ConnectionMode auto = ConnectionMode.Automatic;
            check("a phone with only the cable has to be opened by it", true, CableUse.MayOpen(false, auto, false, false, false));
            check("so has one that may only use it", true, CableUse.MayOpen(false, ConnectionMode.WinUsb, true, false, false));
            check("one that's paired is left alone", false, CableUse.MayOpen(false, auto, true, false, false));
            check("until the user opened Padoru there", true, CableUse.MayOpen(false, auto, true, true, false));
            check("or it only lost its cable for a moment", true, CableUse.MayOpen(false, auto, true, false, true));
            check("or the user wants it", true, CableUse.MayOpen(true, auto, true, false, false));
            long now = 0;
            var use = new CableUse(() => now);
            check("a phone that never played over the cable", false, use.WasThere("A"));
            use.Reached("A");
            use.Present(new string[0]);
            now = CableUse.LostMs - 1;
            check("its cable is loose", true, use.WasThere("A"));
            now++;
            check("it was unplugged", false, use.WasThere("A"));
            use.Reached("A");
            use.Rest("A");
            check("its app was closed", false, use.WasThere("A"));
        }

        static string Text(Settings s) { return s.Look + " " + s.ShowsLog; }

        static void Pages(Action<string, object, object> check)
        {
            Func<string, bool> all = delegate { return true; };
            var pages = new History<string>((a, b) => a == b);
            check("nothing to go back to", null, pages.Move(-1, all));
            foreach (string page in new[] { "devices", "devices", "phone", "guide" }) pages.Visit(page);
            check("nothing ahead", null, pages.Move(1, all));
            check("back", "phone", pages.Move(-1, all));
            check("and back again", "devices", pages.Move(-1, all));
            check("that was the first", null, pages.Move(-1, all));
            check("forward", "phone", pages.Move(1, all));
            check("a page that's gone is skipped", null, pages.Move(1, p => p != "guide"));
            pages.Visit("log");
            check("another way ends what was ahead", null, pages.Move(1, all));
            check("but not what was before", "phone", pages.Move(-1, all));
            pages.Visit("devices");
            check("the same page twice in a row isn't a step", "devices", pages.Move(-1, p => p != "phone") ?? "devices");
        }
    }
}
