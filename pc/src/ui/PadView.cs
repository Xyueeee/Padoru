using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Shapes;

namespace Padoru
{
    /// <summary>A drawing of a controller that shows what games see right now, and the exact value of everything on it.</summary>
    sealed class PadView
    {
        const int StickReach = 14, ShownMs = 120, ValueMs = 33; // A quick tap is hard to see otherwise, and nobody reads numbers faster.
        const double KeyWidth = 44, WidestKey = 72, KeyGap = 8, KeyHeight = 32, AxisReach = 72, WideFrom = 560;

        // By their names in a report, and what to call them. View, Menu and the middle one have no letters on a controller.
        static readonly string[,] KeyNames =
        {
            { "A", "A" }, { "B", "B" }, { "X", "X" }, { "Y", "Y" }, { "LB", "LB" }, { "RB", "RB" }, { "LT", "LT" }, { "RT", "RT" }, { "L3", "L3" }, { "R3", "R3" },
            { "Back", "View" }, { "Start", "Menu" }, { "Guide", "Home" }, { "D-pad up", "Up" }, { "D-pad down", "Down" }, { "D-pad left", "Left" }, { "D-pad right", "Right" },
        };

        /// <summary>A small button that fills up as far as the real one is pressed, with the value below.</summary>
        sealed class Key
        {
            public string Name, Title;
            public Rectangle Fill;
            public TextBlock Label, Value;
            public double? Level;
            public string Text;
            public readonly TranslateTransform Height = new TranslateTransform();
        }

        readonly Dictionary<Shape, int> buttons = new Dictionary<Shape, int>();
        readonly Dictionary<TextBlock, int> labels = new Dictionary<TextBlock, int>();
        readonly Dictionary<int, long> until = new Dictionary<int, long>(); // How long to show each button at least.
        readonly List<Key> keys = new List<Key>();
        readonly TranslateTransform[] sticks = { new TranslateTransform(), new TranslateTransform() };
        readonly TranslateTransform[] dots = { new TranslateTransform(), new TranslateTransform() };
        readonly TextBlock[][] axes; // The values of each stick, across and up.
        readonly List<Grid> boxes = new List<Grid>();
        readonly Path[] triggers;
        readonly TextBlock[] percents;
        readonly Func<long> clock;
        int lit;
        byte[] drawn; // What it shows.
        long written; // When the numbers were last updated.
        bool isBehind; // Whether they still show something older.

        public readonly FrameworkElement View = (FrameworkElement)Ui.Load("Pad");
        public readonly WrapPanel Keys = new WrapPanel { HorizontalAlignment = HorizontalAlignment.Center };

        public PadView(Func<long> clock)
        {
            this.clock = clock;
            FrameworkElement[] named = View.Find<Canvas>("Body").Children.OfType<FrameworkElement>().Where(e => e.Tag != null).ToArray();
            foreach (Shape shape in named.OfType<Shape>()) buttons[shape] = XboxReport.MaskOf((string)shape.Tag);
            foreach (TextBlock label in named.OfType<TextBlock>()) labels[label] = XboxReport.MaskOf((string)label.Tag);
            View.Find<Ellipse>("LeftStick").RenderTransform = sticks[0];
            View.Find<Ellipse>("RightStick").RenderTransform = sticks[1];
            var sides = new[] { "Left", "Right" };
            triggers = sides.Select(s => View.Find<Path>(s + "Pull")).ToArray();
            percents = sides.Select(s => View.Find<TextBlock>(s + "Percent")).ToArray();
            for (int i = 0; i < 2; i++) View.Find<Ellipse>(sides[i] + "Dot").RenderTransform = dots[i];
            axes = sides.Select(s => new[] { View.Find<TextBlock>(s + "X"), View.Find<TextBlock>(s + "Y") }).ToArray();
            for (int i = 0; i < KeyNames.GetLength(0); i++) AddKey(KeyNames[i, 0], KeyNames[i, 1]);
        }

        void AddKey(string name, string title)
        {
            var key = new Key { Name = name, Title = title };
            key.Fill = new Rectangle { Height = KeyHeight, RenderTransform = key.Height };
            key.Fill.SetResourceReference(Shape.FillProperty, "Text");
            key.Label = new TextBlock { Text = title, FontSize = 12, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            key.Value = new TextBlock { FontSize = 12, TextAlignment = TextAlignment.Center, Margin = new Thickness(0, 4, 0, 0) }; // As wide as the key, so a new value moves nothing.
            key.Value.SetResourceReference(TextBlock.ForegroundProperty, "Soft");
            var box = new Grid { Height = KeyHeight };
            boxes.Add(box);
            box.SetResourceReference(Panel.BackgroundProperty, "Fill");
            box.Children.Add(key.Fill);
            box.Children.Add(key.Label);
            var all = new StackPanel { Margin = new Thickness(KeyGap / 2, 0, KeyGap / 2, 8) };
            all.Children.Add(box);
            all.Children.Add(key.Value);
            Keys.Children.Add(all);
            keys.Add(key);
        }

        /// <summary>Uses this much room. The sticks are beside the controller, or below it in a narrow window.</summary>
        public void Fit(double width, double height)
        {
            bool isWide = width >= WideFrom;
            var all = View.Find<Canvas>("All");
            all.Width = isWide ? 860 : 480;
            all.Height = isWide ? 402 : 640;
            Canvas.SetLeft(View.Find<Canvas>("Body"), isWide ? 190 : 0);
            Canvas.SetLeft(View.Find<Canvas>("LeftAxis"), isWide ? 0 : 50);
            Canvas.SetLeft(View.Find<Canvas>("RightAxis"), isWide ? 700 : 270);
            foreach (string side in new[] { "LeftAxis", "RightAxis" }) Canvas.SetTop(View.Find<Canvas>(side), isWide ? 139 : 444);
            // As few even rows as they fit in.
            int rows = 1;
            while (rows < keys.Count && width / InRow(rows) - 1 - KeyGap < KeyWidth) rows++;
            double key = Math.Min(WidestKey, Math.Floor(width / InRow(rows) - 1) - KeyGap);
            foreach (Grid box in boxes)
            {
                box.Width = key;
                box.Clip = new RectangleGeometry(new Rect(0, 0, key, KeyHeight), 6, 6);
            }
            Keys.MaxWidth = InRow(rows) * (key + KeyGap + 1); // Scaling can round each up.
            const double keyRow = KeyHeight + 28; // With its value.
            View.MaxHeight = isWide ? Math.Max(300, Math.Min(380, height - rows * keyRow)) : 480;
        }

        int InRow(int rows) { return (keys.Count + rows - 1) / rows; }

        /// <summary>For screen readers.</summary>
        public string Describe()
        {
            string[] pressed = keys.Where(k => k.Level > 0).Select(k => k.Title + " " + k.Text).ToArray();
            return "Left stick " + axes[0][0].Text + ", " + axes[0][1].Text + ". Right stick " + axes[1][0].Text + ", " + axes[1][1].Text + ". "
                + (pressed.Length == 0 ? "Nothing pressed" : "Pressed: " + string.Join(", ", pressed));
        }

        /// <summary>Draws all of it again, as the colours changed.</summary>
        public void Recolor()
        {
            drawn = null;
            foreach (Key key in keys) key.Level = null;
        }

        /// <param name="seen">The buttons that were pressed since the last call.</param>
        public void Show(byte[] state, int seen)
        {
            foreach (int button in buttons.Values.Where(b => (seen & b) != 0)) until[button] = clock() + ShownMs;
            int now = XboxReport.ButtonsOf(state) | until.Where(u => clock() < u.Value).Sum(u => u.Key);
            bool isTimeForText = clock() - written >= ValueMs;
            if (now == lit && drawn != null && state.SequenceEqual(drawn) && !(isBehind && isTimeForText)) return;
            drawn = state;
            isBehind = !isTimeForText;
            if (isTimeForText) written = clock();
            foreach (var button in buttons.Where(b => ((now ^ lit) & b.Value) != 0))
            {
                bool isOn = (now & button.Value) != 0;
                button.Key.SetResourceReference(Shape.FillProperty, isOn ? "Text" : "Raised");
                button.Key.SetResourceReference(Shape.StrokeProperty, isOn ? "Text" : "Ring");
            }
            foreach (var label in labels.Where(l => ((now ^ lit) & l.Value) != 0)) label.Key.SetResourceReference(TextBlock.ForegroundProperty, (now & label.Value) != 0 ? "Back" : "Text");
            lit = now;
            var held = (byte[])state.Clone();
            BitConverter.GetBytes((ushort)now).CopyTo(held, 0);
            for (int i = 0; i < 2; i++)
            {
                int[] stick = XboxReport.Stick(state, i == 1);
                sticks[i].X = stick[0] * StickReach / 100.0;
                sticks[i].Y = -stick[1] * StickReach / 100.0;
                double across = XboxReport.Level(state, i == 0 ? "LX" : "RX"), up = XboxReport.Level(state, i == 0 ? "LY" : "RY");
                double reach = AxisReach / Math.Max(1, Math.Sqrt(across * across + up * up)); // Some sticks reach the corners, which are outside the circle.
                dots[i].X = across * reach;
                dots[i].Y = -up * reach;
                if (isTimeForText)
                {
                    axes[i][0].Text = "X " + across.ToString("0.00", CultureInfo.InvariantCulture);
                    axes[i][1].Text = "Y " + up.ToString("0.00", CultureInfo.InvariantCulture);
                }
                FillUp(triggers[i], XboxReport.Level(state, i == 0 ? "LT" : "RT"));
                if (isTimeForText) percents[i].Text = XboxReport.Trigger(state, i == 1) + " %";
            }
            foreach (Key key in keys) Show(key, XboxReport.Level(held, key.Name), isTimeForText);
        }

        /// <summary>Fills it from the bottom, by cutting off the rest.</summary>
        static void FillUp(Path part, double level)
        {
            Rect all = part.Data.Bounds;
            part.Clip = new RectangleGeometry(new Rect(all.X, all.Bottom - all.Height * level, all.Width, all.Height * level));
            part.Show(level > 0);
        }

        /// <summary>Dark where the fill is behind it.</summary>
        static void ColorLabel(TextBlock label, double size)
        {
            double edge = KeyHeight * (1 - size) - (KeyHeight - label.ActualHeight) / 2; // From the top of the text.
            if (edge <= 0 || edge >= label.ActualHeight)
            {
                label.SetResourceReference(TextBlock.ForegroundProperty, edge <= 0 && size > 0 ? "Back" : "Text");
                return;
            }
            double offset = edge / label.ActualHeight;
            var brush = new LinearGradientBrush { MappingMode = BrushMappingMode.Absolute, EndPoint = new Point(0, label.ActualHeight) };
            brush.GradientStops.Add(new GradientStop(((SolidColorBrush)label.FindResource("Text")).Color, offset));
            brush.GradientStops.Add(new GradientStop(((SolidColorBrush)label.FindResource("Back")).Color, offset));
            label.Foreground = brush;
        }

        static void Show(Key key, double level, bool isTimeForText)
        {
            if (key.Level != level)
            {
                key.Level = level;
                double size = Math.Min(1, Math.Abs(level));
                key.Height.Y = KeyHeight * (1 - size);
                ColorLabel(key.Label, size);
            }
            string text = level.ToString("0.00", CultureInfo.InvariantCulture);
            if (!isTimeForText || text == key.Text) return;
            key.Text = key.Value.Text = text;
        }
    }
}
