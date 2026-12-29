using System;
using System.IO;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>A USB device that uses WinUSB, the driver Windows has for apps that talk to one directly.</summary>
    sealed class WinUsb : IDisposable
    {
        const int TimedOut = 121;
        const int BulkPipe = 2;
        const uint TimeoutPolicy = 3;
        const byte FromDevice = 0x80;

        readonly SafeFileHandle file;
        readonly IntPtr handle;
        readonly byte input, output;
        readonly byte[] buffer = new byte[512];

        /// <summary>Throws IOException if it's gone, or something else is using it.</summary>
        public WinUsb(string path, int timeoutMs)
        {
            file = Devices.Open(path, Devices.ReadWrite, Devices.Overlapped);
            if (file.IsInvalid || !WinUsb_Initialize(file, out handle))
            {
                int error = Marshal.GetLastWin32Error();
                file.Dispose();
                throw new IOException("Can't open the phone's USB connection (" + error + ").");
            }
            Pipe pipe;
            for (byte i = 0; WinUsb_QueryPipe(handle, 0, i, out pipe); i++)
            {
                if (pipe.Type != BulkPipe) continue;
                if ((pipe.Id & FromDevice) != 0) input = pipe.Id;
                else output = pipe.Id;
                WinUsb_SetPipePolicy(handle, pipe.Id, TimeoutPolicy, 4, ref timeoutMs);
            }
        }

        /// <summary>Returns the next message, or null if none came in time. Throws IOException once the device is gone.</summary>
        public byte[] Read()
        {
            int size;
            if (WinUsb_ReadPipe(handle, input, buffer, buffer.Length, out size, IntPtr.Zero))
            {
                var message = new byte[size];
                Buffer.BlockCopy(buffer, 0, message, 0, size);
                return message;
            }
            ThrowUnlessTimeout();
            return null;
        }

        /// <summary>Returns false if the device didn't take it in time. Throws IOException once the device is gone.</summary>
        public bool Write(byte[] message)
        {
            int size;
            if (WinUsb_WritePipe(handle, output, message, message.Length, out size, IntPtr.Zero)) return true;
            ThrowUnlessTimeout();
            return false;
        }

        /// <summary>Asks the device something, or tells it. Returns false if it doesn't know the request.</summary>
        public bool Control(byte type, byte request, int index, byte[] data)
        {
            int size;
            var setup = new Setup { Type = type, Request = request, Index = (ushort)index, Length = (ushort)data.Length };
            return WinUsb_ControlTransfer(handle, setup, data, data.Length, out size, IntPtr.Zero);
        }

        public void Dispose()
        {
            WinUsb_Free(handle);
            file.Dispose();
        }

        static void ThrowUnlessTimeout()
        {
            int error = Marshal.GetLastWin32Error();
            if (error != TimedOut) throw new IOException("The phone was unplugged (" + error + ").");
        }

        [StructLayout(LayoutKind.Sequential, Pack = 1)]
        struct Setup
        {
            public byte Type, Request;
            public ushort Value, Index, Length;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct Pipe
        {
            public int Type;
            public byte Id;
            public ushort MaxSize;
            public byte Interval;
        }

        [DllImport("winusb.dll", SetLastError = true)] static extern bool WinUsb_Initialize(SafeFileHandle file, out IntPtr handle);
        [DllImport("winusb.dll")] static extern bool WinUsb_Free(IntPtr handle);
        [DllImport("winusb.dll")] static extern bool WinUsb_QueryPipe(IntPtr handle, byte alternate, byte index, out Pipe pipe);
        [DllImport("winusb.dll")]
        static extern bool WinUsb_SetPipePolicy(IntPtr handle, byte pipe, uint policy, int size, ref int value);
        [DllImport("winusb.dll", SetLastError = true)]
        static extern bool WinUsb_ReadPipe(IntPtr handle, byte pipe, byte[] buffer, int size, out int read, IntPtr overlapped);
        [DllImport("winusb.dll", SetLastError = true)]
        static extern bool WinUsb_WritePipe(IntPtr handle, byte pipe, byte[] buffer, int size, out int written, IntPtr overlapped);
        [DllImport("winusb.dll", SetLastError = true)]
        static extern bool WinUsb_ControlTransfer(IntPtr handle, Setup setup, byte[] data, int size, out int done, IntPtr overlapped);
    }
}
