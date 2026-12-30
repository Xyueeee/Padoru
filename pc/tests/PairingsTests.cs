using System;
using System.IO;

namespace Padoru
{
    static class PairingsTests
    {
        public static void Run(Action<string, object, object> check)
        {
            string path = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid(), "phones.dat");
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
                bool isSafe = true;
                try
                {
                    foreach (var name in loaded.Names) loaded.Names["1112131415161718"] = "Another phone";
                }
                catch (InvalidOperationException) { isSafe = false; }
                check("one can pair while another thread looks at the names", true, isSafe);
                loaded.Names.Remove("1112131415161718");
                loaded.Keys.Clear();
                loaded.Save();
                check("saving again replaces the file", 0, new Pairings(path).Keys.Count);
                check("and leaves nothing behind", 1, Directory.GetFiles(Path.GetDirectoryName(path)).Length);
                File.WriteAllLines(path, new[] { "junk", "more junk", "zz 11" });
                check("a damaged file is ignored", 0, new Pairings(path).Keys.Count);
                check("and gets one lasting id", new Pairings(path).PcId, new Pairings(path).PcId);
                check("a copy of it stays", true, File.Exists(path + ".damaged") && File.ReadAllText(path + ".damaged").Contains("more junk"));
                saved.Save();
                string key = Hex.Text(saved.Keys["0102030405060708"]);
                check("keys can't be read in the file", false, File.ReadAllText(path).Contains(key));
                string old = Path.ChangeExtension(path, ".txt");
                File.Delete(path);
                File.WriteAllLines(old, new[] { saved.PcId, "0102030405060708 " + key + " My phone" });
                check("a file from before v1.3 gets its new name", path, Pairings.CarryOver(path));
                check("and only that", "False True", File.Exists(old) + " " + File.Exists(path));
                check("its phones stay paired", key, Hex.Text(new Pairings(path).Keys["0102030405060708"]));
                check("and their keys are protected at once", false, File.ReadAllText(path).Contains(key));
                File.WriteAllText(old, "older");
                Pairings.CarryOver(path);
                check("a newer file is never replaced", key, Hex.Text(new Pairings(path).Keys["0102030405060708"]));
                File.Delete(old);
                File.Delete(path + ".damaged");
                string[] good = { "00112233445566aa", "0102030405060708 " + new string('a', 64) + " My phone", "11 junk" };
                File.WriteAllLines(path, good);
                check("one bad line doesn't cost the others", "00112233445566aa 1", new Pairings(path).PcId + " " + new Pairings(path).Keys.Count);
                check("and is kept in the copy", true, File.Exists(path + ".damaged") && File.ReadAllText(path + ".damaged").Contains("11 junk"));
                File.Delete(path);
                File.WriteAllText(path, "");
                File.SetAttributes(path, FileAttributes.ReadOnly);
                check("a file that can't be written still gives an id", 16, new Pairings(path).PcId.Length);
                File.SetAttributes(path, FileAttributes.Normal);
            }
            finally
            {
                Directory.Delete(Path.GetDirectoryName(path), true);
            }
        }
    }
}
