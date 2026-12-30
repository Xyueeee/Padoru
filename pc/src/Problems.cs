using System;
using System.IO;
using System.Threading;
using System.Windows;

namespace Padoru
{
    /// <summary>What to do about errors that nothing else handles: write them down, and tell the user.</summary>
    static class Problems
    {
        static int shown;

        public static void Catch(Application app)
        {
            app.DispatcherUnhandledException += (sender, e) =>
            {
                e.Handled = true;
                Log.Write("Unexpected: " + e.Exception);
                // The same one can come back at once, so don't fill the screen.
                if (Interlocked.Exchange(ref shown, 1) == 0)
                    MessageBox.Show("Something in Padoru went wrong. It keeps running, but if something doesn't work, close it and open it again.\n\n"
                        + e.Exception.Message + "\n\nThe Log page has the details.", "Padoru");
            };
            AppDomain.CurrentDomain.UnhandledException += (sender, e) =>
            {
                string path = Path.Combine(Path.GetDirectoryName(Pairings.DefaultPath), "error.txt"), where = "";
                try
                {
                    Directory.CreateDirectory(Path.GetDirectoryName(path));
                    File.WriteAllText(path, Log.Text + Environment.NewLine + Environment.NewLine + e.ExceptionObject);
                    where = "\n\nThe details are in " + path + ".";
                }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
                MessageBox.Show("Padoru ran into a problem and has to close. You can open it again right away." + where, "Padoru");
                Environment.Exit(1); // Windows' own error window would only say that it stopped working.
            };
        }
    }
}
