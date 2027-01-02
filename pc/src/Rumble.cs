using System;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>
    /// Hears from the ViGEmBus driver what games want one virtual controller's motors to do. The driver answers a request with the
    /// next change, and mixes up quick ones if only one request waits. With several that are read in the order they were made,
    /// the last one is always right.
    /// </summary>
    sealed class RumbleReader : IDisposable
    {
        const uint Request = 0x2AE804; // From ViGEmBus's BusShared.h: IOCTL_XUSB_REQUEST_NOTIFICATION.
        const int Waiting = 16, MessageSize = 12, LargeAt = 8, SmallAt = 9, OverlappedSize = 32, EventAt = 24, IsPending = 997, StopMs = 1000;

        readonly SafeFileHandle bus; // Of its own, as requests that wait would hold up the reports on the other one.
        readonly int serial;
        readonly Thread thread;
        readonly ManualResetEvent stop = new ManualResetEvent(false);
        readonly ManualResetEvent[] done = Enumerable.Range(0, Waiting).Select(i => new ManualResetEvent(false)).ToArray();
        readonly IntPtr[] messages = new IntPtr[Waiting], overlapped = new IntPtr[Waiting];
        volatile int motors;

        public Motors Motors { get { return new Motors((byte)(motors >> 8), (byte)motors); } }

        public RumbleReader(string path, int serial)
        {
            this.serial = serial;
            bus = Devices.Open(path, Devices.ReadWrite, Devices.Overlapped);
            for (int i = 0; i < Waiting; i++)
            {
                messages[i] = Marshal.AllocHGlobal(MessageSize);
                overlapped[i] = Marshal.AllocHGlobal(OverlappedSize);
            }
            thread = new Thread(Read) { IsBackground = true, Name = "Rumble" };
            thread.Start();
        }

        void Read()
        {
            bool isFine = !bus.IsInvalid;
            int asked = 0;
            while (isFine && asked < Waiting) if (isFine = Ask(asked)) asked++;
            for (int i = 0; isFine; i = (i + 1) % Waiting)
            {
                if (WaitHandle.WaitAny(new WaitHandle[] { stop, done[i] }) == 0) break;
                int size;
                isFine = GetOverlappedResult(bus, overlapped[i], out size, true);
                if (!isFine) break;
                motors = Marshal.ReadByte(messages[i], LargeAt) << 8 | Marshal.ReadByte(messages[i], SmallAt);
                isFine = Ask(i);
            }
            if (!isFine) Log.Write("Can't hear rumble from the virtual controller (" + Marshal.GetLastWin32Error() + "). Everything else works.");
            motors = 0;
            if (asked == 0) return;
            CancelIoEx(bus, IntPtr.Zero);
            int ignored;
            for (int i = 0; i < asked; i++) GetOverlappedResult(bus, overlapped[i], out ignored, true); // The driver writes there until then.
        }

        bool Ask(int i)
        {
            for (int at = 0; at < MessageSize; at += 4) Marshal.WriteInt32(messages[i], at, 0);
            for (int at = 0; at < OverlappedSize; at += 4) Marshal.WriteInt32(overlapped[i], at, 0);
            Marshal.WriteInt32(messages[i], MessageSize);
            Marshal.WriteInt32(messages[i], 4, serial);
            done[i].Reset();
            Marshal.WriteIntPtr(overlapped[i], EventAt, done[i].SafeWaitHandle.DangerousGetHandle());
            int size;
            return DeviceIoControl(bus, Request, messages[i], MessageSize, messages[i], MessageSize, out size, overlapped[i]) || Marshal.GetLastWin32Error() == IsPending;
        }

        /// <summary>If the driver doesn't let go in time, this keeps its memory, as it could still write there.</summary>
        public void Dispose()
        {
            stop.Set();
            if (!thread.Join(StopMs)) return;
            bus.Dispose();
            foreach (IntPtr part in messages.Concat(overlapped)) Marshal.FreeHGlobal(part);
            foreach (ManualResetEvent one in done) one.Dispose();
            stop.Dispose();
        }

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool DeviceIoControl(SafeFileHandle device, uint code, IntPtr input, int inputSize, IntPtr output, int outputSize, out int returned, IntPtr overlapped);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool GetOverlappedResult(SafeFileHandle device, IntPtr overlapped, out int size, bool wait);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool CancelIoEx(SafeFileHandle device, IntPtr overlapped);
    }
}
