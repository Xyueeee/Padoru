using System;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Controls;

namespace Padoru
{
    /// <summary>The page of the update rate test, for one controller that isn't Padoru's. It fills up while a stick moves.</summary>
    sealed class UpdateRateView
    {
        const double SmallestStep = 0.5;

        readonly UpdateRateReader reader = new UpdateRateReader();
        readonly PressBars bars = new PressBars();
        string controller;
        int shown;

        public readonly FrameworkElement View = (FrameworkElement)Ui.Load("UpdateRate");

        public UpdateRateView()
        {
            var live = View.Find<Live>("Bars");
            live.Content = bars;
            live.Describe = () => reader.Test == null ? "" : string.Join(", ", reader.Test.Times.Select(LatencyView.Text));
            View.Find<Button>("Again").Click += delegate { Start(reader.Place); };
        }

        /// <summary>Starts over if it's another controller. Otherwise goes on.</summary>
        public void Follow(int place, string name)
        {
            if (reader.Place == place && controller == name) return;
            controller = name;
            Start(place);
        }

        public void Stop() { reader.Stop(); }

        void Start(int place)
        {
            reader.Start(place);
            Show(reader.Test.Times, false);
        }

        public void Recolor() { if (reader.Test != null) Show(reader.Test.Times, reader.Test.IsDone); }

        /// <summary>Call this often. Does nothing unless there's something new.</summary>
        public void Draw()
        {
            UpdateRate test = reader.Test;
            if (test == null) return;
            double[] times = test.Times;
            if (times.Length != shown) Show(times, times.Length == UpdateRate.Parts);
        }

        /// <param name="times">The time between two updates in each part, in milliseconds.</param>
        public void Show(double[] times, bool isDone)
        {
            shown = times.Length;
            bool hasAny = times.Length > 0;
            double usual = hasAny ? Latency.Middle(times) : 0;
            var total = View.Find<TextBlock>("Total");
            total.FontSize = hasAny ? LatencyView.NumberSize : LatencyView.WordsSize;
            total.Text = hasAny ? LatencyView.Text(usual) : "Move a stick in circles";
            View.Find<TextBlock>("About").Text = !hasAny ? "Keep it moving until the test is done. No game has to run."
                : "Time between two updates, " + Math.Round(1000 / usual).ToString(CultureInfo.InvariantCulture) + " per second (Hz)" + (isDone ? "" : ". Keep the stick moving.");
            var again = View.Find<Button>("Again");
            again.Content = isDone ? "Test again" : "Start over";
            again.Show(hasAny);
            bars.Show(times.Select(t => new PressTime { Way = t }).ToArray(), hasAny ? times.Max() : 0, SmallestStep);
            View.Find<TextBlock>("Count").Text = times.Length * 100 / UpdateRate.Parts + " %";
            var hint = View.Find<TextBlock>("Hint");
            hint.Show(isDone);
            hint.Text = isDone ? "A press waits up to " + LatencyView.Text(usual) + " for the next update. " + UpdateRate.Advice(usual) : "";
        }
    }
}
