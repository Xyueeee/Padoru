using System;
using System.Linq;

namespace Padoru
{
    static class UpdateRateTests
    {
        static UpdateRate test;
        static double now;
        static uint number;

        public static void Run(Action<string, object, object> check)
        {
            foreach (int rate in new[] { 30, 125, 250, 1000, 8000 })
            {
                Begin();
                Move(rate, 6000);
                check(rate + " a second, looked at less often than that", true, test.IsDone && Math.Abs(test.PerSecond / rate - 1) < 0.02);
            }
            check("it ends by itself", UpdateRate.Parts, test.Times.Length);

            Begin();
            Look(3000);
            check("a stick at rest counts for nothing", 0, test.Times.Length);
            Move(125, 1000);
            int before = test.Times.Length;
            Look(5000);
            Move(125, 1000);
            check("nor do pauses, and it goes on after them", "True True", (test.Times.Length > before) + " " + test.Times.All(t => Math.Abs(t - 8) < 0.4));

            Begin();
            number = uint.MaxValue - 100;
            Move(1000, 6000);
            check("the number can start over", true, Math.Abs(test.PerSecond / 1000 - 1) < 0.02);

            Begin();
            Move(125, 600);
            test.Look(null, now += 2);
            number = 7;
            Move(125, 600);
            check("nor does losing the controller", true, test.Times.Length >= 2 && test.Times.All(t => Math.Abs(t - 8) < 0.4));
            number = 3;
            Move(125, 600);
            check("or another one at its place", true, test.Times.All(t => Math.Abs(t - 8) < 0.4));

            check("slow", "That's slow", UpdateRate.Advice(15).Split(',')[0]);
            check("usual", "That's fine for most games", UpdateRate.Advice(8).Split('.')[0]);
            check("fast", "That's too short to notice.", UpdateRate.Advice(1));
        }

        static void Begin()
        {
            now = 0;
            number = 5;
            test = new UpdateRate();
        }

        /// <summary>Looks every 2 ms, as Windows does when asked for 1, while the controller sends this many a second.</summary>
        static void Move(int rate, double ms)
        {
            double start = now;
            uint first = number;
            while (now - start < ms) { now += 2; test.Look(number = unchecked(first + (uint)((now - start) * rate / 1000)), now); }
        }

        static void Look(double ms) { for (double end = now + ms; now < end;) test.Look(number, now += 2); }
    }
}
