using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Media;

namespace Padoru
{
    /// <summary>Draws how long presses took, all to the same scale, which starts at 0.</summary>
    abstract class PressChart : FrameworkElement
    {
        /// <summary>The names of the colours for the phone, the way and the PC.</summary>
        public static readonly string[] Shades = { "Ring", "Text", "Level" };

        protected PressTime[] Times = new PressTime[0];

        /// <summary>The time at the far end, in milliseconds.</summary>
        protected double End = 20, Step = 5;

        /// <param name="longest">What has to fit, in milliseconds.</param>
        /// <param name="smallestStep">How close the lines can get, in milliseconds.</param>
        public void Show(PressTime[] times, double longest, double smallestStep)
        {
            Times = times;
            End = EndFor(longest, smallestStep, out Step);
            InvalidateVisual();
        }

        /// <summary>A round number that everything fits below, and how far the lines are apart.</summary>
        static double EndFor(double longest, double smallestStep, out double step)
        {
            step = new[] { 0.5, 1, 2, 5, 10, 20, 50, 100 }.FirstOrDefault(s => s >= smallestStep && s * 4 >= longest);
            if (step == 0) step = 200;
            return Math.Max(step * 2, Math.Ceiling(longest / step) * step);
        }

        protected Brush Colour(string name) { return (Brush)FindResource(name); }

        protected double Round(double at)
        {
            double scale = VisualTreeHelper.GetDpi(this).DpiScaleX;
            return Math.Round(at * scale) / scale;
        }

        /// <summary>The parts of a press, in the order of <see cref="Shades"/>.</summary>
        protected static double[] PartsOf(PressTime time) { return new[] { time.Phone, time.Way, time.Pc }; }
    }

    /// <summary>One bar for each press, made of its parts. Presses that are still to come have a mark.</summary>
    sealed class PressBars : PressChart
    {
        const double AxisWidth = 44, WidestBar = 24, LabelSize = 12;

        protected override void OnRender(DrawingContext on)
        {
            double height = ActualHeight - LabelSize;
            Func<double, double> y = ms => Round(LabelSize / 2 + height * (1 - Math.Min(ms, End) / End));
            for (double ms = 0; ms <= End; ms += Step)
            {
                on.DrawRectangle(Colour(ms == 0 ? "Ring" : "Line"), null, new Rect(AxisWidth, y(ms), Math.Max(0, ActualWidth - AxisWidth), 1));
                var label = new FormattedText(ms.ToString(CultureInfo.InvariantCulture) + " ms", CultureInfo.InvariantCulture, FlowDirection.LeftToRight, new Typeface((FontFamily)FindResource("Font"), FontStyles.Normal, FontWeights.Normal, FontStretches.Normal),
                    LabelSize, Colour("Soft"), VisualTreeHelper.GetDpi(this).PixelsPerDip);
                on.DrawText(label, new Point(AxisWidth - 8 - label.Width, y(ms) - label.Height / 2));
            }
            double place = Math.Max(0, ActualWidth - AxisWidth) / Latency.Presses, width = Math.Min(WidestBar, place * 0.6);
            for (int i = 0; i < Latency.Presses; i++)
            {
                double left = Round(AxisWidth + place * (i + 0.5) - width / 2), right = Round(AxisWidth + place * (i + 0.5) + width / 2), until = 0;
                if (i >= Times.Length)
                {
                    on.DrawRectangle(Colour("Fill"), null, new Rect(left, y(0) - 4, right - left, 4));
                    continue;
                }
                double[] parts = PartsOf(Times[i]);
                for (int part = 0; part < parts.Length; part++)
                {
                    double bottom = y(until), top = y(until += parts[part]);
                    if (bottom > top) on.DrawRectangle(Colour(Shades[part]), null, new Rect(left, top, right - left, bottom - top));
                }
            }
        }
    }

    /// <summary>One part of every press as a dot on a line, and a mark at the middle one.</summary>
    sealed class PressDots : PressChart
    {
        const double Radius = 4, MarkHeight = 16;
        readonly int part;

        /// <param name="part">Which one, as in <see cref="PressChart.Shades"/>.</param>
        public PressDots(int part)
        {
            this.part = part;
            Height = MarkHeight;
        }

        protected override void OnRender(DrawingContext on)
        {
            double wide = Math.Max(0, ActualWidth - 2 * Radius), middle = MarkHeight / 2;
            Func<double, double> x = ms => Radius + wide * Math.Min(ms, End) / End;
            on.DrawRoundedRectangle(Colour("Fill"), null, new Rect(0, middle - 2, ActualWidth, 4), 2, 2);
            if (Times.Length == 0) return;
            IEnumerable<double> all = Times.Select(t => PartsOf(t)[part]);
            on.PushOpacity(0.5); // Many at the same place look brighter.
            foreach (double ms in all) on.DrawEllipse(Colour("Soft"), null, new Point(x(ms), middle), Radius, Radius);
            on.Pop();
            on.DrawRoundedRectangle(Colour("Text"), null, new Rect(Round(x(Latency.Middle(all)) - 1.5), 0, 3, MarkHeight), 1.5, 1.5);
        }
    }
}
