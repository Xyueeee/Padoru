using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;

namespace Padoru
{
    /// <summary>A layout that a phone keeps on this PC.</summary>
    sealed class Backup
    {
        /// <summary>The name of its file, which this app made.</summary>
        public string Id;
        public string Phone, Layout, Name, Print;

        /// <summary>When it was made, in ms since 1970.</summary>
        public long Ms;
        public int Size;
    }

    /// <summary>
    /// The backups of all phones, each in a file of its own. It starts with a few lines about it, and then has what the phone would
    /// export. Safe to call from any thread.
    /// </summary>
    sealed class Backups
    {
        const string Kind = "Padoru backup 1", Ending = ".backup";
        const byte Done = 0, NotThere = 1, NotSaved = 2, Unknown = 3;
        const byte ListAll = 1, Save = 2, Open = 3;
        const int MaxAbout = 4096, MaxStart = 1 << 20;
        const string IdForm = "^[0-9a-f]{32}$";
        static readonly DateTime Start = new DateTime(1970, 1, 1, 0, 0, 0, DateTimeKind.Utc);

        readonly string folder;
        readonly object gate = new object();
        Backup[] all; // Null until someone asks.

        public Backups(string folder)
        {
            this.folder = folder;
        }

        public static string DefaultFolder { get { return Path.Combine(Path.GetDirectoryName(Pairings.DefaultPath), "backups"); } }

        public static DateTime TimeOf(Backup backup) { return Start.AddMilliseconds(backup.Ms).ToLocalTime(); }

        /// <summary>The newest one first. Replaced, never changed.</summary>
        public Backup[] All
        {
            get
            {
                lock (gate) return all ?? (all = Look());
            }
        }

        /// <summary>Returns whether it's gone.</summary>
        public bool Delete(string id)
        {
            lock (gate)
            {
                all = null;
                try
                {
                    File.Delete(PathOf(id));
                    return true;
                }
                catch (IOException e) { Log.Write("Couldn't delete a backup: " + e.Message); }
                catch (UnauthorizedAccessException e) { Log.Write("Couldn't delete a backup: " + e.Message); }
                return false;
            }
        }

        /// <summary>Does what a phone asks for. The first byte of the answer says whether it worked.</summary>
        /// <param name="phone">The one that it surely is, or null if only it says so, as on the cable.</param>
        public byte[] Answer(byte[] question, string phone = null)
        {
            try
            {
                using (var from = new BinaryReader(new MemoryStream(question)))
                {
                    byte what = from.ReadByte();
                    string says = Hex.Text(Exactly(from, 8));
                    if (what == ListAll) return Listed();
                    if (what == Open) return Opened(Text(from));
                    if (what == Save) return new[] { Keep(phone ?? says, Text(from), Text(from), Text(from), Exactly(from, (int)(question.Length - from.BaseStream.Position))) };
                }
            }
            catch (EndOfStreamException) { }
            return new[] { Unknown };
        }

        byte Keep(string phone, string layout, string name, string print, byte[] file)
        {
            string id = Hex.Text(Transfer.Sha256(Encoding.UTF8.GetBytes(phone + "/" + layout))).Substring(0, 32);
            long now = (long)(DateTime.UtcNow - Start).TotalMilliseconds;
            string about = string.Join("\n", Kind, phone, Line(layout), Line(name), Line(print), now.ToString(CultureInfo.InvariantCulture), Hex.Text(Transfer.Sha256(file)), "");
            lock (gate)
            {
                all = null;
                try
                {
                    SafeFile.Write(PathOf(id), Transfer.Joined(Encoding.UTF8.GetBytes(about), file));
                    Log.Write("Backed up the layout \"" + Line(name) + "\".", phone);
                    return Done;
                }
                catch (IOException e) { Log.Write("Couldn't save a backup: " + e.Message, phone); }
                catch (UnauthorizedAccessException e) { Log.Write("Couldn't save a backup: " + e.Message, phone); }
                return NotSaved;
            }
        }

        byte[] Listed()
        {
            Backup[] now = All.Take(ushort.MaxValue).ToArray();
            var to = new MemoryStream();
            using (var writer = new BinaryWriter(to))
            {
                writer.Write(Done);
                writer.Write((ushort)now.Length);
                foreach (Backup b in now)
                {
                    foreach (string text in new[] { b.Id, b.Phone, b.Layout, b.Name, b.Print })
                    {
                        byte[] bytes = Encoding.UTF8.GetBytes(text);
                        writer.Write((ushort)bytes.Length);
                        writer.Write(bytes);
                    }
                    writer.Write(b.Ms);
                    writer.Write(b.Size);
                }
            }
            return to.ToArray();
        }

        /// <summary>What it looks like in the phone's list, as a picture, in dark or in light. Null if it's from before v1.6, or can't be opened.</summary>
        public byte[] PreviewOf(string id, bool isLight)
        {
            // It's in front of the pictures and fonts, which can be large, so the start is enough.
            string text = StartOf(id);
            if (text == null) return null;
            string name = isLight ? "\"previewLight\":\"" : "\"previewDark\":\"";
            int start = text.IndexOf(name, StringComparison.Ordinal), end = start < 0 ? -1 : text.IndexOf('"', start + name.Length);
            if (end < 0) return null;
            try
            {
                return Convert.FromBase64String(text.Substring(start + name.Length, end - start - name.Length));
            }
            catch (FormatException) { return null; }
        }

        string StartOf(string id)
        {
            if (!Regex.IsMatch(id, IdForm)) return null;
            lock (gate)
                try
                {
                    using (var file = new FileStream(PathOf(id), FileMode.Open, FileAccess.Read, FileShare.Read))
                        return Encoding.ASCII.GetString(new BinaryReader(file).ReadBytes(MaxStart));
                }
                catch (IOException e) { Log.Write("Couldn't open a backup: " + e.Message); }
                catch (UnauthorizedAccessException e) { Log.Write("Couldn't open a backup: " + e.Message); }
            return null;
        }

        byte[] Opened(string id)
        {
            if (!Regex.IsMatch(id, IdForm)) return new[] { NotThere }; // It becomes part of a path.
            lock (gate)
                try
                {
                    if (!File.Exists(PathOf(id))) return new[] { NotThere };
                    byte[] whole = File.ReadAllBytes(PathOf(id));
                    int start;
                    string sum;
                    if (Read(id, whole, whole.Length, out start, out sum) == null) return new[] { NotThere };
                    byte[] file = whole.Skip(start).ToArray();
                    if (Hex.Text(Transfer.Sha256(file)) == sum) return Transfer.Joined(new[] { Done }, file);
                    Log.Write("A backup is damaged.");
                }
                catch (IOException e) { Log.Write("Couldn't open a backup: " + e.Message); }
                catch (UnauthorizedAccessException e) { Log.Write("Couldn't open a backup: " + e.Message); }
            return new[] { NotThere };
        }

        Backup[] Look()
        {
            var found = new List<Backup>();
            try
            {
                if (!Directory.Exists(folder)) return new Backup[0];
                foreach (string path in Directory.GetFiles(folder, "*" + Ending))
                    using (var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read))
                    {
                        var about = new byte[MaxAbout];
                        int length = file.Read(about, 0, about.Length), start;
                        string sum;
                        Backup backup = Read(Path.GetFileNameWithoutExtension(path), about.Take(length).ToArray(), (int)Math.Min(int.MaxValue, file.Length), out start, out sum);
                        if (backup != null) found.Add(backup);
                    }
            }
            catch (IOException e) { Log.Write("Couldn't look for backups: " + e.Message); }
            catch (UnauthorizedAccessException e) { Log.Write("Couldn't look for backups: " + e.Message); }
            return found.OrderByDescending(b => b.Ms).ToArray();
        }

        /// <summary>What the first lines say, or null if this is something else.</summary>
        static Backup Read(string id, byte[] begin, int size, out int start, out string sum)
        {
            var lines = new List<string>();
            start = 0;
            sum = null;
            while (lines.Count < 7)
            {
                int end = Array.IndexOf(begin, (byte)'\n', start, Math.Min(begin.Length, MaxAbout) - start);
                if (end < 0) return null;
                lines.Add(Encoding.UTF8.GetString(begin, start, end - start));
                start = end + 1;
            }
            long ms;
            if (lines[0] != Kind || !long.TryParse(lines[5], NumberStyles.None, CultureInfo.InvariantCulture, out ms) || ms > 253370764800000) return null;
            sum = lines[6];
            return new Backup { Id = id, Phone = lines[1], Layout = lines[2], Name = lines[3], Print = lines[4], Ms = ms, Size = size - start };
        }

        string PathOf(string id) { return Path.Combine(folder, id + Ending); }

        /// <summary>It comes from the phone, so it must stay one short line.</summary>
        static string Line(string text) { return new string(text.Select(c => char.IsControl(c) ? ' ' : c).Take(200).ToArray()); }

        static string Text(BinaryReader from) { return Encoding.UTF8.GetString(Exactly(from, from.ReadUInt16())); }

        static byte[] Exactly(BinaryReader from, int size)
        {
            byte[] read = from.ReadBytes(size);
            if (read.Length != size) throw new EndOfStreamException();
            return read;
        }
    }
}
