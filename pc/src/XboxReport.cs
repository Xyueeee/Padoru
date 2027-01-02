using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>Converts the phone's gamepad report into an Xbox 360 one.</summary>
    static class XboxReport
    {
        const int PhoneReportId = 1;
        const int PhoneReportSize = 14;

        // Xbox button bits, in the order of the phone app's Button enum.
        static readonly int[] Buttons =
        {
            0x1000, 0x2000, 0x4000, 0x8000, // A B X Y
            0x0100, 0x0200, // LB RB
            0x0020, 0x0010, // Back Start
            0x0040, 0x0080, // L3 R3
            0x0400, // Guide
        };

        static readonly string[] ButtonNames = { "A", "B", "X", "Y", "LB", "RB", "Back", "Start", "L3", "R3", "Guide" };
        static readonly string[] HatNames = { "D-pad up", "D-pad down", "D-pad left", "D-pad right" }; // In bit order.

        const int Up = 1, Down = 2, Left = 4, Right = 8;

        // Clockwise from up. Any other value is released.
        static readonly int[] Hat = { Up, Up | Right, Right, Down | Right, Down, Down | Left, Left, Up | Left };

        public const int Size = 12;
        public static readonly byte[] Neutral = new byte[Size];

        /// <summary>Returns null if this isn't one of Padoru's reports.</summary>
        public static byte[] FromPhone(byte[] report)
        {
            if (report.Length < PhoneReportSize || report[0] != PhoneReportId) return null;

            int pressed = report[1] | report[2] << 8;
            int buttons = 0;
            for (int i = 0; i < Buttons.Length; i++)
                if ((pressed & 1 << i) != 0) buttons |= Buttons[i];
            int hat = report[3] & 0x0F;
            if (hat < Hat.Length) buttons |= Hat[hat];

            var xbox = new byte[Size];
            Put(xbox, 0, buttons);
            xbox[2] = report[12];
            xbox[3] = report[13];
            Put(xbox, 4, Axis(report, 4));
            Put(xbox, 6, -Axis(report, 6)); // The phone's sticks count down as positive, Xbox counts up.
            Put(xbox, 8, Axis(report, 8));
            Put(xbox, 10, -Axis(report, 10));
            return xbox;
        }

        /// <summary>Names everything that's in use in an Xbox report, or returns "" if nothing is.</summary>
        public static string Pressed(byte[] xbox)
        {
            var names = new List<string>();
            int buttons = BitConverter.ToUInt16(xbox, 0);
            for (int i = 0; i < Buttons.Length; i++)
                if ((buttons & Buttons[i]) != 0) names.Add(ButtonNames[i]);
            for (int i = 0; i < HatNames.Length; i++)
                if ((buttons & 1 << i) != 0) names.Add(HatNames[i]);
            if (xbox[2] != 0) names.Add("LT");
            if (xbox[3] != 0) names.Add("RT");
            if (BitConverter.ToInt32(xbox, 4) != 0) names.Add("Left stick");
            if (BitConverter.ToInt32(xbox, 8) != 0) names.Add("Right stick");
            return string.Join(", ", names);
        }

        /// <summary>All buttons, as <see cref="MaskOf"/> takes them.</summary>
        public static IEnumerable<string> Names { get { return ButtonNames.Concat(HatNames); } }

        public static bool IsPressed(byte[] xbox, string name) { return (ButtonsOf(xbox) & MaskOf(name)) != 0; }

        public static int ButtonsOf(byte[] xbox) { return BitConverter.ToUInt16(xbox, 0); }

        /// <summary>Whether anything is pressed or moved. Worn sticks never rest quite in the middle.</summary>
        public static bool IsUsed(byte[] xbox)
        {
            const int stick = 8000, trigger = 30;
            return ButtonsOf(xbox) != 0 || xbox[2] > trigger || xbox[3] > trigger || new[] { 4, 6, 8, 10 }.Any(at => Math.Abs((int)BitConverter.ToInt16(xbox, at)) > stick);
        }

        /// <summary>Whether a button or trigger is pressed now that wasn't before. Sticks don't count.</summary>
        public static bool IsPress(byte[] before, byte[] now)
        {
            return (ButtonsOf(now) & ~ButtonsOf(before)) != 0 || new[] { 2, 3 }.Any(at => before[at] == 0 && now[at] != 0);
        }

        public static int MaskOf(string name)
        {
            int button = Array.IndexOf(ButtonNames, name);
            return button >= 0 ? Buttons[button] : 1 << Array.IndexOf(HatNames, name);
        }

        /// <summary>
        /// How far something is pressed, from 0 to 1. Buttons only know both ends. Sticks go from -1 to 1, by the names LX, LY, RX
        /// and RY.
        /// </summary>
        public static double Level(byte[] xbox, string name)
        {
            int trigger = Array.IndexOf(new[] { "LT", "RT" }, name), axis = Array.IndexOf(new[] { "LX", "LY", "RX", "RY" }, name);
            return trigger >= 0 ? xbox[2 + trigger] / 255.0 : axis >= 0 ? BitConverter.ToInt16(xbox, 4 + 2 * axis) / 32767.0 : IsPressed(xbox, name) ? 1 : 0;
        }

        /// <summary>In percent.</summary>
        public static int Trigger(byte[] xbox, bool isRight) { return (int)Math.Round(xbox[isRight ? 3 : 2] / 2.55); }

        /// <summary>To the right and up, each from -100 to 100.</summary>
        public static int[] Stick(byte[] xbox, bool isRight)
        {
            return new[] { 0, 2 }.Select(i => (int)Math.Round(BitConverter.ToInt16(xbox, (isRight ? 8 : 4) + i) / 327.67)).ToArray();
        }

        static int Axis(byte[] report, int offset)
        {
            // The phone never sends -32768, but negating it would overflow.
            int value = (short)(report[offset] | report[offset + 1] << 8);
            return value < -32767 ? -32767 : value;
        }

        static void Put(byte[] target, int offset, int value)
        {
            target[offset] = (byte)value;
            target[offset + 1] = (byte)(value >> 8);
        }
    }
}
