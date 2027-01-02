using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// Phones on a USB cable in MIDI mode, each on its own thread. They say the same as <see cref="UsbPhones"/>, packed by
    /// <see cref="MidiFraming"/>. Whether their input counts is up to their mode.
    /// </summary>
    sealed class MidiPhones : IDisposable
    {
        const int LookMs = 500, TimeoutMs = 100, BeaconMs = 300, SilentMs = 500, StuckMs = 2000;

        readonly DeviceBook book;
        readonly Func<string, bool> isHeld;
        readonly Action<string, byte[]> onReport;
        readonly Func<string, Feedback> feedbackFor;
        readonly Latency latency;
        readonly byte[] beacon;
        readonly Thread finder;
        readonly Dictionary<string, Thread> threads = new Dictionary<string, Thread>(); // By phone. Only used by the finder.
        volatile bool closing;

        /// <param name="onReport">Called with a phone's id and its report, or null once it goes quiet.</param>
        /// <param name="isHeld">Whether something else needs a phone's MIDI now, by its serial number, which is empty if it has none.</param>
        /// <param name="feedbackFor">What to tell the phone on this connection about its virtual controller.</param>
        /// <param name="latency">Asks the phone that it tests.</param>
        public MidiPhones(string pcId, DeviceBook book, Action<string, byte[]> onReport, Func<string, bool> isHeld, Func<string, Feedback> feedbackFor, Latency latency)
        {
            this.latency = latency;
            this.feedbackFor = feedbackFor;
            this.book = book;
            this.isHeld = isHeld;
            this.onReport = onReport;
            beacon = WifiMessage.Beacon(pcId, Environment.MachineName);
            finder = new Thread(Find) { IsBackground = true };
            finder.Start();
        }

        public void Dispose()
        {
            closing = true;
            finder.Join();
        }

        void Find()
        {
            while (!closing)
            {
                foreach (string done in threads.Where(t => !t.Value.IsAlive).Select(t => t.Key).ToList()) threads.Remove(done);
                try
                {
                    foreach (MidiPort.Phone found in MidiPort.Phones())
                    {
                        MidiPort.Phone phone = found;
                        if (threads.ContainsKey(phone.Id)) continue;
                        string serial = phone.Path == null ? "" : UsbSetup.SerialOf(phone.Path);
                        if (isHeld(serial)) continue;
                        threads[phone.Id] = new Thread(() => Serve(phone, serial)) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
                        threads[phone.Id].Start();
                    }
                }
                catch (Exception e) // Windows' device list can change at any time. The next look may work.
                {
                    Log.Write("MIDI: " + e.Message);
                }
                Thread.Sleep(LookMs);
            }
            foreach (Thread thread in threads.Values) thread.Join();
        }

        void Serve(MidiPort.Phone phone, string serial)
        {
            try
            {
                Device leaving;
                book.Reopened(phone.Id);
                book.Recognise(phone.Id, serial);
                using (var port = new MidiPort(phone))
                {
                    Log.Write("MIDI: opened the phone. Waiting for Padoru to open on it.", book.WhoIs(phone.Id, serial));
                    leaving = Listen(port, phone.Id, serial);
                }
                // It was told to leave MIDI for tethering, so don't open it again unless the user changes their mind.
                while (!closing && leaving != null && leaving.Modes.Mode == ConnectionMode.Tethering && IsThere(phone.Id)) Thread.Sleep(LookMs);
            }
            catch (Exception e) // Unplugged, or in use. If it's still there, the finder tries again.
            {
                Log.Write("MIDI: " + e.Message, book.WhoIs(phone.Id, serial));
            }
        }

        static bool IsThere(string id)
        {
            return MidiPort.Phones().Any(p => p.Id == id);
        }

        /// <summary>Returns the phone if it was told to leave for tethering, or null if this has to stop.</summary>
        Device Listen(MidiPort port, string id, string serial)
        {
            Stopwatch sinceBeacon = null, sinceTaken = Stopwatch.StartNew(), sinceReport = Stopwatch.StartNew();
            bool isSilent = true;
            var teller = new Teller();
            Stopwatch clock = Stopwatch.StartNew();
            try
            {
                while (!closing && !isHeld(serial))
                {
                    bool isDue = sinceBeacon == null || sinceBeacon.ElapsedMilliseconds >= BeaconMs;
                    if (isDue)
                    {
                        if (!IsThere(id)) throw new IOException("The phone left MIDI mode.");
                        if (port.Write(beacon) && port.Write(book.CableMessage(id))) sinceTaken.Restart();
                        else if (sinceTaken.ElapsedMilliseconds >= StuckMs) throw new IOException("The phone doesn't take anything.");
                        sinceBeacon = Stopwatch.StartNew();
                    }
                    Feedback feedback = feedbackFor(id);
                    if ((isDue || teller.IsDue(feedback, clock.ElapsedMilliseconds)) && port.Write(feedback.CableMessage)) teller.Told(feedback, clock.ElapsedMilliseconds);
                    if (latency.IsDue(id)) port.Write(UsbPhones.QuestionOf(latency.Asked(id)));
                    byte[] report = port.Read(Teller.LookMs);
                    byte[] answer = report == null ? null : UsbPhones.AnswerIn(report);
                    if (answer != null) latency.Answered(id, answer[0], answer[1], answer[2]);
                    if (report != null) book.HearCable(id, report, serial);
                    if (report != null && report.Length == UsbPhones.ReportSize)
                    {
                        sinceReport.Restart();
                        isSilent = false;
                        onReport(id, report);
                    }
                    else if (!isSilent && sinceReport.ElapsedMilliseconds >= SilentMs)
                    {
                        isSilent = true;
                        onReport(id, null);
                    }
                    Device device = book.Find(id);
                    byte[] goodbye = device == null || device.Modes.Mode != ConnectionMode.Tethering ? null : device.Next;
                    if (goodbye == null) continue;
                    // The phone only shows what to do once this is quiet.
                    device.Next = null;
                    port.Write(goodbye);
                    Thread.Sleep(TimeoutMs); // Closing would cut it off.
                    return device;
                }
                return null;
            }
            finally
            {
                if (!isSilent) onReport(id, null);
            }
        }
    }
}
