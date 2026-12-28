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

            pad.Report("one", a);
            pad.Report("two", b);
            check("the first phone keeps the pad", 1, sent.Count);
            pad.Report("two", null);
            check("another phone going quiet changes nothing", 1, sent.Count);
            pad.Report("one", null);
            check("going quiet lets go of everything", true, sent.Last().SequenceEqual(XboxReport.Neutral));
            pad.Report("two", b);
            check("then another phone can take over", "one,none,two", string.Join(",", owners.Select(o => o ?? "none")));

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
