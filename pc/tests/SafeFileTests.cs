using System;
using System.IO;

namespace Padoru
{
    static class SafeFileTests
    {
        public static void Run(Action<string, object, object> check)
        {
            string folder = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid()), path = Path.Combine(folder, "deeper", "thing.dat");
            try
            {
                SafeFile.Write(path, new[] { "one", "two é" });
                check("a file is saved, with its folder", "one|two é", string.Join("|", File.ReadAllLines(path)));
                SafeFile.Write(path, new[] { "three" });
                check("saving replaces all of it", "three", string.Join("|", File.ReadAllLines(path)));
                check("and leaves nothing else behind", 1, Directory.GetFiles(Path.GetDirectoryName(path)).Length);
                using (File.Open(path, FileMode.Open, FileAccess.Read, FileShare.Read))
                    check("a file in use can't be saved", false, SafeFile.TryWrite(path, new[] { "four" }, "the test"));
                check("which keeps the old one", "three", string.Join("|", File.ReadAllLines(path)));
                check("and says so", true, Log.Text.Contains("Couldn't save the test: "));
                check("later it works", true, SafeFile.TryWrite(path, new[] { "five" }, "the test"));
                check("with the newest", "five", string.Join("|", File.ReadAllLines(path)));
            }
            finally
            {
                Directory.Delete(folder, true);
            }
        }
    }
}
