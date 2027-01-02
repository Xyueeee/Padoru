using System;
using System.Linq;

namespace Padoru
{
    /// <summary>The bytes are also in the phone app's FeedbackTest.kt and CableProtocolTest.kt.</summary>
    static class FeedbackTests
    {
        public static void Run(Action<string, object, object> check)
        {
            check("the player number and both motors", "0280ff", Hex.Text(new Feedback(2, 128, 255).Bytes));
            check("the same for the cable", "506164010c0400ff", Hex.Text(new Feedback(4, 0, 255).CableMessage));
            check("a place that phones don't know is none", "0 0", new Feedback(5).Player + " " + new Feedback(-1).Player);
            check("over Bluetooth in one byte", "50 51 52 53 54", string.Join(" ", Enumerable.Range(0, 5).Select(p => new Feedback(p).BluetoothPlayer.ToString("x2"))));
            check("without administrator rights", "8280ff", Hex.Text(new Feedback(2, 128, 255, true).Bytes));
            check("the same for the cable then", "506164010c840000", Hex.Text(new Feedback(4, 0, 0, true).CableMessage));
            check("and over Bluetooth", "58 59 5a 5b 5c", string.Join(" ", Enumerable.Range(0, 5).Select(p => new Feedback(p, 0, 0, true).BluetoothPlayer.ToString("x2"))));
            check("the rights are something new too", false, new Feedback(2).Equals(new Feedback(2, 0, 0, true)));
            check("the same twice is nothing new", true, new Feedback(2, 1, 1).Equals(new Feedback(2, 1, 1)));
            check("another motor is", false, new Feedback(2, 1, 1).Equals(new Feedback(2, 1, 0)));
            check("the motors over Bluetooth, in one byte that the phone mixes to the same again", "80 da e4 f1", string.Join(" ", new[] { new Feedback(1), new Feedback(1, 255), new Feedback(1, 200, 200), new Feedback(1, 255, 255) }.Select(f => f.BluetoothRumble.ToString("x2"))));
            check("the weakest is still something there", true, new Feedback(1, 0, 1).BluetoothRumble > 0x80);
            Telling(check);
        }

        /// <summary>When a phone is told something, in milliseconds.</summary>
        static void Telling(Action<string, object, object> check)
        {
            var teller = new Teller(20);
            Func<long, Feedback, bool> tell = (now, feedback) =>
            {
                if (!teller.IsDue(feedback, now)) return false;
                teller.Told(feedback, now);
                return true;
            };
            check("nothing to say", false, tell(0, new Feedback()));
            check("its number, at once", true, tell(1, new Feedback(2)));
            check("rumble, at once", true, tell(2000, new Feedback(2, 200)));
            check("quick changes are spaced out", "", string.Join(" ", Enumerable.Range(2001, 19).Where(now => tell(now, new Feedback(2, (byte)(now % 200))))));
            check("and then the newest counts", true, tell(2020, new Feedback(2, 7)));
            check("it's repeated while it goes on", "2270 2520 2770", string.Join(" ", Enumerable.Range(2021, 800).Where(now => tell(now, new Feedback(2, 7)))));
            check("the end is said once", "3000", string.Join(" ", Enumerable.Range(3000, 2000).Where(now => tell(now, new Feedback(2)))));
        }
    }
}
