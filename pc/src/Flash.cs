using System;

namespace Padoru
{
    /// <summary>Decides whether one button is lit in the tester, so that each press is long enough to see and apart from the next.</summary>
    sealed class Flash
    {
        const int LitMs = 50, DarkMs = 30; // At least.

        bool isLit, wasDown;
        int waiting; // Presses that weren't shown yet.
        long since = long.MinValue / 2; // When it last changed.

        /// <summary>Call this for every picture. Returns whether it's lit.</summary>
        /// <param name="presses">How often it was pressed since the last call.</param>
        public bool Update(bool isDown, int presses, long now)
        {
            if (isDown && !wasDown && presses == 0) presses = 1; // Held already, or nobody counts.
            wasDown = isDown;
            waiting = Math.Min(waiting + presses, isLit ? 1 : 2); // Or it would go on after fast ones.
            if (isLit ? now - since >= LitMs && (!isDown || waiting > 0) : now - since >= DarkMs && waiting > 0)
            {
                isLit = !isLit;
                since = now;
                if (isLit) waiting--;
            }
            return isLit;
        }
    }

    /// <summary>Turns what games see into what the tester shows. Only quick presses look different.</summary>
    sealed class Flashes
    {
        readonly Flash[] all = new Flash[Presses.Count];
        readonly bool[] isTactile = new bool[2]; // Whether that trigger is only pressed or not, until it shows a value in between.

        public Flashes()
        {
            for (int i = 0; i < all.Length; i++) all[i] = new Flash();
        }

        /// <param name="presses">See <see cref="Presses"/>. Null if nobody counted them.</param>
        public byte[] Show(byte[] state, int[] presses, long now)
        {
            var shown = (byte[])state.Clone();
            int buttons = 0;
            for (int i = 0; i < Presses.LeftTrigger; i++)
                if (all[i].Update((XboxReport.ButtonsOf(state) & 1 << i) != 0, presses == null ? 0 : presses[i], now)) buttons |= 1 << i;
            BitConverter.GetBytes((ushort)buttons).CopyTo(shown, 0);
            for (int i = 0; i < 2; i++)
            {
                int count = presses == null ? 0 : presses[Presses.LeftTrigger + i], value = state[2 + i];
                if (count > 0) isTactile[i] = true;
                if (value > 0 && value < 255) isTactile[i] = false;
                bool isLit = all[Presses.LeftTrigger + i].Update(isTactile[i] && value == 255, count, now);
                if (isTactile[i]) shown[2 + i] = (byte)(isLit ? 255 : 0);
            }
            return shown;
        }
    }

    /// <summary>Counts presses: the buttons by their bit in an Xbox report, then triggers that go all the way down at once.</summary>
    static class Presses
    {
        public const int LeftTrigger = 16, Count = 18;

        public static void Add(int[] presses, byte[] before, byte[] state)
        {
            int pressed = XboxReport.ButtonsOf(state) & ~XboxReport.ButtonsOf(before);
            for (int i = 0; i < LeftTrigger; i++) if ((pressed & 1 << i) != 0) presses[i]++;
            for (int i = 0; i < 2; i++) if (before[2 + i] == 0 && state[2 + i] == 255) presses[LeftTrigger + i]++;
        }
    }
}
