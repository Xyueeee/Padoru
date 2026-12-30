using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;

namespace Padoru
{
    /// <summary>
    /// This PC's id and the phones it allows, kept in the user's own AppData folder. Starts with the PC's id,
    /// then has a line with each phone's id, key and name. Windows protects the keys, so only this user of this PC can read them.
    /// </summary>
    sealed class Pairings
    {
        const int KeySize = 32;

        readonly string path;

        public string PcId { get; private set; }
        public Dictionary<string, byte[]> Keys { get; private set; }

        /// <summary>Only the window's thread changes them, but the cable's also looks.</summary>
        public IDictionary<string, string> Names { get; private set; }

        public Pairings(string path)
        {
            this.path = path;
            Keys = new Dictionary<string, byte[]>();
            Names = new ConcurrentDictionary<string, string>();
            string[] lines = File.Exists(path) ? File.ReadAllLines(path) : new string[0];
            PcId = lines.Length > 0 && IsHex(lines[0], 8) ? lines[0] : Hex.Text(WifiHost.Random(8));
            bool isGood = lines.Length == 0 || lines[0] == PcId, isPlain = false;
            foreach (string[] phone in lines.Skip(1).Select(line => line.Split(new[] { ' ' }, 3)))
            {
                byte[] key = phone.Length < 2 || !IsHex(phone[0], 8) ? null : IsHex(phone[1], KeySize) ? Hex.Parse(phone[1]) : Unprotect(phone[1]);
                if (key == null)
                {
                    isGood = false;
                    continue;
                }
                isPlain |= IsHex(phone[1], KeySize); // From before v1.3.
                Keys[phone[0]] = key;
                Names[phone[0]] = phone.Length > 2 ? phone[2] : "Phone";
            }
            if (isGood && !isPlain && lines.Length > 0) return;
            try
            {
                if (!isGood)
                {
                    Log.Write("Some of the paired phones couldn't be read. The old file is now " + path + ".damaged.");
                    File.Copy(path, path + ".damaged", true);
                }
                Save();
            }
            catch (IOException e) { Log.Write("Couldn't save the paired phones: " + e.Message); }
            catch (UnauthorizedAccessException e) { Log.Write("Couldn't save the paired phones: " + e.Message); }
        }

        public static string DefaultPath
        {
            get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Padoru", "phones.dat"); }
        }

        /// <summary>Where this app keeps something else, next to the phones.</summary>
        public static string PathOf(string name)
        {
            return CarryOver(Path.Combine(Path.GetDirectoryName(DefaultPath), name + ".dat"));
        }

        /// <summary>Before v1.3, these were .txt files. Renames the old one, and returns the path to use.</summary>
        public static string CarryOver(string path)
        {
            string old = Path.ChangeExtension(path, ".txt");
            try
            {
                if (File.Exists(old) && !File.Exists(path)) File.Move(old, path);
                return path;
            }
            catch (IOException) { } // Another program has it open. The next start tries again.
            catch (UnauthorizedAccessException) { }
            return old;
        }

        public void Save()
        {
            string[] lines;
            lock (Keys) // Shared with WifiHost, where input waits for it. So not while writing.
                lines = new[] { PcId }.Concat(Keys.Select(k => k.Key + " " + Hex.Text(ProtectedData.Protect(k.Value, null, DataProtectionScope.CurrentUser)) + " " + Names[k.Key])).ToArray();
            SafeFile.Write(path, lines);
        }

        /// <summary>Returns null if it's damaged, or from another user or PC.</summary>
        static byte[] Unprotect(string text)
        {
            if (text.Length % 2 != 0 || !text.All(Uri.IsHexDigit)) return null;
            try
            {
                byte[] key = ProtectedData.Unprotect(Hex.Parse(text), null, DataProtectionScope.CurrentUser);
                return key.Length == KeySize ? key : null;
            }
            catch (CryptographicException)
            {
                return null;
            }
        }

        static bool IsHex(string text, int bytes)
        {
            return text.Length == 2 * bytes && text.All(Uri.IsHexDigit);
        }
    }
}
