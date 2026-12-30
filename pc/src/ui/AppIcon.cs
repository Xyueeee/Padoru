using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Reflection;
using System.Runtime.InteropServices;

namespace Padoru
{
    /// <summary>
    /// The logo in the title and in the taskbar, black on light and white on dark. Those two can differ, so each gets its own.
    /// </summary>
    static class AppIcon
    {
        const int SetIcon = 0x80, InTitle = 0, InTaskbar = 1;
        const int TitleSize = 49, TaskbarSize = 11;

        // Windows only borrows them, so they have to stay.
        static readonly Dictionary<string, Icon> loaded = new Dictionary<string, Icon>();

        public static void Show(IntPtr window, bool isTitleLight, bool isTaskbarLight)
        {
            if (window == IntPtr.Zero) return;
            SendMessage(window, SetIcon, (IntPtr)InTitle, Load(isTitleLight, GetSystemMetrics(TitleSize)));
            // The taskbar shows it at three quarters of what Windows calls a large icon.
            SendMessage(window, SetIcon, (IntPtr)InTaskbar, Load(isTaskbarLight, GetSystemMetrics(TaskbarSize) * 3 / 4));
        }

        static IntPtr Load(bool isOnLight, int size)
        {
            string name = isOnLight ? "Black.ico" : "White.ico";
            Icon icon;
            if (!loaded.TryGetValue(name + size, out icon))
            {
                using (Stream file = Assembly.GetExecutingAssembly().GetManifestResourceStream(name)) icon = new Icon(file, size, size);
                loaded.Add(name + size, icon);
            }
            return icon.Handle;
        }

        [DllImport("user32.dll")]
        static extern IntPtr SendMessage(IntPtr window, int message, IntPtr kind, IntPtr icon);

        [DllImport("user32.dll")]
        static extern int GetSystemMetrics(int index);
    }
}
