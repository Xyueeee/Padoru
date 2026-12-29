using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace Padoru
{
    /// <summary>
    /// This PC's id and the phones it allows, kept in the user's own AppData folder. Starts with the PC's id,
    /// then has a line with each phone's id, key and name.
    /// </summary>
    sealed class Pairings
    {
        readonly string path;

        public string PcId { get; private set; }
        public Dictionary<string, byte[]> Keys { get; private set; }
        public Dictionary<string, string> Names { get; private set; }

        public Pairings(string path)
        {
            this.path = path;
            Keys = new Dictionary<string, byte[]>();
            Names = new Dictionary<string, string>();
            string[] lines = File.Exists(path) ? File.ReadAllLines(path) : new string[0];
            PcId = lines.Length > 0 && IsHex(lines[0], 8) ? lines[0] : Hex.Text(WifiHost.Random(8));
            foreach (string[] phone in lines.Skip(1).Select(line => line.Split(new[] { ' ' }, 3)))
            {
                if (phone.Length < 2 || !IsHex(phone[0], 8) || !IsHex(phone[1], 32)) continue;
                Keys[phone[0]] = Hex.Parse(phone[1]);
                Names[phone[0]] = phone.Length > 2 ? phone[2] : "Phone";
            }
            if (lines.Length == 0 || lines[0] != PcId) Save();
        }

        public static string DefaultPath
        {
            get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Padoru", "phones.txt"); }
        }

        /// <summary>Other phones with this one's name. It may be the same one, as reinstalling the app gives it a new id.</summary>
        public List<string> SameName(string id)
        {
            return Names.Where(n => n.Key != id && n.Value == Names[id]).Select(n => n.Key).ToList();
        }

        public void Save()
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            string fresh = path + ".new";
            lock (Keys) // Shared with WifiHost.
                File.WriteAllLines(fresh, new[] { PcId }.Concat(Keys.Select(k => k.Key + " " + Hex.Text(k.Value) + " " + Names[k.Key])));
            // In one step, so losing power halfway can't lose every pairing.
            if (File.Exists(path)) File.Replace(fresh, path, null);
            else File.Move(fresh, path);
        }

        static bool IsHex(string text, int bytes)
        {
            return text.Length == 2 * bytes && text.All(Uri.IsHexDigit);
        }
    }
}
