using System;
using System.Collections.Generic;
using System.IO;

namespace Padoru
{
    static class WatcherTests
    {
        public static void Run(Action<string, object, object> check)
        {
            check("a killed Padoru.exe frees the phone it used", "a freed", Told("a\n", p => true));
            check("all of them", "a b freed", Told("a\nb\ta\n".Replace("b\ta", "a\tb"), p => true));
            check("only those from the last message", "b freed", Told("a\tc\nb\n", p => true));
            check("none if it had none left", "freed", Told("a\n\n", p => true));
            check("none if it never had one", "freed", Told("", p => true));
            check("closed by itself, it said goodbye already, but Windows gets the phones back", "freed", Told("a\n" + Watcher.Bye + "\n", p => true));
            check("a marker that Windows can put first doesn't matter", "a freed", Told("\uFEFFa\n", p => true));
            int left = 3;
            check("a phone that's still busy gets asked again", "a a a freed", Told("a\n", p => --left == 0));
            check("but not for long", true, Tries("a\n", p => false) <= 2 + Watcher.LimitMs / Watcher.RetryMs);
            check("a phone that's busy doesn't stop the others", "a b a freed", Told("a\tb\n", new Queue<bool>(new[] { false, true, true })));
            check("a new Padoru.exe looks after them itself", "", Told("a\n", p => true, true));
            check("a phone that's gone after that needs nothing more", "freed", Told(Watcher.Bye + "\n", p => true, false, () => false));
            check("which is known soon", true, waitedMs < 2000);
            int stays = 2;
            check("a phone that comes back the same way gets another try", "freed freed", Told(Watcher.Bye + "\n", p => true, () => false, () => --stays == 0, () => true));
            check("only after the 10 seconds that Android needs, as each one opens Padoru there", true, waitedMs > 11000);
            check("but not forever", Watcher.MaxTries, Told(Watcher.Bye + "\n", p => true, () => false, () => false, () => true).Split(' ').Length);
            int checks = 0;
            check("the one that's closing isn't a new one", "freed", Told(Watcher.Bye + "\n", p => true, () => ++checks < 4, () => true));
        }

        static int Tries(string said, Func<string, bool> tell)
        {
            return Told(said, tell).Split(' ').Length;
        }

        static string Told(string said, Queue<bool> answers)
        {
            return Told(said, p => answers.Dequeue());
        }

        static string Told(string said, Func<string, bool> tell, bool isReplaced = false, Func<bool> letGo = null)
        {
            return Told(said, tell, () => isReplaced, letGo ?? (() => true));
        }

        static long waitedMs;

        static string Told(string said, Func<string, bool> tell, Func<bool> isReplaced, Func<bool> letGo, Func<bool> isBack = null)
        {
            var told = new List<string>();
            long now = 0;
            Watcher.Watch(new StringReader(said), phone =>
            {
                told.Add(phone);
                return tell(phone);
            }, () =>
            {
                told.Add("freed");
                return letGo();
            }, isBack ?? (() => false), isReplaced, () => now, ms => now += ms);
            waitedMs = now;
            return string.Join(" ", told);
        }
    }
}
