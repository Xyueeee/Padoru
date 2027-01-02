using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading;

namespace Padoru
{
    static class RumbleTestTests
    {
        public static void Run(Action<string, object, object> check)
        {
            Func<RumbleKind, int, string> at = (kind, ms) => Text(RumbleTest.At(kind, ms));
            check("heavy is only the large motor", "255/0", at(RumbleKind.Heavy, 0));
            check("light is only the small one", "0/255", at(RumbleKind.Light, 999));
            check("both", "255/255", at(RumbleKind.Both, 500));
            check("it ends by itself", "0/0 0/0", at(RumbleKind.Both, 1000) + " " + at(RumbleKind.Pulses, 1000));
            check("pulses go on and off", "1 0 1 0 1 0 1 0 1 0", string.Join(" ", Enumerable.Range(0, 10).Select(i => RumbleTest.At(RumbleKind.Pulses, i * 100 + 50).Large > 0 ? 1 : 0)));

            var said = new List<string>();
            Func<string> all = () => { lock (said) return string.Join(" ", said); };
            using (var test = new RumbleTest((place, motors) => { lock (said) said.Add(place + ":" + Text(motors)); }))
            {
                test.Start(2, RumbleKind.Heavy);
                Wait(() => all() != "");
                test.Start(3, RumbleKind.Light);
                Wait(() => all().Contains("3:0/255"));
                check("another one ends the first", "2:255/0 2:0/0 3:0/255", all());
                test.Stop();
                Wait(() => all().EndsWith("3:0/0"));
                check("and stopping ends it at once", "2:255/0 2:0/0 3:0/255 3:0/0", all());
                test.Start(1, RumbleKind.Both);
                Wait(() => all().EndsWith("1:255/255"));
            }
            check("closing the app too, or a real controller could go on", true, all().EndsWith("1:255/255 1:0/0"));
        }

        static string Text(Motors motors) { return motors.Large + "/" + motors.Small; }

        static void Wait(Func<bool> isDone) { for (int i = 0; i < 80 && !isDone(); i++) Thread.Sleep(10); }
    }
}
