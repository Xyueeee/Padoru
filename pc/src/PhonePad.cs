using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>
    /// The phone running Padoru, connected over Bluetooth. Uses its private channel and keeps asking it to send input only
    /// there, or games would also get it from the gamepad that Windows sees. The phone app's HidGamepad.kt has the details.
    /// </summary>
    sealed class PhonePad : IDisposable
    {
        /// <summary>What the virtual controller knows any Bluetooth phone as.</summary>
        public const string Id = "Bluetooth";

        const string ProductName = "Padoru";
        const int ReportSize = 14;
        const byte GamepadReportId = 1, PrivateReportId = 2;
        const int PrivateUsagePage = 0xFF00;
        public const int ClaimMs = 1000;
        const int LastMs = 300;

        readonly FileStream stream;
        readonly byte[] buffer = new byte[ReportSize];
        readonly Stopwatch sinceClaim = new Stopwatch();
        IAsyncResult pending, claim;
        bool isClaimDue = true;

        /// <summary>Whether this is the channel that games don't see.</summary>
        public readonly bool IsPrivate;

        /// <summary>Set this to ask the phone to use the private channel. Until then, this only listens.</summary>
        public bool IsPicked;

        /// <summary>Said once, instead of asking for input. Null once it's out.</summary>
        public byte? Message;

        /// <summary>False to leave the phone's own gamepad to games.</summary>
        public bool MayClaim = true;

        public PhonePad(SafeFileHandle handle, bool isPrivate)
        {
            IsPrivate = isPrivate;
            // A buffer of 1 means none. With a real one, closing would try to send what's left in it to a phone that's
            // gone, and fail again when the garbage collector closes it, which ends the whole app.
            stream = new FileStream(handle, isPrivate ? FileAccess.ReadWrite : FileAccess.Read, 1, true);
        }

        /// <summary>Whether a read was started, so that nothing gets missed between calls.</summary>
        public bool IsListening { get { return pending != null; } }

        /// <summary>Everything that could be a phone. <see cref="Open"/> tells.</summary>
        public static List<string> Paths()
        {
            Guid hid;
            HidD_GetHidGuid(out hid);
            return Devices.Paths(hid);
        }

        /// <summary>
        /// Returns null if this isn't a phone running Padoru. Windows only learns about the private channel when pairing, so
        /// phones paired before v1.1 only have the other one.
        /// </summary>
        public static PhonePad Open(string path)
        {
            bool isPrivate;
            // Every phone model has its own hardware id, so go by the name Padoru gives itself.
            // Asking for no access first avoids disturbing keyboards and mice while looking.
            using (SafeFileHandle query = Devices.Open(path, 0, 0))
            {
                var name = new StringBuilder(127);
                if (query.IsInvalid || !HidD_GetProductString(query, name, name.Capacity * 2)) return null;
                if (name.ToString() != ProductName) return null;
                isPrivate = UsagePage(query) == PrivateUsagePage;
            }
            SafeFileHandle handle = Devices.Open(path, isPrivate ? Devices.ReadWrite : Devices.Read, Devices.Overlapped);
            return handle.IsInvalid ? null : new PhonePad(handle, isPrivate);
        }

        static int UsagePage(SafeFileHandle device)
        {
            IntPtr data;
            if (!HidD_GetPreparsedData(device, out data)) return 0;
            Capabilities found;
            HidP_GetCaps(data, out found);
            HidD_FreePreparsedData(data);
            return found.UsagePage;
        }

        /// <summary>
        /// Waits for the next report. Returns null if the phone went quiet, and throws IOException once it's gone.
        /// </summary>
        public byte[] Read(int timeoutMs)
        {
            try
            {
                return ReadReport(timeoutMs);
            }
            catch (OperationCanceledException e) // What Windows does to a claim that was on its way when the phone left.
            {
                throw new IOException("The phone disconnected.", e);
            }
        }

        byte[] ReadReport(int timeoutMs)
        {
            if (IsPrivate && IsPicked && Message != null)
            {
                if (Say(Message.Value))
                {
                    Message = null;
                    isClaimDue = true;
                }
            }
            else if (IsPrivate && IsPicked && MayClaim && (isClaimDue || sinceClaim.ElapsedMilliseconds >= ClaimMs)) isClaimDue = !Say(1);
            if (pending == null) pending = stream.BeginRead(buffer, 0, buffer.Length, null, null);
            if (!pending.AsyncWaitHandle.WaitOne(timeoutMs)) return null;
            IAsyncResult done = pending;
            pending = null;
            if (stream.EndRead(done) == 0) throw new IOException("The phone disconnected.");
            var report = (byte[])buffer.Clone();
            if (IsPrivate && report[0] == PrivateReportId) report[0] = GamepadReportId; // They only differ in that.
            return report;
        }

        /// <summary>Says this last, if it can.</summary>
        public void Tell(byte message)
        {
            if (!IsPrivate) return;
            try
            {
                if (claim != null) claim.AsyncWaitHandle.WaitOne(LastMs);
                if (Say(message)) claim.AsyncWaitHandle.WaitOne(LastMs);
            }
            catch (IOException) { } // The phone is gone.
            catch (OperationCanceledException) { }
        }

        /// <summary>Returns false if the last one is still on its way.</summary>
        bool Say(byte message)
        {
            sinceClaim.Restart();
            if (claim != null)
            {
                if (!claim.IsCompleted) return false;
                IAsyncResult done = claim;
                claim = null; // First, as it can only be ended once, even if this or the next one fails.
                stream.EndWrite(done);
            }
            claim = stream.BeginWrite(new[] { PrivateReportId, message }, 0, 2, null, null);
            return true;
        }

        public void Dispose()
        {
            if (sinceClaim.IsRunning) Tell(0);
            stream.Dispose();
        }

        [StructLayout(LayoutKind.Sequential, Size = 64)]
        struct Capabilities
        {
            public ushort Usage, UsagePage;
        }

        [DllImport("hid.dll")] static extern void HidD_GetHidGuid(out Guid guid);
        [DllImport("hid.dll")] static extern bool HidD_GetPreparsedData(SafeFileHandle device, out IntPtr data);
        [DllImport("hid.dll")] static extern bool HidD_FreePreparsedData(IntPtr data);
        [DllImport("hid.dll")] static extern int HidP_GetCaps(IntPtr data, out Capabilities found);
        [DllImport("hid.dll", CharSet = CharSet.Unicode)]
        static extern bool HidD_GetProductString(SafeFileHandle device, StringBuilder name, int bytes);
    }
}
