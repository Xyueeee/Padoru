using System.Runtime.InteropServices;

namespace Padoru
{
    /// <summary>Otherwise Windows only looks at the time every 16 ms. That costs a little power, so only while it's needed.</summary>
    static class Precision
    {
        public static void Begin() { timeBeginPeriod(1); }

        /// <summary>Call this as often as <see cref="Begin"/>.</summary>
        public static void End() { timeEndPeriod(1); }

        [DllImport("winmm.dll")]
        static extern int timeBeginPeriod(int ms);
        [DllImport("winmm.dll")]
        static extern int timeEndPeriod(int ms);
    }
}
