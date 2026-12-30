using System;
using System.Diagnostics;
using System.Threading;
using System.Windows;

namespace Padoru
{
    static class Program
    {
        const string MutexName = "PadoruPcApp";

        static bool IsRunning()
        {
            try
            {
                using (Mutex.OpenExisting(MutexName)) return true;
            }
            catch (WaitHandleCannotBeOpenedException)
            {
                return false;
            }
            catch (UnauthorizedAccessException) // It runs as administrator, and this one doesn't.
            {
                return true;
            }
        }

        [STAThread]
        static int Main(string[] arguments)
        {
            if (arguments.Length == 1 && arguments[0] == Watcher.Command)
            {
                Watcher.Watch(IsRunning);
                return 0;
            }
            UsbSetup.Result? done = UsbSetup.Handle(arguments);
            if (done != null) return (int)done;

            if (IsRunning())
            {
                MessageBox.Show("Padoru is already running.", "Padoru");
                return 0;
            }
            if (!Admin.IsAdmin)
                using (Process elevated = Admin.Start("")) // If the user says no, this one carries on without.
                    if (elevated != null) return 0;

            bool first;
            using (new Mutex(true, MutexName, out first))
            {
                if (!first) return 0; // Another one started while the user was being asked.
                var app = new Application();
                Problems.Catch(app);
                app.Resources = (ResourceDictionary)Ui.Load("Theme");
                app.Run(new MainWindow().Window);
                return 0;
            }
        }
    }
}
