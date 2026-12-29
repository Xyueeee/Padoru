using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace Padoru
{
    static class SharedPadTests
    {
        public static void Run(Action<string, object, object> check)
        {
            var sent = new List<byte[]>();
            var owners = new List<string>();
            bool accepts = true;
            long now = 0;
            Func<byte[], bool> send = report =>
            {
                if (accepts) sent.Add(report);
                return accepts;
            };
            var pad = new SharedPad(send, owners.Add, () => now);
            byte[] a = Pressed(1), b = Pressed(2);

            Func<string, string> deviceOf = phone => phone.Split(':').Last(); // "usb:one" is the same phone as "one".
            pad.Report("one", a);
            pad.Report("two", b);
            check("the phone that started last has the pad", "one,two", string.Join(",", owners));
            check("and the other one is told", true, pad.IsReplaced("one", deviceOf) && !pad.IsReplaced("two", deviceOf));
            for (int i = 0; i < 50; i++)
            {
                pad.Report("one", a);
                pad.Report("two", b);
            }
            check("it can't take it back by carrying on", "one,two", string.Join(",", owners));
            check("nor press anything", 52, sent.Count);
            pad.Report("one", null);
            check("going quiet then changes nothing", 52, sent.Count);
            check("and it's not told any more", false, pad.IsReplaced("one", deviceOf));
            pad.Report("one", a);
            check("starting again takes it back", "one", owners.Last());
            pad.Report("two", null);
            pad.Report("one", null);
            check("going quiet lets go of everything", true, sent.Last().SequenceEqual(XboxReport.Neutral));

            pad.Report("one", a);
            pad.Report("usb:one", b);
            check("a phone that moves to the cable goes on there", true, owners.Last() == "usb:one" && sent.Last().SequenceEqual(XboxReport.FromPhone(b)));
            check("without being replaced by itself", false, pad.IsReplaced("one", deviceOf));
            pad.Report("two", b, false);
            check("one that isn't allowed yet doesn't take over", "usb:one", owners.Last());
            pad.Report("two", b);
            check("but does once it is", "two", owners.Last());
            pad.Report("two", b, false);
            check("and lets go once it isn't", true, owners.Last() == null && sent.Last().SequenceEqual(XboxReport.Neutral));
            pad.Report("one", null);
            pad.Report("usb:one", null);
            pad.Report("two", null);
            pad.Report("two", b);

            accepts = false;
            pad.Report("two", null);
            pad.Retry();
            check("a refused report isn't delivered", false, sent.Last().SequenceEqual(XboxReport.Neutral));
            accepts = true;
            pad.Retry();
            check("but it is once possible, so nothing stays pressed", true, sent.Last().SequenceEqual(XboxReport.Neutral));
            int count = sent.Count;
            pad.Retry();
            check("and only once", count, sent.Count);
            accepts = false;
            now = 10000;
            pad.Report("two", b);
            now += SharedPad.DeadMs - 1;
            pad.Report("two", null);
            check("a short hiccup is fine", false, Throws(pad.Retry));
            now += 1;
            check("a controller that stays dead gets replaced", true, Throws(pad.Retry));

            string path = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid(), "phones.txt");
            try
            {
                var saved = new Pairings(path);
                saved.Keys["0102030405060708"] = WifiHost.Random(32);
                saved.Names["0102030405060708"] = "My phone";
                saved.Save();
                var loaded = new Pairings(path);
                check("this PC keeps its id", saved.PcId, loaded.PcId);
                check("allowed phones are remembered", Hex.Text(saved.Keys["0102030405060708"]), Hex.Text(loaded.Keys["0102030405060708"]));
                check("so are their names", "My phone", loaded.Names["0102030405060708"]);
                loaded.Keys.Clear();
                loaded.Save();
                check("saving again replaces the file", 0, new Pairings(path).Keys.Count);
                check("and leaves nothing behind", 1, Directory.GetFiles(Path.GetDirectoryName(path)).Length);
                File.WriteAllLines(path, new[] { "junk", "more junk", "zz 11" });
                check("a damaged file is ignored", 0, new Pairings(path).Keys.Count);
                check("and gets one lasting id", new Pairings(path).PcId, new Pairings(path).PcId);
            }
            finally
            {
                Directory.Delete(Path.GetDirectoryName(path), true);
            }
        }

        static bool Throws(Action action)
        {
            try
            {
                action();
                return false;
            }
            catch (IOException)
            {
                return true;
            }
        }

        static byte[] Pressed(byte buttons)
        {
            var report = new byte[14];
            report[0] = 1;
            report[1] = buttons;
            report[3] = 8;
            return report;
        }
    }
}
