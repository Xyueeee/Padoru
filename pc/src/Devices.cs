using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>Finds and opens Windows devices.</summary>
    static class Devices
    {
        public const uint Read = 0x80000000, Write = 0x40000000, ReadWrite = 0xC0000000, Overlapped = 0x40000000;

        /// <summary>Paths of every connected device of the given kind.</summary>
        public static List<string> Paths(Guid kind)
        {
            var paths = new List<string>();
            IntPtr devices = SetupDiGetClassDevs(ref kind, null, IntPtr.Zero, PresentInterfaces);
            if (devices == new IntPtr(-1)) return paths;
            var item = new InterfaceData { Size = Marshal.SizeOf(typeof(InterfaceData)) };
            for (int i = 0; SetupDiEnumDeviceInterfaces(devices, IntPtr.Zero, ref kind, i, ref item); i++)
            {
                // 8 is the size of the fixed part of this structure on 64-bit Windows.
                var detail = new InterfaceDetail { Size = 8 };
                if (SetupDiGetDeviceInterfaceDetail(devices, ref item, ref detail, Marshal.SizeOf(detail), IntPtr.Zero, IntPtr.Zero))
                    paths.Add(detail.Path);
            }
            SetupDiDestroyDeviceInfoList(devices);
            return paths;
        }

        public static SafeFileHandle Open(string path, uint access, uint flags)
        {
            const uint shareReadWrite = 3, openExisting = 3;
            return CreateFile(path, access, shareReadWrite, IntPtr.Zero, openExisting, flags, IntPtr.Zero);
        }

        const int PresentInterfaces = 0x12;

        [StructLayout(LayoutKind.Sequential)]
        struct InterfaceData
        {
            public int Size;
            public Guid Class;
            public int Flags;
            public IntPtr Reserved;
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct InterfaceDetail
        {
            public int Size;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 512)] public string Path;
        }

        [DllImport("setupapi.dll", CharSet = CharSet.Unicode)]
        static extern IntPtr SetupDiGetClassDevs(ref Guid kind, string enumerator, IntPtr window, int flags);
        [DllImport("setupapi.dll")]
        static extern bool SetupDiEnumDeviceInterfaces(IntPtr devices, IntPtr info, ref Guid kind, int index, ref InterfaceData item);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode)]
        static extern bool SetupDiGetDeviceInterfaceDetail(IntPtr devices, ref InterfaceData item, ref InterfaceDetail detail,
            int size, IntPtr required, IntPtr info);
        [DllImport("setupapi.dll")] static extern bool SetupDiDestroyDeviceInfoList(IntPtr devices);
        [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern SafeFileHandle CreateFile(string path, uint access, uint share, IntPtr security, uint disposition,
            uint flags, IntPtr template);
    }
}
