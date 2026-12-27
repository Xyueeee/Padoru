using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>The phone running Padoru, connected as a Bluetooth gamepad.</summary>
    sealed class PhonePad : IDisposable
    {
        const string ProductName = "Padoru";
        const int ReportSize = 14;

        readonly FileStream stream;
        readonly byte[] buffer = new byte[ReportSize];
        IAsyncResult pending;

        PhonePad(SafeFileHandle handle)
        {
            stream = new FileStream(handle, FileAccess.Read, ReportSize, true);
        }

        /// <summary>Returns the connected phone, or null if there isn't one.</summary>
        public static PhonePad Find()
        {
            Guid hid;
            HidD_GetHidGuid(out hid);
            foreach (string path in Devices.Paths(hid))
            {
                PhonePad pad = Open(path);
                if (pad != null) return pad;
            }
            return null;
        }

        static PhonePad Open(string path)
        {
            // Every phone model has its own hardware id, so go by the name Padoru gives itself.
            // Asking for no access first avoids disturbing keyboards and mice while looking.
            using (SafeFileHandle query = Devices.Open(path, 0, 0))
            {
                var name = new StringBuilder(127);
                if (query.IsInvalid || !HidD_GetProductString(query, name, name.Capacity * 2)) return null;
                if (name.ToString() != ProductName) return null;
            }
            SafeFileHandle handle = Devices.Open(path, Devices.Read, Devices.Overlapped);
            return handle.IsInvalid ? null : new PhonePad(handle);
        }

        /// <summary>
        /// Waits for the next report. Returns null if the phone went quiet, and throws IOException once it's gone.
        /// </summary>
        public byte[] Read(int timeoutMs)
        {
            if (pending == null) pending = stream.BeginRead(buffer, 0, buffer.Length, null, null);
            if (!pending.AsyncWaitHandle.WaitOne(timeoutMs)) return null;
            IAsyncResult done = pending;
            pending = null;
            if (stream.EndRead(done) == 0) throw new IOException("The phone disconnected.");
            return (byte[])buffer.Clone();
        }

        public void Dispose()
        {
            stream.Dispose();
        }

        [DllImport("hid.dll")] static extern void HidD_GetHidGuid(out Guid guid);
        [DllImport("hid.dll", CharSet = CharSet.Unicode)]
        static extern bool HidD_GetProductString(SafeFileHandle device, StringBuilder name, int bytes);
    }
}
