using System;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Documents;

namespace Padoru
{
    /// <summary>The page of the latency test, for one phone. It fills up while the user presses buttons.</summary>
    sealed class LatencyView
    {
        public const double NumberSize = 40, WordsSize = 22;
        const double SmallestStep = 5;

        readonly Latency latency;
        readonly PressBars bars = new PressBars();
        readonly PressDots[] dots = { new PressDots(0), new PressDots(1), new PressDots(2) };
        PressTime[] shown;
        bool wasUnanswered;

        public readonly FrameworkElement View = (FrameworkElement)Ui.Load("Latency");

        public LatencyView(Latency latency)
        {
            this.latency = latency;
            var live = View.Find<Live>("Bars");
            live.Content = bars;
            live.Describe = () => string.Join(", ", latency.Times.Select(t => Text(t.Total)));
            for (int i = 0; i < dots.Length; i++) View.Find<ContentControl>(new[] { "Phone", "Way", "Pc" }[i] + "Dots").Content = dots[i];
            View.Find<Button>("Again").Click += delegate { Start(latency.Connection); };
        }

        /// <summary>Starts over for the phone on this connection.</summary>
        public void Start(string connection)
        {
            latency.Start(connection);
            shown = null;
            Draw();
        }

        /// <summary>Starts over if the phone isn't on the connection that's tested. Otherwise goes on.</summary>
        public void Follow(string connection)
        {
            if (latency.Connection != connection) Start(connection);
            else Draw();
        }

        public void Recolor()
        {
            shown = null;
            if (latency.Connection != null) Draw();
        }

        /// <summary>Call this often. Does nothing unless there's something new.</summary>
        public void Draw()
        {
            PressTime[] times = latency.Times;
            bool isUnanswered = latency.IsUnanswered, isDone = latency.IsDone;
            if (shown != null && times.SequenceEqual(shown) && isUnanswered == wasUnanswered) return;
            shown = times;
            wasUnanswered = isUnanswered;
            bool hasAny = times.Length > 0;

            var total = View.Find<TextBlock>("Total");
            total.FontSize = hasAny ? NumberSize : WordsSize;
            total.Text = hasAny ? Text(Latency.Middle(times.Select(t => t.Total))) : isUnanswered ? "Latency can't be measured" : "Press any button on this controller";
            View.Find<TextBlock>("About").Text = hasAny ? "Usual time from your touch until games can see it"
                : isUnanswered ? "Padoru on the phone is too old for this test. Update it there, then test again." : Latency.Presses + " times, one button at a time. No game has to run.";
            var again = View.Find<Button>("Again");
            again.Content = isDone || !hasAny ? "Test again" : "Start over";
            again.Show(hasAny || isUnanswered);

            double longest = hasAny ? times.Max(t => t.Total) : 0;
            bars.Show(times, longest, SmallestStep);
            foreach (PressDots line in dots) line.Show(times, longest, SmallestStep);
            View.Find<TextBlock>("Count").Text = times.Length + " of " + Latency.Presses;
            foreach (string name in new[] { "Bars", "Count" }) View.Find<FrameworkElement>(name).Show(!isUnanswered);
            View.Find<StackPanel>("Parts").Show(hasAny);
            if (hasAny)
            {
                View.Find<TextBlock>("PhoneTime").Text = Text(Latency.Middle(times.Select(t => t.Phone)));
                View.Find<TextBlock>("WayTime").Text = Text(Latency.Middle(times.Select(t => t.Way)));
                View.Find<TextBlock>("PcTime").Text = Text(Latency.Middle(times.Select(t => t.Pc)));
                View.Find<Run>("Way").Text = Wired.ConnectionOf(latency.Connection);
            }
            var hint = View.Find<TextBlock>("Hint");
            hint.Show(isDone);
            hint.Text = isDone ? LatencyAdvice.For(latency.Connection, times) : "";
        }

        public static string Text(double ms) { return ms.ToString(ms < 9.95 ? "0.0" : "0", CultureInfo.InvariantCulture) + " ms"; }
    }
}
