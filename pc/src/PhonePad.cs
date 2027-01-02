using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Security;
using System.Text;
using Microsoft.Win32;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>One channel of a phone on Bluetooth.</summary>
    interface IPhonePad
    {
        /// <summary>Whether this is the channel that games don't see.</summary>
        bool IsPrivate { get; }

        /// <summary>Said once, instead of asking for input. Null once it's out.</summary>
        byte? Message { get; set; }

        /// <summary>How to vibrate, said once like <see cref="Message"/> but after everything else. A newer one takes its place.</summary>
        byte? Rumble { get; set; }

        /// <summary>Called again and again while <see cref="Read"/> waits, as the phone says little while nobody touches it. May set <see cref="Rumble"/>.</summary>
        Action Meanwhile { set; }

        /// <summary>Called with each byte right before it's said.</summary>
        Action<byte> Said { set; }

        /// <summary>False to leave the phone's own gamepad to games.</summary>
        bool MayClaim { set; }

        /// <summary>What it says for that.</summary>
        byte Claim { set; }

        /// <summary>Waits for the next report. Returns null if the phone went quiet, and throws IOException once it's gone.</summary>
        byte[] Read(int timeoutMs);

        /// <summary>Says this last, if it can.</summary>
        void Tell(byte message);
    }

    /// <summary>
    /// The phone running Padoru, connected over Bluetooth. Uses its private channel and keeps asking it to send input only
    /// there, or games would also get it from the gamepad that Windows sees. The phone app's HidGamepad.kt has the details.
    /// </summary>
    sealed class PhonePad : IPhonePad, IDisposable
    {
        const string ProductName = "Padoru";
        const int ReportSize = 14;
        const byte GamepadReportId = 1, PrivateReportId = 2, LeavesBit = 0x10;
        const int PrivateUsagePage = 0xFF00;
        public const int ClaimMs = 1000;
        const int LastMs = 300;
        // A phone in use repeats itself every 100 ms. When it leaves, Windows says for about as long that it's still there.
        const int FreshMs = 15, QuietMs = 250, LeftMs = 400;

        readonly FileStream stream;
        readonly byte[] buffer = new byte[ReportSize];
        readonly Stopwatch sinceClaim = new Stopwatch(), sinceHeard = new Stopwatch();
        IAsyncResult pending, claim;
        bool isClaimDue = true;
        byte claimed = 1;
        bool isLeaving; // It said so itself, from v1.4 on.

        public bool IsPrivate { get; private set; }

        /// <summary>The phone's Bluetooth address, or null if Windows doesn't say.</summary>
        public string Address { get; private set; }

        /// <summary>Set this to ask the phone to use the private channel. Until then, this only listens.</summary>
        public bool IsPicked;

        /// <summary>
        /// Whether the phone is connected. Nothing is written to one that left: Windows would keep calling it to deliver that,
        /// and refuse it for a minute or more if it calls by itself at the same time.
        /// </summary>
        public Func<bool> IsThere = () => true;

        /// <summary>Whether the phone said that it leaves and then went quiet. In use, it repeats itself more often than this.</summary>
        public bool HasLeft { get { return isLeaving && sinceHeard.ElapsedMilliseconds >= LeftMs; } }

        public byte? Message { get; set; }

        public byte? Rumble { get; set; }

        public Action Meanwhile { private get; set; }

        public Action<byte> Said { private get; set; }

        public bool MayClaim { private get; set; }

        public byte Claim
        {
            private get { return claimed; }
            set
            {
                if (claimed != value) isClaimDue = true;
                claimed = value;
            }
        }

        public PhonePad(SafeFileHandle handle, bool isPrivate)
        {
            IsPrivate = isPrivate;
            MayClaim = true;
            Meanwhile = delegate { };
            Said = delegate { };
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
            string address;
            if (!IsPhone(path, out isPrivate, out address)) return null;
            SafeFileHandle handle = Devices.Open(path, isPrivate ? Devices.ReadWrite : Devices.Read, Devices.Overlapped);
            return handle.IsInvalid ? null : new PhonePad(handle, isPrivate) { Address = address, IsThere = () => IsConnected(address) };
        }

        /// <summary>The Bluetooth address of the phone on this path, or null if it isn't one running Padoru or Windows doesn't say.</summary>
        public static string AddressOf(string path)
        {
            bool isPrivate;
            string address;
            return IsPhone(path, out isPrivate, out address) ? address : null;
        }

        static bool IsPhone(string path, out bool isPrivate, out string address)
        {
            isPrivate = false;
            address = null;
            // Every phone model has its own hardware id, so go by the name Padoru gives itself.
            // Asking for no access avoids disturbing keyboards and mice while looking.
            using (SafeFileHandle query = Devices.Open(path, 0, 0))
            {
                var name = new StringBuilder(127);
                if (query.IsInvalid || !HidD_GetProductString(query, name, name.Capacity * 2)) return false;
                if (name.ToString() != ProductName) return false;
                isPrivate = UsagePage(query) == PrivateUsagePage;
                var serial = new StringBuilder(127);
                if (HidD_GetSerialNumberString(query, serial, serial.Capacity * 2) && IsAddress(serial.ToString())) address = serial.ToString().ToLowerInvariant();
                return true;
            }
        }

        /// <summary>Also true if Windows can't tell. Only asks Windows, not the phone, and takes about 1 ms.</summary>
        public static bool IsConnected(string address)
        {
            if (address == null) return true;
            var phone = new BluetoothDevice { Size = Marshal.SizeOf(typeof(BluetoothDevice)), Address = Convert.ToUInt64(address, 16) };
            return BluetoothGetDeviceInfo(IntPtr.Zero, ref phone) != 0 || phone.IsConnected;
        }

        public static bool IsAddress(string text)
        {
            return text.Length == 12 && text.All(Uri.IsHexDigit) && text.Any(c => c != '0');
        }

        /// <summary>What Windows calls the phone with this address, or null.</summary>
        public static string NameOf(string address)
        {
            if (address == null) return null;
            try
            {
                using (RegistryKey key = Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Services\BTHPORT\Parameters\Devices\" + address))
                {
                    var name = key == null ? null : key.GetValue("Name") as byte[];
                    string text = name == null ? "" : Encoding.UTF8.GetString(name).TrimEnd('\0').Trim();
                    return text == "" ? null : text;
                }
            }
            catch (SecurityException) { return null; }
            catch (UnauthorizedAccessException) { return null; }
            catch (IOException) { return null; } // Just being removed.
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
            bool maySay = MaySay();
            if (maySay && Message != null)
            {
                if (Say(Message.Value))
                {
                    Message = null;
                    isClaimDue = true;
                }
            }
            else if (maySay && MayClaim && (isClaimDue || sinceClaim.ElapsedMilliseconds >= ClaimMs)) isClaimDue = !Say(Claim);
            else SayRumble();
            if (pending == null) pending = stream.BeginRead(buffer, 0, buffer.Length, null, null);
            Stopwatch waited = Stopwatch.StartNew();
            while (!pending.AsyncWaitHandle.WaitOne((int)Math.Max(0, Math.Min(Teller.LookMs, timeoutMs - waited.ElapsedMilliseconds))))
            {
                if (waited.ElapsedMilliseconds >= timeoutMs) return null;
                Meanwhile();
                SayRumble();
            }
            IAsyncResult done = pending;
            pending = null;
            if (stream.EndRead(done) == 0) throw new IOException("The phone disconnected.");
            sinceHeard.Restart();
            var report = (byte[])buffer.Clone();
            if (IsPrivate && ModeSync.IdentityOf(report) == null) isLeaving = (report[3] & LeavesBit) != 0; // Its id is in the same place.
            if (IsPrivate && report[0] == PrivateReportId) report[0] = GamepadReportId; // They only differ in that.
            return report;
        }

        /// <summary>Not while it could be leaving. See <see cref="IsThere"/>.</summary>
        bool MaySay()
        {
            long quietMs = sinceHeard.ElapsedMilliseconds;
            return IsPrivate && IsPicked && (!sinceHeard.IsRunning || quietMs <= FreshMs || quietMs >= QuietMs);
        }

        /// <summary>Claims go on as if it weren't there.</summary>
        void SayRumble()
        {
            if (Rumble != null && MaySay() && Write(Rumble.Value)) Rumble = null;
        }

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

        bool Say(byte message)
        {
            sinceClaim.Restart();
            return Write(message);
        }

        /// <summary>Returns false if the last one is still on its way, or the phone left.</summary>
        bool Write(byte message)
        {
            if (claim != null)
            {
                if (!claim.IsCompleted) return false;
                IAsyncResult done = claim;
                claim = null; // First, as it can only be ended once, even if this or the next one fails.
                stream.EndWrite(done);
            }
            if (isLeaving || !IsThere()) return false;
            Said(message);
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

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct BluetoothDevice
        {
            public int Size;
            public ulong Address;
            public uint Class;
            [MarshalAs(UnmanagedType.Bool)] public bool IsConnected, IsRemembered, IsAuthenticated;
            public long LastSeen1, LastSeen2, LastUsed1, LastUsed2;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 248)] public string Name;
        }

        [DllImport("bthprops.cpl", CharSet = CharSet.Unicode)] static extern int BluetoothGetDeviceInfo(IntPtr radio, ref BluetoothDevice device);
        [DllImport("hid.dll")] static extern void HidD_GetHidGuid(out Guid guid);
        [DllImport("hid.dll")] static extern bool HidD_GetPreparsedData(SafeFileHandle device, out IntPtr data);
        [DllImport("hid.dll")] static extern bool HidD_FreePreparsedData(IntPtr data);
        [DllImport("hid.dll")] static extern int HidP_GetCaps(IntPtr data, out Capabilities found);
        [DllImport("hid.dll", CharSet = CharSet.Unicode)]
        static extern bool HidD_GetProductString(SafeFileHandle device, StringBuilder name, int bytes);
        [DllImport("hid.dll", CharSet = CharSet.Unicode)]
        static extern bool HidD_GetSerialNumberString(SafeFileHandle device, StringBuilder serial, int bytes);
    }
}
