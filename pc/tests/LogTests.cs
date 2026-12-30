using System;
using System.Linq;

namespace Padoru
{
    static class LogTests
    {
        public static void Run(Action<string, object, object> check)
        {
            Log.Write("about a", "a");
            Log.Write("about b", "b");
            Log.Write("general");
            int before = Log.Version;
            Log.Write("about a", "a");
            Log.Write("about b", "b");
            check("log skips repeats of each phone", before, Log.Version);
            Log.NameOf = id => id == "a" ? "Phone A" : null;
            check("log says which phone", true, Log.Text.Contains("  Phone A: about a") && Log.Text.Contains("  about b"));
            check("log of one phone", "Phone A: about a", string.Join(";", Log.TextOf("a").Split('\n').Select(l => l.Substring(14))));
            Log.NameOf = id => "Phone " + id;
            Log.Remember("b"); // Even if nobody looked at the log.
            Log.NameOf = delegate { return null; };
            check("log keeps the name of a phone that was removed", true, Log.Text.Contains("  Phone A: about a") && Log.Text.Contains("  Phone b: about b"));
            check("log of a phone that never did anything", "", Log.TextOf("c"));
            Log.NameOf = delegate { return null; };
            Log.Write("one");
            int version = Log.Version;
            Log.Write("one");
            check("log skips repeats", version, Log.Version);
            Log.Write("two\nlines");
            check("log keeps a message on one line", true, Log.Text.EndsWith("  two lines"));
            for (int i = 0; i <= Log.MaxLines; i++) Log.Write("line " + i);
            string[] all = Log.Text.Split(new[] { Environment.NewLine }, StringSplitOptions.None);
            check("log drops the oldest", Log.MaxLines + " line 1", all.Length + " " + all[0].Substring(14));
        }
    }
}
