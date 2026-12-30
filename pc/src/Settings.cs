using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace Padoru
{
    enum Look { System, Dark, Light }

    /// <summary>What the user chose for this app itself. The file has a line for each, with its name and value.</summary>
    sealed class Settings
    {
        readonly string path;

        public Look Look;

        /// <summary>Whether the menu has the log.</summary>
        public bool ShowsLog;

        /// <param name="path">Null to only remember them until the app closes.</param>
        public Settings(string path = null)
        {
            this.path = path;
            try
            {
                if (path == null || !File.Exists(path)) return;
                Dictionary<string, string> saved = File.ReadAllLines(path).Select(l => l.Split(new[] { ' ' }, 2)).Where(l => l.Length == 2).GroupBy(l => l[0]).ToDictionary(l => l.Key, l => l.Last()[1]);
                string value;
                Look look;
                if (saved.TryGetValue("look", out value) && Enum.TryParse(value, out look) && Enum.IsDefined(typeof(Look), look)) Look = look;
                ShowsLog = saved.TryGetValue("log", out value) && value == "yes";
            }
            catch (IOException e) { Log.Write("Couldn't read the settings: " + e.Message); }
            catch (UnauthorizedAccessException e) { Log.Write("Couldn't read the settings: " + e.Message); }
        }

        public static string DefaultPath { get { return Pairings.PathOf("settings"); } }

        public void Save()
        {
            if (path != null) SafeFile.TryWrite(path, new[] { "look " + Look, "log " + (ShowsLog ? "yes" : "no") }, "the settings");
        }
    }
}
