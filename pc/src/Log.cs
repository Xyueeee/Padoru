using System;
using System.Collections.Generic;

namespace Padoru
{
    /// <summary>What happened since the app started, for its Log tab. Safe to call from any thread.</summary>
    static class Log
    {
        public const int MaxLines = 1000;

        static readonly Queue<string> lines = new Queue<string>();
        static string last;

        /// <summary>Goes up with every change, so the window knows when to look again.</summary>
        public static int Version { get; private set; }

        /// <summary>Skips what was also written last, as many problems repeat until they're over.</summary>
        public static void Write(string text)
        {
            lock (lines)
            {
                if (text == last) return;
                last = text;
                if (lines.Count == MaxLines) lines.Dequeue();
                lines.Enqueue(DateTime.Now.ToString("HH:mm:ss.fff") + "  " + text.Replace("\n", " "));
                Version++;
            }
        }

        public static string Text
        {
            get { lock (lines) return string.Join(Environment.NewLine, lines); }
        }
    }
}
