using System;
using System.Linq;

namespace Padoru
{
    static class ControllersTests
    {
        public static void Run(Action<string, object, object> check)
        {
            const string kind = "#{ec87f1e3-c13b-4100-b5f7-8b84d54260cb}";
            const string ours = @"\\?\usb#vid_045e&pid_028e#02" + kind;
            const string real = @"\\?\usb#vid_2dc8&pid_310b&mi_00#8&270379d5&0&0000" + kind;
            const string cable = @"\\?\usb#vid_045e&pid_028e#1c0b2d7" + kind; // A real Xbox 360 one, with its own serial number.
            check("virtual controllers have a number", 2, Controllers.SerialOf(ours));
            check("also in capitals", 2, Controllers.SerialOf(ours.ToUpperInvariant()));
            check("real ones don't", "0 0", Controllers.SerialOf(real) + " " + Controllers.SerialOf(cable));
            check("lights 2 to 5 and 6 to 9 are the places", "1 2 3 4 1 2 3 4", string.Join(" ", Enumerable.Range(2, 8).Select(l => Controllers.PlaceOf((byte)l))));
            var all = new[] { ours, real }.ToList();
            check("another app's virtual controller isn't ours", 2, Controllers.WithoutOurs(all).Count);
            Controllers.SetOurs(2, true);
            check("one that this app made is", real, string.Join(" ", Controllers.WithoutOurs(all)));
            Controllers.SetOurs(2, false);
            check("also while Windows is still removing it", real, string.Join(" ", Controllers.WithoutOurs(all)));
            Controllers.WithoutOurs(new[] { real }.ToList());
            check("but once it's gone, its number can be another app's", 2, Controllers.WithoutOurs(all).Count);
            long now = 0;
            Func<long> before = Controllers.Clock;
            Controllers.Clock = () => now;
            Controllers.SetOurs(2, true);
            now += 60000;
            check("ours stays ours", 1, Controllers.WithoutOurs(all).Count);
            Controllers.SetOurs(2, false);
            now += 500;
            check("Windows gets a moment to remove it", 1, Controllers.WithoutOurs(all).Count);
            now += 5000;
            check("another app may take the number before anyone saw it gone", 2, Controllers.WithoutOurs(all).Count);
            Controllers.Clock = before;
            check("a controller that isn't there has nothing to show", null, Controllers.Look(5));
            check("others mean no place", "0 0 0 0", string.Join(" ", new byte[] { 0, 1, 10, 255 }.Select(Controllers.PlaceOf)));
        }
    }
}
