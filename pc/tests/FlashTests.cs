using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    static class FlashTests
    {
        const int A = 12; // Its bit in an Xbox report.

        public static void Run(Action<string, object, object> check)
        {
            check("a 60 ms tap is lit as long as it takes", "60", Lit(Taps(1, 60, 0), 1));
            check("a 5 ms tap is lit long enough to see", "50", Lit(Taps(1, 5, 0), 1));
            check("a held button stays lit", "1000", Lit(Taps(1, 1000, 0), 1));
            check("5 taps with 80 ms between are 5 flashes", "60 60 60 60 60", Lit(Taps(5, 60, 80), 1));
            check("a tap that's over between two pictures is still shown", "64", Lit(new[] { new[] { 101, 106 } }, 16));

            // Whatever part of a picture they start at.
            foreach (int picture in new[] { 4, 7, 8, 16, 17 })
                for (int late = 0; late < picture; late++)
                {
                    int[][] taps = Taps(5, 60, 80).Select(t => new[] { t[0] + late, t[1] + late }).ToArray();
                    string name = " with a picture every " + picture + " ms, " + late + " ms late";
                    check("5 flashes" + name, 5, Changes(taps, picture).Count / 2);
                    check("60 ms look like 50 to 80" + name, true, Lengths(taps, picture, true).All(ms => ms >= 50 && ms <= 80));
                    foreach (int[] turbo in new[] { new[] { 50, 50 }, new[] { 33, 33 } })
                    {
                        int[] gaps = Lengths(Taps(30, turbo[0], turbo[1]).Select(t => new[] { t[0] + late, t[1] + late }).ToArray(), picture, false);
                        check("turbo with " + turbo[0] + " ms goes dark each time" + name, true, gaps.Length > 20 && gaps.All(ms => ms >= 30));
                    }
                }

            var flash = new Flash();
            flash.Update(false, 0, 0);
            check("two presses in one picture are two flashes", "True False True False",
                string.Join(" ", new[] { flash.Update(false, 2, 100), flash.Update(false, 0, 150), flash.Update(false, 0, 180), flash.Update(false, 0, 230) }));
            flash = new Flash();
            flash.Update(false, 50, 100);
            check("many at once don't go on for long", false, Enumerable.Range(0, 100).Select(i => flash.Update(false, 0, 100 + i * 10)).Skip(20).Any(l => l));
            flash = new Flash();
            check("held already when the tester opens", true, flash.Update(true, 0, 100));

            Reports(check);
            Counting(check);
        }

        static void Reports(Action<string, object, object> check)
        {
            var flashes = new Flashes();
            flashes.Show(XboxReport.Neutral, new int[Presses.Count], 0);
            var presses = new int[Presses.Count];
            presses[A] = 1;
            byte[] shown = flashes.Show(XboxReport.Neutral, presses, 100);
            check("a tap that's over is shown as pressed", "A", XboxReport.Pressed(shown));
            check("without changing what games see", "", XboxReport.Pressed(XboxReport.Neutral));
            check("and only that long", "", XboxReport.Pressed(flashes.Show(XboxReport.Neutral, new int[Presses.Count], 150)));

            presses = new int[Presses.Count];
            presses[Presses.LeftTrigger] = 1;
            check("a tactile trigger flashes too", "LT", XboxReport.Pressed(flashes.Show(XboxReport.Neutral, presses, 1000)));
            check("and goes dark", "", XboxReport.Pressed(flashes.Show(XboxReport.Neutral, new int[Presses.Count], 1050)));
            presses[Presses.LeftTrigger] = 1;
            flashes.Show(Pulled(255), presses, 2000);
            check("also if it's pressed again before the next picture", 0, (int)flashes.Show(Pulled(255), presses, 2060)[2]);
            check("then it's shown again", 255, (int)flashes.Show(Pulled(255), new int[Presses.Count], 2090)[2]);

            flashes = new Flashes();
            var none = new int[Presses.Count];
            string values = string.Join(" ", new[] { 40, 200, 255, 254, 90, 0 }.Select((v, i) => (int)flashes.Show(Pulled(v), none, 3000 + i * 8)[2]));
            check("a trigger with values shows each at once", "40 200 255 254 90 0", values);
            check("a real controller is shown as it is", "A, LT", XboxReport.Pressed(flashes.Show(With(0x1000, 80), null, 4000)));
        }

        static void Counting(Action<string, object, object> check)
        {
            check("a held button is one press, however often it's repeated", 1, Counted(With(0x1000, 0), With(0x1000, 0), With(0x1000, 0))[A]);
            check("pressed twice", 2, Counted(With(0x1000, 0), With(0, 0), With(0x1000, 0))[A]);
            check("another button changes nothing", "1 1", string.Join(" ", new[] { Counted(With(0x1000, 0), With(0x3000, 0)) }.Select(p => p[A] + " " + p[13])));
            check("the D-pad counts too", 1, Counted(With(1, 0), With(1, 0))[0]);
            check("a trigger that's all the way down at once is a press", 1, Counted(With(0, 255), With(0, 255))[Presses.LeftTrigger]);
            check("one that's pulled isn't", 0, Counted(With(0, 100), With(0, 255), With(0, 0))[Presses.LeftTrigger]);
        }

        static int[] Counted(params byte[][] reports)
        {
            var presses = new int[Presses.Count];
            byte[] before = XboxReport.Neutral;
            foreach (byte[] report in reports)
            {
                Presses.Add(presses, before, report);
                before = report;
            }
            return presses;
        }

        static byte[] Pulled(int left) { return With(0, left); }

        static byte[] With(int buttons, int left)
        {
            var report = (byte[])XboxReport.Neutral.Clone();
            BitConverter.GetBytes((ushort)buttons).CopyTo(report, 0);
            report[2] = (byte)left;
            return report;
        }

        /// <summary>From 100 ms on, as pairs of down and up.</summary>
        static int[][] Taps(int count, int on, int off) { return Enumerable.Range(0, count).Select(i => new[] { 100 + i * (on + off), 100 + i * (on + off) + on }).ToArray(); }

        static string Lit(int[][] taps, int picture) { return string.Join(" ", Lengths(taps, picture, true)); }

        /// <summary>How long each flash is, or each gap between two.</summary>
        static int[] Lengths(int[][] taps, int picture, bool isLit)
        {
            List<int> changes = Changes(taps, picture);
            return Enumerable.Range(0, Math.Max(0, changes.Count - 1)).Where(i => i % 2 == (isLit ? 0 : 1)).Select(i => changes[i + 1] - changes[i]).ToArray();
        }

        /// <summary>When the button changes on the screen.</summary>
        static List<int> Changes(int[][] taps, int picture)
        {
            var flash = new Flash();
            var changes = new List<int>();
            bool was = false;
            for (int now = 0; now < taps.Last()[1] + 1000; now += picture)
            {
                bool isLit = flash.Update(taps.Any(t => now >= t[0] && now < t[1]), taps.Count(t => t[0] > now - picture && t[0] <= now), now);
                if (isLit != was) changes.Add(now);
                was = isLit;
            }
            return changes;
        }
    }
}
