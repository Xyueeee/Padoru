using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>
    /// The controllers that take one of the 4 places of XInput, which most games use: real ones, Padoru's and other apps' virtual
    /// ones. Only looks at them. Controllers that work another way, such as most PlayStation ones, take no place.
    /// </summary>
    static class Controllers
    {
        static readonly Guid Kind = new Guid("EC87F1E3-C13B-4100-B5F7-8B84D54260CB"); // What XInput looks for.
        const uint ReadLight = 0x8000E008;
        const int LightSize = 3;

        /// <summary>How long Windows may take to remove one. After that, another app has the number.</summary>
        const int GoneMs = 3000;

        /// <summary>The numbers of the virtual controllers that this app made, and when they were unplugged, or null.</summary>
        static readonly Dictionary<int, long?> ours = new Dictionary<int, long?>();
        static readonly Stopwatch sinceStart = Stopwatch.StartNew();

        /// <summary>Milliseconds since any fixed point.</summary>
        public static Func<long> Clock = () => sinceStart.ElapsedMilliseconds;

        public static void SetOurs(int serial, bool isPluggedIn)
        {
            lock (ours) ours[serial] = isPluggedIn ? (long?)null : Clock();
        }

        /// <summary>Paths of all controllers that aren't from this app.</summary>
        public static List<string> Others()
        {
            return WithoutOurs(Devices.Paths(Kind));
        }

        public static List<string> WithoutOurs(List<string> paths)
        {
            lock (ours)
            {
                // Windows takes a moment to remove one. Until then, it would look like another app's.
                foreach (int gone in ours.Keys.Where(o => ours[o] != null && (Clock() - ours[o] >= GoneMs || paths.All(p => SerialOf(p) != o))).ToList()) ours.Remove(gone);
                return paths.Where(p => !ours.ContainsKey(SerialOf(p))).ToList();
            }
        }

        /// <summary>The number of a virtual controller, or 0 if it's a real one.</summary>
        public static int SerialOf(string path)
        {
            Match match = Regex.Match(path, @"#vid_045e&pid_028e#(\d\d)#", RegexOptions.IgnoreCase);
            return match.Success ? int.Parse(match.Groups[1].Value) : 0;
        }

        /// <summary>The player number that a controller's light shows, which blinks at first. 0 if it has none.</summary>
        public static int PlaceOf(byte light)
        {
            return light >= 2 && light <= 9 ? (light - 2) % 4 + 1 : 0;
        }

        /// <summary>The player number of a virtual controller of ours. Null if Windows doesn't say.</summary>
        public static int? PlaceOf(int serial)
        {
            string path = Devices.Paths(Kind).FirstOrDefault(p => SerialOf(p) == serial);
            return path == null ? null : PlaceOf(path);
        }

        public static int? PlaceOf(string path)
        {
            using (SafeFileHandle controller = Devices.Open(path, Devices.ReadWrite, 0))
            {
                var light = new byte[LightSize];
                int returned;
                if (controller.IsInvalid || !DeviceIoControl(controller, ReadLight, new byte[] { 1, 1, 0 }, LightSize, light, LightSize, out returned, IntPtr.Zero)) return null;
                return PlaceOf(light[2]);
            }
        }

        /// <summary>What games see of the controller at this place, as in <see cref="XboxReport"/>. Null if there's none.</summary>
        public static byte[] Look(int place)
        {
            var state = new byte[PacketSize + XboxReport.Size];
            return XInputGetStateEx(place - 1, state) == 0 ? state.Skip(PacketSize).ToArray() : null;
        }

        /// <summary>How many times the controller at this place has sent something new, which starts over at some point. Null if there's none.</summary>
        public static uint? UpdatesOf(int place)
        {
            var state = new byte[PacketSize + XboxReport.Size];
            return XInputGetStateEx(place - 1, state) == 0 ? BitConverter.ToUInt32(state, 0) : (uint?)null;
        }

        /// <summary>Runs the motors of the controller at this place, as a game does. Does nothing if there's none.</summary>
        public static void Rumble(int place, Motors motors)
        {
            var speeds = new Speeds { Large = (ushort)(motors.Large * 257), Small = (ushort)(motors.Small * 257) }; // 255 becomes 65535.
            XInputSetState(place - 1, ref speeds);
        }

        /// <summary>What a controller calls itself.</summary>
        public static string NameOf(string path)
        {
            var device = new Key { Group = new Guid("78c34fc8-104a-4aca-9ea4-524d52996e57"), Id = 256 }; // DEVPKEY_Device_InstanceId
            var name = new Key { Group = new Guid("540b947e-8b40-45bc-a8a2-6a0b894cbda2"), Id = 4 }; // DEVPKEY_Device_BusReportedDeviceDesc
            int type, node, size = MaxText * 2;
            var text = new StringBuilder(MaxText);
            if (CM_Get_Device_Interface_PropertyW(path, ref device, out type, text, ref size, 0) != 0 || CM_Locate_DevNodeW(out node, text.ToString(), 0) != 0) return "Controller";
            size = MaxText * 2;
            return CM_Get_DevNode_PropertyW(node, ref name, out type, text, ref size, 0) == 0 && text.Length > 0 ? text.ToString() : "Controller";
        }

        const int MaxText = 500, PacketSize = 4; // Every state starts with the number of the packet.

        [StructLayout(LayoutKind.Sequential)]
        struct Key
        {
            public Guid Group;
            public int Id;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct Speeds
        {
            public ushort Large, Small;
        }

        [DllImport("xinput1_4.dll")]
        static extern int XInputSetState(int place, ref Speeds speeds);
        // Like the documented XInputGetState, which leaves out the Home button. It has no name, but games have relied on it for years.
        [DllImport("xinput1_4.dll", EntryPoint = "#100")]
        static extern int XInputGetStateEx(int place, byte[] state);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool DeviceIoControl(SafeFileHandle device, uint code, byte[] input, int inputSize, byte[] output,
            int outputSize, out int returned, IntPtr overlapped);
        [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode)]
        static extern int CM_Get_Device_Interface_PropertyW(string path, ref Key key, out int type, StringBuilder value, ref int size, int flags);
        [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode)]
        static extern int CM_Get_DevNode_PropertyW(int node, ref Key key, out int type, StringBuilder value, ref int size, int flags);
        [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode)]
        static extern int CM_Locate_DevNodeW(out int node, string id, int flags);
    }
}
