using System;
using System.Collections.Generic;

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
