using System;
using System.Windows;
using System.Windows.Automation.Peers;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace Padoru
{
    /// <summary>
    /// One line of text. If it doesn't fit, it moves to the left, followed by itself, and pauses each time it's back at its start.
    /// Without animations in Windows' settings, it's cut off with dots instead. Public, as the layout files need that.
    /// </summary>
    public sealed class Marquee : Panel
    {
        const double Gap = 40, Speed = 35; // Per second.
        const int PauseMs = 2000, FrameRate = 60;

        public static readonly DependencyProperty TextProperty = DependencyProperty.Register("Text", typeof(string), typeof(Marquee),
            new FrameworkPropertyMetadata("", FrameworkPropertyMetadataOptions.AffectsMeasure, (d, e) => ((Marquee)d).Fill((string)e.NewValue)));

        readonly TextBlock first = new TextBlock(), next = new Echo();
        readonly TranslateTransform place = new TranslateTransform();
        double moving; // How far, or 0 if it stands still.

        public Marquee()
        {
            ClipToBounds = true;
            if (!SystemParameters.ClientAreaAnimation) first.TextTrimming = TextTrimming.CharacterEllipsis;
            first.RenderTransform = next.RenderTransform = place;
            Children.Add(first);
            Children.Add(next);
            IsVisibleChanged += delegate { Move(moving); };
        }

        public string Text
        {
            get { return (string)GetValue(TextProperty); }
            set { SetValue(TextProperty, value); }
        }

        void Fill(string text)
        {
            first.Text = next.Text = text ?? "";
        }

        protected override Size MeasureOverride(Size available)
        {
            foreach (UIElement child in Children) child.Measure(new Size(double.PositiveInfinity, available.Height));
            return new Size(Math.Min(first.DesiredSize.Width, available.Width), first.DesiredSize.Height);
        }

        protected override Size ArrangeOverride(Size size)
        {
            double width = first.DesiredSize.Width;
            bool isCut = width > size.Width + 0.5, moves = isCut && SystemParameters.ClientAreaAnimation;
            first.Arrange(new Rect(0, 0, moves ? width : size.Width, size.Height));
            next.Arrange(new Rect(width + Gap, 0, width, size.Height));
            next.Opacity = moves ? 1 : 0;
            double distance = moves ? width + Gap : 0;
            if (distance != moving) Move(distance);
            return size;
        }

        void Move(double distance)
        {
            moving = distance;
            if (distance == 0 || !IsVisible)
            {
                place.BeginAnimation(TranslateTransform.XProperty, null);
                return;
            }
            var pause = TimeSpan.FromMilliseconds(PauseMs);
            var move = new DoubleAnimationUsingKeyFrames { RepeatBehavior = RepeatBehavior.Forever };
            move.KeyFrames.Add(new DiscreteDoubleKeyFrame(0, TimeSpan.Zero));
            move.KeyFrames.Add(new DiscreteDoubleKeyFrame(0, pause));
            move.KeyFrames.Add(new LinearDoubleKeyFrame(-distance, pause + TimeSpan.FromSeconds(distance / Speed)));
            Timeline.SetDesiredFrameRate(move, FrameRate);
            place.BeginAnimation(TranslateTransform.XProperty, move);
        }

        /// <summary>The same text again, which screen readers needn't say twice.</summary>
        sealed class Echo : TextBlock
        {
            protected override AutomationPeer OnCreateAutomationPeer() { return null; }
        }
    }
}
