using System;
using System.Collections.Generic;
using System.IO;

namespace Padoru
{
    /// <summary>Saves what this app remembers, so that it's never lost halfway.</summary>
    static class SafeFile
    {
        /// <summary>Replaces the file in one step, once the new one is really on the disk. Losing power leaves the old one or the new one.</summary>
        public static void Write(string path, IEnumerable<string> lines)
        {
            Write(path, file =>
            {
                var writer = new StreamWriter(file);
                foreach (string line in lines) writer.WriteLine(line);
                writer.Flush();
            });
        }

        public static void Write(string path, byte[] all) { Write(path, file => file.Write(all, 0, all.Length)); }

        static void Write(string path, Action<Stream> write)
        {
            string fresh = path + ".new";
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            try
            {
                using (var file = new FileStream(fresh, FileMode.Create, FileAccess.Write))
                {
                    write(file);
                    file.Flush(true);
                }
            }
            catch (IOException) // Usually a full disk, which half a file only makes worse.
            {
                try { File.Delete(fresh); } catch (IOException) { }
                throw;
            }
            if (File.Exists(path)) File.Replace(fresh, path, null);
            else File.Move(fresh, path);
        }

        /// <summary>The same, but only writes it down if that isn't possible now. Returns whether it worked.</summary>
        /// <param name="what">What to call it in the log.</param>
        public static bool TryWrite(string path, IEnumerable<string> lines, string what)
        {
            try
            {
                Write(path, lines);
                return true;
            }
            catch (IOException e) { Log.Write("Couldn't save " + what + ": " + e.Message); }
            catch (UnauthorizedAccessException e) { Log.Write("Couldn't save " + what + ": " + e.Message); }
            return false;
        }
    }
}
