using System;

namespace Padoru
{
    /// <summary>
    /// Decides when to give the focus back. While a phone is being plugged in, a hidden window of Windows Explorer can take
    /// it from a game, which then ignores its controller. Any other change of window is the user's or another app's business.
    /// </summary>
    sealed class FocusKeeper
    {
        public const string Taker = "ApplicationManager_DesktopShellWindow";

        /// <summary>How long after a phone was plugged in the focus can still be lost to it.</summary>
        public const int AfterMs = 3000;

        /// <summary>How much later than that this app can hear of the phone.</summary>
        public const int BeforeMs = 1000;

        readonly Func<long> clock;
        IntPtr before;
        long? plugged, taken;

        /// <param name="clock">Milliseconds since any fixed point.</param>
        public FocusKeeper(Func<long> clock)
        {
            this.clock = clock;
        }

        /// <summary>A phone was plugged in.</summary>
        public void Plugged()
        {
            plugged = clock();
        }

        /// <summary>Another window is in front now.</summary>
        /// <param name="isUser">Whether the user is switching windows with the keyboard.</param>
        public void Front(IntPtr window, string className, bool isUser)
        {
            if (className != Taker)
            {
                before = window;
                taken = null;
            }
            else taken = isUser ? (long?)null : clock();
        }

        /// <summary>
        /// The window to give the focus back to, or zero. Call this after either of the others. Only once for each time
        /// a phone is plugged in, so it can't fight over the focus.
        /// </summary>
        public IntPtr Due()
        {
            if (taken == null || plugged == null) return IntPtr.Zero;
            long wait = taken.Value - plugged.Value;
            if (wait > AfterMs || wait < -BeforeMs) return IntPtr.Zero;
            taken = plugged = null;
            return before;
        }
    }
}
