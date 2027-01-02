using System;
using System.Linq;

namespace Padoru
{
    static class LatencyTests
    {
        const string Id = "a", Other = "b";
        static readonly byte[] Rest = Report(0), Pressed = Report(1);

        static double now;
        static Latency test;

        public static void Run(Action<string, object, object> check)
        {
            check("the middle one of an even number", 2.5, Latency.Middle(new double[] { 4, 1, 3, 2 }));
            check("and of an odd one", 2.0, Latency.Middle(new double[] { 9, 1, 2 }));

            now = 0;
            test = new Latency(() => now);
            test.Heard(Id, Pressed);
            check("nothing happens before it starts", "0 False", test.Times.Length + " " + test.IsDue(Id));
            test.Start(Id);
            test.Heard(Id, Pressed);
            check("what's held when it starts isn't a press", false, test.IsDue(Id));
            test.Heard(Id, Rest);
            check("nor is letting go", false, test.IsDue(Id));
            now = 100;
            test.Heard(Id, Pressed);
            now = 100.3;
            test.Delivered(Id);
            check("a press is asked about, on its own connection", "True False", test.IsDue(Id) + " " + test.IsDue(Other));

            // It was touched at 90 and sent at 92. The question takes 5 ms, and so does the answer.
            now = 102;
            byte first = test.Asked(Id);
            check("one question at a time", false, test.IsDue(Id));
            now = 112;
            Answer(Other, first, 2, 17);
            Answer(Id, (byte)(first + 1), 2, 17);
            check("only the right answer counts", 0, test.Times.Length);
            Answer(Id, first, 2, 17);
            check("from the touch to this PC, and through it", "2 8 0.3", Text(test.Times.Single()));
            Answer(Id, first, 4, 17);
            check("and only once", "2 8 0.3", Text(test.Times.Single()));

            // This one is stuck for 30 ms on its way back, so it can only be a worse guess.
            check("it asks again, as the next answer can be quicker", true, test.IsDue(Id));
            first = test.Asked(Id);
            now = 152;
            Answer(Id, first, 2, 27);
            check("the quickest answer counts", "2 8 0.3", Text(test.Times.Single()));
            now = 160;
            first = test.Asked(Id);
            now = 162;
            Answer(Id, first, 2, 71.5);
            check("even if it comes last", "2 8.5 0.3", Text(test.Times.Single()));
            check("three are enough", false, test.IsDue(Id));

            Next(200, 210, 1, 9);
            check("the next one", "2 8.5 0.3, 1 9 0", string.Join(", ", test.Times.Select(Text)));
            OddPresses(check);
            Lost(check, Id, "True False True 2");
            Lost(check, Wired.BluetoothPrefix + "1", "False False False 1");
            Ends(check);
            Advice(check);
        }

        static void OddPresses(Action<string, object, object> check)
        {
            test.Start(Id);
            check("a new test starts over", 0, test.Times.Length);
            test.Heard(Id, Rest);
            now = 1000;
            test.Heard(Id, Pressed);
            byte first = test.Asked(Id);
            now = 1004;
            test.Heard(Id, Report(3)); // Its answer could be about either of them.
            Answer(Id, first, 1, 10);
            check("two at once: an answer from before the second doesn't count", 0, test.Times.Length);
            check("but the second is asked about", true, test.IsDue(Id));
            first = test.Asked(Id);
            now = 1008;
            Answer(Id, first, 1, 12);
            check("and counts", "1 9 0", Text(test.Times.Single()));

            test.Heard(Id, Rest);
            now = 1100;
            test.Heard(Id, Trigger(20));
            test.Heard(Id, Trigger(200));
            first = test.Asked(Id);
            now = 1102;
            Answer(Id, null, 1, 7);
            check("a trigger is pressed once, and over Bluetooth answers have no number", "1 9 0, 1 5 0", string.Join(", ", test.Times.Select(Text)));

            test.Heard(Id, null);
            test.Heard(Id, Pressed);
            check("coming back isn't a press", "1 9 0, 1 5 0", string.Join(", ", test.Times.Select(Text)));
            test.Heard(Id, Rest);
            now = 1200;
            test.Heard(Id, Pressed);
            first = test.Asked(Id);
            now = 1202;
            Answer(Id, first, 6, 4);
            check("never quicker than the phone needed", "6 0 0", Text(test.Times.Last()));
            test.Heard(Id, Rest);
            now = 1300;
            test.Heard(Id, Pressed);
            first = test.Asked(Id);
            now = 1302;
            Answer(Id, first, 0, 0);
            check("an answer without a press tells nothing", 3, test.Times.Length);
        }

        /// <summary>A question or its answer gets lost, which must not cost the next presses too.</summary>
        static void Lost(Action<string, object, object> check, string id, string wanted)
        {
            bool hasNumbers = id == Id;
            test.Start(id);
            test.Heard(id, Rest);
            now = 3000;
            test.Heard(id, Pressed);
            byte lost = test.Asked(id);
            now = 3150;
            test.Heard(id, Rest);
            test.Heard(id, Pressed);
            string found = test.IsDue(id) + " ";
            byte next = hasNumbers ? test.Asked(id) : lost;
            now = 3152;
            test.Answered(id, hasNumbers ? lost : (byte?)null, 40, 3); // Late, and about the press before.
            found += (test.Times.Length > 0) + " ";
            if (!hasNumbers) next = test.Asked(id);
            now = 3154;
            test.Answered(id, hasNumbers ? next : (byte?)null, 40, 3);
            test.Asked(id);
            now = 3500;
            found += test.IsDue(id) + " "; // Without numbers, a late answer would count for the next question.
            test.Heard(id, Rest);
            test.Heard(id, Pressed);
            if (test.IsDue(id))
            {
                next = test.Asked(id);
                now = 3502;
                test.Answered(id, next, 40, 3);
            }
            check("lost on " + id, wanted, found + test.Times.Length);
        }

        static void Ends(Action<string, object, object> check)
        {
            test.Start(Id);
            test.Heard(Id, Rest);
            now = 5000;
            test.Heard(Id, Pressed);
            check("silent at first is normal", false, test.IsUnanswered);
            test.Asked(Id);
            now = 5150;
            check("it waits for an answer", "False False", test.IsDue(Id) + " " + test.IsUnanswered);
            now = 6000;
            check("but not forever", "True True", test.IsDue(Id) + " " + test.IsUnanswered);
            byte number = test.Asked(Id);
            now = 6004;
            Answer(Id, number, 0, 0);
            check("an older phone answers without its times", true, test.IsUnanswered);
            test.Heard(Id, Rest);
            for (int i = 0; i < Latency.Presses; i++)
            {
                check("press " + i + " of a test", "False " + i, test.IsDone + " " + test.Times.Length);
                Next(7000 + 100 * i, 7008 + 100 * i, 2, 6);
            }
            check("then it's over", "True 20 False", test.IsDone + " " + test.Times.Length + " " + test.IsUnanswered);
            Next(9500, 9510, 2, 8);
            check("and keeps what it found", "20 2 6 0", test.Times.Length + " " + Text(test.Times.Last()));
            test.Stop();
            check("stopped, there's nothing to show", "0 False", test.Times.Length + " " + test.IsDone);
        }

        static void Advice(Action<string, object, object> check)
        {
            Func<string, double, double, double, string> first = (connection, phone, way, slowest) => LatencyAdvice.For(connection,
                new[] { way, way, way, slowest }.Select(w => new PressTime { Phone = phone, Way = w }).ToArray()).Split('.')[0];
            string bluetooth = Wired.BluetoothPrefix + "1", usb = Wired.UsbPrefix + "1";
            check("slow Bluetooth", "Most of this is Bluetooth", first(bluetooth, 1, 12, 20));
            check("slow Bluetooth, but the phone takes more", "Part of this is Bluetooth", first(bluetooth, 11.5, 10, 25));
            check("slow Wi-Fi", "Most of this is Wi-Fi", first("0a", 1, 12, 20));
            check("slow cable", "This is slow for a cable", first(usb, 1, 12, 20));
            check("slow phone", "The phone itself takes long", first(usb, 13, 2, 3));
            check("many phones need some time", "This is fast", first(usb, 9, 2, 3));
            check("only some are slow", "Most presses are fast, but some took much longer", first("0a", 1, 4, 60));
            check("nothing to do", "This is fast", first(usb, 1, 2, 5));
        }

        /// <summary>A press that's let go of again, and how long the phone and the way took.</summary>
        static void Next(double touchedMs, double heardMs, double phone, double way)
        {
            test.Heard(Id, Rest);
            now = heardMs;
            test.Heard(Id, Pressed);
            test.Delivered(Id);
            byte number = test.Asked(Id);
            now += 4;
            Answer(Id, number, phone, heardMs + 2 - touchedMs);
            test.Heard(Id, Rest);
        }

        /// <param name="wait">From the touch until it was sent.</param>
        /// <param name="ago">From the touch until this answer was sent.</param>
        static void Answer(string id, byte? number, double wait, double ago)
        {
            int both = (int)(ago * 4) << 5 | (int)(wait * 2);
            test.Answered(id, number, (byte)both, (byte)(both >> 8));
        }

        static byte[] Report(byte buttons)
        {
            var report = new byte[14];
            report[0] = 1;
            report[1] = buttons;
            report[3] = 8;
            return report;
        }

        static byte[] Trigger(byte pull)
        {
            byte[] report = Report(0);
            report[13] = pull;
            return report;
        }

        static string Text(PressTime time) { return Math.Round(time.Phone, 2) + " " + Math.Round(time.Way, 2) + " " + Math.Round(time.Pc, 2); }
    }
}
