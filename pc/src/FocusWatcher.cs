using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using System.Windows.Forms;

namespace Padoru
{
    /// <summary>
    /// Gives the focus back to the game if plugging in a phone took it. See <see cref="FocusKeeper"/>. Only for the thread of
    /// the app's window.
    /// </summary>
    sealed class FocusWatcher : NativeWindow, IDisposable
    {
        const int DeviceChange = 0x219, Arrived = 0x8000, ForegroundEvent = 3, Restore = 9;
        const int AltKey = 0x12, LeftWindowsKey = 0x5B, RightWindowsKey = 0x5C, KeyUp = 2;
        const byte UnassignedKey = 0xE8;
        static readonly Guid AnyUsb = new Guid("A5DCBF10-6530-11D2-901F-00C04FB951ED");

        readonly FocusKeeper keeper;
        readonly WindowEvent onFront; // Windows calls it, so it must not be collected.
        readonly IntPtr events, devices;

        public FocusWatcher()
        {
            Stopwatch clock = Stopwatch.StartNew();
            keeper = new FocusKeeper(() => clock.ElapsedMilliseconds);
            onFront = (hook, kind, window, item, child, thread, time) => Front(window);
            Front(GetForegroundWindow());
            CreateHandle(new CreateParams());
            var filter = new DeviceInterface { Size = Marshal.SizeOf(typeof(DeviceInterface)), Type = 5, Class = AnyUsb };
            devices = RegisterDeviceNotification(Handle, ref filter, 0);
            events = SetWinEventHook(ForegroundEvent, ForegroundEvent, IntPtr.Zero, onFront, 0, 0, 0);
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == DeviceChange && (int)m.WParam == Arrived && m.LParam != IntPtr.Zero && Marshal.ReadInt32(m.LParam, 4) == 5)
            {
                // The path follows the fixed part: three numbers and the kind of device.
                if (UsbSetup.IsPhone(Marshal.PtrToStringUni(m.LParam + 28))) keeper.Plugged();
                GiveBack();
            }
            base.WndProc(ref m);
        }

        void Front(IntPtr window)
        {
            keeper.Front(window, ClassOf(window), IsDown(AltKey) || IsDown(LeftWindowsKey) || IsDown(RightWindowsKey));
            GiveBack();
        }

        void GiveBack()
        {
            IntPtr window = keeper.Due();
            if (window == IntPtr.Zero || !IsWindow(window)) return;
            if (ClassOf(GetForegroundWindow()) != FocusKeeper.Taker) return; // The user moved on meanwhile.
            // Windows only lets the app do this that had the last input. This key does nothing, and goes to the hidden window.
            keybd_event(UnassignedKey, 0, 0, IntPtr.Zero);
            keybd_event(UnassignedKey, 0, KeyUp, IntPtr.Zero);
            if (IsIconic(window)) ShowWindow(window, Restore); // Some fullscreen games minimize themselves without the focus.
            Log.Write(SetForegroundWindow(window) ? "Plugging in the phone took the focus from another window, so it got it back."
                : "Plugging in the phone took the focus from another window. Windows didn't allow giving it back.");
        }

        static string ClassOf(IntPtr window)
        {
            var name = new StringBuilder(100);
            GetClassName(window, name, name.Capacity);
            return name.ToString();
        }

        static bool IsDown(int key)
        {
            return GetAsyncKeyState(key) < 0;
        }

        public void Dispose()
        {
            UnhookWinEvent(events);
            UnregisterDeviceNotification(devices);
            DestroyHandle();
        }

        [StructLayout(LayoutKind.Sequential)]
        struct DeviceInterface
        {
            public int Size, Type, Reserved;
            public Guid Class;
            public int Name; // Empty.
        }

        delegate void WindowEvent(IntPtr hook, uint kind, IntPtr window, int item, int child, uint thread, uint time);

        [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] static extern bool SetForegroundWindow(IntPtr window);
        [DllImport("user32.dll")] static extern bool IsWindow(IntPtr window);
        [DllImport("user32.dll")] static extern bool IsIconic(IntPtr window);
        [DllImport("user32.dll")] static extern bool ShowWindow(IntPtr window, int how);
        [DllImport("user32.dll")] static extern short GetAsyncKeyState(int key);
        [DllImport("user32.dll")] static extern void keybd_event(byte key, byte scan, int flags, IntPtr extra);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] static extern int GetClassName(IntPtr window, StringBuilder name, int size);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        static extern IntPtr RegisterDeviceNotification(IntPtr window, ref DeviceInterface filter, int flags);
        [DllImport("user32.dll")] static extern bool UnregisterDeviceNotification(IntPtr notification);
        [DllImport("user32.dll")]
        static extern IntPtr SetWinEventHook(uint first, uint last, IntPtr module, WindowEvent handler, uint process, uint thread, uint flags);
        [DllImport("user32.dll")] static extern bool UnhookWinEvent(IntPtr hook);
    }
}
