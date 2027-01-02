using System;
using System.ComponentModel;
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
    sealed class VirtualXbox : IPad
    {
        // From ViGEmBus's BusShared.h.
        static readonly Guid Bus = new Guid("96E42B22-F5E9-42F8-B043-ED0F932F014F");
        const uint PlugIn = 0x2AA004, Unplug = 0x2AA008, CheckVersion = 0x2AA00C, WaitReady = 0x2AA010, Submit = 0x2AA808;
        const int CommonVersion = 1, Xbox360 = 0, MicrosoftXbox360Id = 0x028E045E;
        const int NoMoreItems = 259, RetryMs = 100, PlaceMs = 1000;

        readonly SafeFileHandle bus;
        readonly int serial;
        readonly RumbleReader rumble;

        public int? Place { get; private set; }

        public Motors Motors { get { return rumble.Motors; } }

        /// <summary>
        /// Waits until Windows is ready for it, or isClosing. Never gives up on one to make another, because while Windows is
        /// busy with some other device, it can't start or remove any. They'd all turn up later, and stay until a restart.
        /// </summary>
        public VirtualXbox(Func<bool> isClosing)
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
            }
            catch
            {
                bus.Dispose();
                throw;
            }
            Controllers.SetOurs(serial, true);
            rumble = new RumbleReader(path, serial);
            while (!isClosing() && !(Call(WaitReady, serial) && Centre()))
            {
                Log.Write("Waiting for Windows to start the virtual XInput controller.");
                Thread.Sleep(RetryMs);
            }
            for (int waited = 0; !isClosing() && !((Place = Controllers.PlaceOf(serial)) > 0) && waited < PlaceMs; waited += RetryMs) Thread.Sleep(RetryMs);
        }

        /// <summary>
        /// A new virtual controller reports slightly off-centre sticks, and the driver skips reports that match what it
        /// last got, which starts out as neutral. So send something different first.
        /// </summary>
        bool Centre()
        {
            var nudge = new byte[XboxReport.Size];
            nudge[4] = 1;
            if (!Call(Submit, Message(nudge))) return false;
            Thread.Sleep(50); // Long enough for Windows to pick it up.
            return Call(Submit, Message(XboxReport.Neutral));
        }

        /// <summary>
        /// Returns false if Windows isn't asking for input right now, which happens while it starts or sleeps. The report
        /// is lost then.
        /// </summary>
        public bool Send(byte[] report)
        {
            if (Call(Submit, Message(report))) return true;
            if (Marshal.GetLastWin32Error() == NoMoreItems) return false;
            throw new Win32Exception();
        }

        byte[] Message(byte[] report)
        {
            var message = new byte[8 + XboxReport.Size];
            BitConverter.GetBytes(message.Length).CopyTo(message, 0);
            BitConverter.GetBytes(serial).CopyTo(message, 4);
            report.CopyTo(message, 8);
            return message;
        }

        public void Dispose()
        {
            rumble.Dispose(); // First, as the driver shouldn't lose a controller that it's still asked about.
            Call(Unplug, serial);
            Controllers.SetOurs(serial, false);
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
}
