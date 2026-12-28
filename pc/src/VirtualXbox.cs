using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>
    /// A virtual Xbox 360 controller, made by the ViGEmBus driver. It unplugs itself if this app closes or crashes.
    ///
    /// Windows has its own virtual Xbox controller (xboxgipsynthetic.dll) that needs no driver, but it's undocumented,
    /// needs administrator rights, and randomly crashed or hung in testing.
    /// </summary>
    sealed class VirtualXbox : IDisposable
    {
        // From ViGEmBus's BusShared.h.
        static readonly Guid Bus = new Guid("96E42B22-F5E9-42F8-B043-ED0F932F014F");
        const uint PlugIn = 0x2AA004, Unplug = 0x2AA008, CheckVersion = 0x2AA00C, WaitReady = 0x2AA010, Submit = 0x2AA808;
        const int CommonVersion = 1, Xbox360 = 0, MicrosoftXbox360Id = 0x028E045E;
        const int NoMoreItems = 259, StartMs = 5000;

        readonly SafeFileHandle bus;
        readonly int serial;

        public VirtualXbox()
        {
            string path = Devices.Paths(Bus).FirstOrDefault();
            if (path == null) throw new DriverMissingException();
            bus = Devices.Open(path, Devices.ReadWrite, 0);
            if (bus.IsInvalid) throw new Win32Exception();
            try
            {
                Require(Call(CheckVersion, CommonVersion));
                // Other apps can have virtual controllers too, so take the first free number.
                for (serial = 1; !Call(PlugIn, serial, Xbox360, MicrosoftXbox360Id); serial++)
                    if (serial == 64) throw new Win32Exception();
                Require(Call(WaitReady, serial));
                Centre();
            }
            catch
            {
                bus.Dispose();
                throw;
            }
        }

        /// <summary>
        /// A new virtual controller reports slightly off-centre sticks, and the driver skips reports that match what it
        /// last got, which starts out as neutral. So send something different first.
        /// </summary>
        void Centre()
        {
            var nudge = new byte[XboxReport.Size];
            nudge[4] = 1;
            SendSoon(nudge);
            Thread.Sleep(50); // Long enough for Windows to pick it up.
            SendSoon(XboxReport.Neutral);
        }

        /// <summary>Windows can need a moment before it listens to a new controller.</summary>
        void SendSoon(byte[] report)
        {
            Stopwatch waited = Stopwatch.StartNew();
            while (!Send(report))
            {
                if (waited.ElapsedMilliseconds > StartMs) throw new IOException("Windows doesn't respond to it.");
                Thread.Sleep(5);
            }
        }

        /// <summary>
        /// Returns false if Windows isn't asking for input right now, which happens while it starts or sleeps. The report
        /// is lost then.
        /// </summary>
        public bool Send(byte[] report)
        {
            var message = new byte[8 + XboxReport.Size];
            BitConverter.GetBytes(message.Length).CopyTo(message, 0);
            BitConverter.GetBytes(serial).CopyTo(message, 4);
            report.CopyTo(message, 8);
            if (Call(Submit, message)) return true;
            if (Marshal.GetLastWin32Error() == NoMoreItems) return false;
            throw new Win32Exception();
        }

        public void Dispose()
        {
            Call(Unplug, serial);
            bus.Dispose();
        }

        /// <summary>Every message starts with its own size.</summary>
        bool Call(uint code, params int[] fields)
        {
            var message = new byte[4 + 4 * fields.Length];
            BitConverter.GetBytes(message.Length).CopyTo(message, 0);
            Buffer.BlockCopy(fields, 0, message, 4, 4 * fields.Length);
            return Call(code, message);
        }

        bool Call(uint code, byte[] message)
        {
            int returned;
            return DeviceIoControl(bus, code, message, message.Length, message, message.Length, out returned, IntPtr.Zero);
        }

        static void Require(bool succeeded)
        {
            if (!succeeded) throw new Win32Exception();
        }

        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool DeviceIoControl(SafeFileHandle device, uint code, byte[] input, int inputSize, byte[] output,
            int outputSize, out int returned, IntPtr overlapped);
    }

    sealed class DriverMissingException : Exception
    {
        public DriverMissingException() : base("The ViGEmBus driver isn't installed on this PC.") { }
    }
}
