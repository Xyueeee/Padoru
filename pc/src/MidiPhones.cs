using System;
using System.Diagnostics;
using System.IO;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// A phone on a USB cable in MIDI mode, if the user picked that, or it's automatic. Says the same as
    /// <see cref="UsbPhones"/>, packed by <see cref="MidiFraming"/>.
    /// </summary>
    sealed class MidiPhones : IDisposable
    {
        const int LookMs = 500, TimeoutMs = 100, BeaconMs = 300, SilentMs = 500, StuckMs = 2000;
        const string Id = Wired.MidiPrefix + "phone";

        readonly Action<string, byte[]> onReport;
        readonly byte[] beacon;
        readonly Thread thread;
        volatile bool closing, paused;

        /// <param name="onReport">Called with a phone's id and its report, or null once it goes quiet.</param>
        public MidiPhones(string pcId, Action<string, byte[]> onReport)
        {
            this.onReport = onReport;
            beacon = WifiMessage.Beacon(pcId, Environment.MachineName);
            thread = new Thread(Run) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
            thread.Start();
        }

        public void Dispose()
        {
            closing = true;
            thread.Join();
        }

        /// <summary>Lets go of the phone while true, so that <see cref="UsbSetup"/> can use it.</summary>
        public bool IsPaused { set { paused = value; } }

        bool IsStopping
        {
            get { return closing || paused || Wired.Current != WiredType.Midi && ModeSync.Current.Mode != ConnectionMode.Automatic; }
        }

        void Run()
        {
            while (!closing)
            {
                if (!IsStopping && MidiPort.IsThere)
                {
                    try
                    {
                        using (var phone = new MidiPort())
                        {
                            Log.Write("MIDI: opened a phone. Waiting for Padoru to open on it.");
                            Listen(phone);
                        }
                    }
                    catch (Exception e) // Unplugged, or in use. If it's still there, this tries again.
                    {
                        Log.Write("MIDI: " + e.Message);
                    }
                }
                Thread.Sleep(LookMs);
            }
        }

        void Listen(MidiPort phone)
        {
            Stopwatch sinceBeacon = null, sinceTaken = Stopwatch.StartNew(), sinceReport = Stopwatch.StartNew();
            bool isSilent = true;
            try
            {
                while (!IsStopping)
                {
                    if (sinceBeacon == null || sinceBeacon.ElapsedMilliseconds >= BeaconMs)
                    {
                        if (!MidiPort.IsThere) throw new IOException("The phone left MIDI mode.");
                        if (phone.Write(beacon) && phone.Write(ModeSync.Current.CableMessage(Id))) sinceTaken.Restart();
                        else if (sinceTaken.ElapsedMilliseconds >= StuckMs) throw new IOException("The phone doesn't take anything.");
                        sinceBeacon = Stopwatch.StartNew();
                    }
                    byte[] report = phone.Read(TimeoutMs);
                    if (report != null) ModeSync.Current.HearCable(Id, report);
                    if (report != null && report.Length == UsbPhones.ReportSize)
                    {
                        sinceReport.Restart();
                        isSilent = false;
                        onReport(Id, report);
                    }
                    else if (!isSilent && sinceReport.ElapsedMilliseconds >= SilentMs)
                    {
                        isSilent = true;
                        onReport(Id, null);
                    }
                }
                byte[] goodbye = Wired.Goodbye;
                if (closing || goodbye == null) return;
                phone.Write(goodbye);
                Thread.Sleep(TimeoutMs); // Closing would cut it off.
            }
            finally
            {
                if (!isSilent) onReport(Id, null);
            }
        }
    }
}
