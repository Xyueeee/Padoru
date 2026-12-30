using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// A second Padoru.exe without a window. If the first one gets killed, a phone on the cable would wait for it forever,
    /// and its app couldn't even be opened again. So this one then says goodbye for it,
    /// gives the phone back to Windows, and ends.
    ///
    /// The first one tells it which phones it uses. Being killed closes that connection without <see cref="Bye"/>. After that
    /// one, only giving the phones back is left to do, so that the window needn't stay open for it.
    /// </summary>
    sealed class Watcher : IDisposable
    {
        public const string Command = "watch", Bye = "bye";
        public const int LimitMs = 3000, RetryMs = 50, ReturnMs = 1500, AgainMs = 10000, MaxTries = 3;
        const int WriteMs = 500;

        readonly Process process;

        /// <summary>Works without one too, so this never throws.</summary>
        public Watcher()
        {
            try
            {
                process = Process.Start(new ProcessStartInfo(typeof(Watcher).Assembly.Location, Command)
                {
                    UseShellExecute = false, CreateNoWindow = true, RedirectStandardInput = true
                });
            }
            catch (Win32Exception e)
            {
                Log.Write("Couldn't start the watcher: " + e.Message);
            }
        }

        /// <param name="phones">Paths of all phones on the cable that are in use now.</param>
        public void Tell(IEnumerable<string> phones)
        {
            Say(string.Join("\t", phones));
        }

        public void Dispose()
        {
            Say(Bye);
            if (process != null) process.Dispose();
        }

        void Say(string line)
        {
            if (process == null) return;
            lock (process)
            {
                try
                {
                    process.StandardInput.WriteLine(line);
                    process.StandardInput.Flush();
                }
                catch (IOException) { } // Someone ended it.
                catch (InvalidOperationException) { } // Already disposed.
            }
        }

        /// <summary>What the second one does. Returns once it isn't needed any more.</summary>
        public static void Watch(Func<bool> isReplaced)
        {
            Stopwatch clock = Stopwatch.StartNew();
            Watch(Console.In, Free, UsbSetup.LetGo, UsbSetup.IsAnyTaken, isReplaced, () => clock.ElapsedMilliseconds, Thread.Sleep);
        }

        /// <param name="tell">Says goodbye to a phone. Returns false if it didn't work.</param>
        /// <param name="letGo">Gives all phones back to Windows, once they were told. Returns true if there were none left.</param>
        /// <param name="isBack">Whether a phone came back in the same way.</param>
        /// <param name="isReplaced">Whether a new Padoru.exe looks after the phones by now.</param>
        public static void Watch(TextReader input, Func<string, bool> tell, Func<bool> letGo, Func<bool> isBack, Func<bool> isReplaced, Func<long> clock, Action<int> sleep)
        {
            var phones = new List<string>();
            string line;
            while ((line = input.ReadLine()) != null)
            {
                line = line.TrimStart('\uFEFF'); // Windows can put this first when it uses UTF-8.
                if (line == Bye)
                {
                    phones.Clear();
                    // The first one is still closing, which looks like a new one.
                    for (int waited = 0; isReplaced() && waited < LimitMs; waited += RetryMs) sleep(RetryMs);
                    break;
                }
                phones = line.Split(new[] { '\t' }, StringSplitOptions.RemoveEmptyEntries).ToList();
            }
            for (long start = clock(); phones.Count > 0 && clock() - start < LimitMs && !isReplaced(); sleep(RetryMs)) phones.RemoveAll(p => tell(p));
            for (int tries = 0; tries < MaxTries && !isReplaced() && !letGo(); tries++)
            {
                sleep(ReturnMs);
                if (!isBack()) return;
                // For 10 seconds after they were switched, phones come back in the same way, which opens Padoru on them each time.
                sleep(AgainMs);
            }
        }

        static bool Free(string path)
        {
            try
            {
                using (var phone = new WinUsb(path, WriteMs)) return phone.Write(UsbPhones.Leaving);
            }
            catch (IOException) // Windows may still be closing it for the first one.
            {
                return false;
            }
        }
    }
}
