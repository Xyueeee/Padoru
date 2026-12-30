using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>What happened since the app started, for its Log page. Safe to call from any thread.</summary>
    static class Log
    {
        public const int MaxLines = 1000;

        sealed class Line
        {
            public string Time, Text, Phone;
        }

        static readonly Queue<Line> lines = new Queue<Line>();
        static readonly Dictionary<string, string> last = new Dictionary<string, string>(); // By phone, or "" for the rest.

        static readonly Dictionary<string, string> names = new Dictionary<string, string>(); // The last one of each phone, as it can be removed.

        /// <summary>What to call a phone, by its id. Null if it has no name.</summary>
        public static Func<string, string> NameOf = delegate { return null; };

        /// <summary>Goes up with every change, so the window knows when to look again.</summary>
        public static int Version { get; private set; }

        /// <summary>Skips what was also written last about the same phone, as many problems repeat until they're over.</summary>
        /// <param name="phone">The id of the phone that this is about, or null.</param>
        public static void Write(string text, string phone = null)
        {
            lock (lines)
            {
                string before;
                if (last.TryGetValue(phone ?? "", out before) && text == before) return;
                last[phone ?? ""] = text;
                if (lines.Count == MaxLines) lines.Dequeue();
                lines.Enqueue(new Line { Time = DateTime.Now.ToString("HH:mm:ss.fff"), Text = text.Replace("\n", " "), Phone = phone });
                Version++;
            }
        }

        public static string Text { get { return TextOf(null); } }

        /// <summary>Keeps the name of a phone that's about to be removed.</summary>
        public static void Remember(string phone)
        {
            string name = NameOf(phone); // Can need other locks, so not while holding this one.
            if (name == null) return;
            lock (lines) names[phone] = name;
        }

        /// <param name="phone">Null for everything.</param>
        public static string TextOf(string phone)
        {
            Line[] shown;
            lock (lines) shown = lines.Where(l => phone == null || l.Phone == phone).ToArray();
            foreach (string each in shown.Where(l => l.Phone != null).Select(l => l.Phone).Distinct()) Remember(each);
            lock (lines)
            {
                return string.Join(Environment.NewLine, shown.Select(l => l.Time + "  " + (l.Phone != null && names.ContainsKey(l.Phone) ? names[l.Phone] + ": " : "") + l.Text));
            }
        }
    }
}
