using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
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
        const string ProductName = "Padoru";
        const int ReportSize = 14;
        const byte GamepadReportId = 1, PrivateReportId = 2;
        const int PrivateUsagePage = 0xFF00;
        const int ClaimMs = 1000;

        readonly FileStream stream;
        readonly byte[] buffer = new byte[ReportSize];
        readonly bool isPrivate;
        readonly Stopwatch sinceClaim = new Stopwatch();
        IAsyncResult pending, claim;

        PhonePad(SafeFileHandle handle, bool isPrivate)
        {
            this.isPrivate = isPrivate;
            // A buffer of 1 means none. With a real one, closing would try to send what's left in it to a phone that's
            // gone, and fail again when the garbage collector closes it, which ends the whole app.
            stream = new FileStream(handle, isPrivate ? FileAccess.ReadWrite : FileAccess.Read, 1, true);
        }

        /// <summary>Returns the connected phone, or null if there isn't one.</summary>
        public static PhonePad Find()
        {
            Guid hid;
            HidD_GetHidGuid(out hid);
            List<string> paths = Devices.Paths(hid);
            // Windows only learns about the private channel when pairing, so phones paired before v1.1 don't have it.
            return paths.Select(path => Open(path, true)).FirstOrDefault(pad => pad != null)
                ?? paths.Select(path => Open(path, false)).FirstOrDefault(pad => pad != null);
        }

        static PhonePad Open(string path, bool isPrivate)
        {
            // Every phone model has its own hardware id, so go by the name Padoru gives itself.
            // Asking for no access first avoids disturbing keyboards and mice while looking.
            using (SafeFileHandle query = Devices.Open(path, 0, 0))
            {
                var name = new StringBuilder(127);
                if (query.IsInvalid || !HidD_GetProductString(query, name, name.Capacity * 2)) return null;
                if (name.ToString() != ProductName || (UsagePage(query) == PrivateUsagePage) != isPrivate) return null;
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
            if (isPrivate && (!sinceClaim.IsRunning || sinceClaim.ElapsedMilliseconds >= ClaimMs)) Claim(true);
            if (pending == null) pending = stream.BeginRead(buffer, 0, buffer.Length, null, null);
            if (!pending.AsyncWaitHandle.WaitOne(timeoutMs)) return null;
            IAsyncResult done = pending;
            pending = null;
            if (stream.EndRead(done) == 0) throw new IOException("The phone disconnected.");
            var report = (byte[])buffer.Clone();
            if (isPrivate && report[0] == PrivateReportId) report[0] = GamepadReportId; // They only differ in that.
            return report;
        }

        void Claim(bool wanted)
        {
            sinceClaim.Restart();
            if (claim != null)
            {
                if (!claim.IsCompleted) return;
                stream.EndWrite(claim);
            }
            claim = stream.BeginWrite(new[] { PrivateReportId, (byte)(wanted ? 1 : 0) }, 0, 2, null, null);
        }

        public void Dispose()
        {
            try
            {
                if (isPrivate)
                {
                    Claim(false);
                    claim.AsyncWaitHandle.WaitOne(300);
                }
            }
            catch (IOException) { } // The phone is gone.
            catch (OperationCanceledException) { }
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
