using System;
using System.Linq;

namespace Padoru
{
    static class LogTests
    {
        public static void Run(Action<string, object, object> check)
        {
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
