using System;
using System.Collections.Generic;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace Padoru
{
    /// <summary>Shows one of the drawings in Guide.xaml, and moves its parts.</summary>
    sealed class GuideView
    {
        const double StepSeconds = 0.7, LoopSeconds = 4, FadeSeconds = 0.2;

        readonly Canvas[] pictures;
        string shown;

        public readonly FrameworkElement View = (FrameworkElement)Ui.Load("Guide");

        public GuideView()
        {
            pictures = ((Grid)((Viewbox)View).Child).Children.OfType<Canvas>().ToArray();
        }

        /// <param name="name">Null for none, which also stops it.</param>
        public void Show(string name)
        {
            if (name == shown) return;
            shown = name;
            foreach (Canvas picture in pictures)
            {
                picture.Show(picture.Name == name);
                // Some people turn animations off in Windows. Without them, everything is just there.
                foreach (FrameworkElement part in Parts(picture).Where(p => p.Tag != null)) Move(part, picture.Name == name && SystemParameters.ClientAreaAnimation);
            }
        }

        static IEnumerable<FrameworkElement> Parts(Panel panel)
        {
            return panel.Children.OfType<FrameworkElement>().SelectMany(e => e is Panel ? new[] { e }.Concat(Parts((Panel)e)) : new[] { e });
        }

        static void Move(FrameworkElement part, bool isOn)
        {
            string kind = (string)part.Tag;
            int order;
            if (int.TryParse(kind, out order)) part.BeginAnimation(UIElement.OpacityProperty, isOn ? Appear(order * StepSeconds) : null);
            else if (kind == "tap")
            {
                var size = new ScaleTransform(1, 1, part.Width / 2, part.Height / 2);
                part.RenderTransform = size;
                if (!isOn) part.BeginAnimation(UIElement.OpacityProperty, null);
                else
                {
                    part.BeginAnimation(UIElement.OpacityProperty, Repeat(1, 0));
                    size.BeginAnimation(ScaleTransform.ScaleXProperty, Repeat(0.5, 1.3));
                    size.BeginAnimation(ScaleTransform.ScaleYProperty, Repeat(0.5, 1.3));
                }
            }
            else if (kind == "plug")
            {
                var place = new TranslateTransform();
                part.RenderTransform = place;
                if (!isOn) return;
                var push = new DoubleAnimationUsingKeyFrames { Duration = TimeSpan.FromSeconds(LoopSeconds), RepeatBehavior = RepeatBehavior.Forever };
                push.KeyFrames.Add(new DiscreteDoubleKeyFrame(-26, KeyTime.FromTimeSpan(TimeSpan.Zero)));
                push.KeyFrames.Add(new LinearDoubleKeyFrame(-26, KeyTime.FromTimeSpan(TimeSpan.FromSeconds(StepSeconds))));
                push.KeyFrames.Add(new EasingDoubleKeyFrame(12, KeyTime.FromTimeSpan(TimeSpan.FromSeconds(2 * StepSeconds)), new CubicEase()));
                place.BeginAnimation(TranslateTransform.XProperty, push);
            }
        }

        static AnimationTimeline Repeat(double from, double to)
        {
            return new DoubleAnimation(from, to, TimeSpan.FromSeconds(1.3)) { RepeatBehavior = RepeatBehavior.Forever };
        }

        static AnimationTimeline Appear(double after)
        {
            var show = new DoubleAnimationUsingKeyFrames { Duration = TimeSpan.FromSeconds(LoopSeconds), RepeatBehavior = RepeatBehavior.Forever };
            show.KeyFrames.Add(new DiscreteDoubleKeyFrame(0, KeyTime.FromTimeSpan(TimeSpan.Zero)));
            show.KeyFrames.Add(new LinearDoubleKeyFrame(0, KeyTime.FromTimeSpan(TimeSpan.FromSeconds(after))));
            show.KeyFrames.Add(new LinearDoubleKeyFrame(1, KeyTime.FromTimeSpan(TimeSpan.FromSeconds(after + FadeSeconds))));
            return show;
        }
    }
}
