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
        }
    }
}
