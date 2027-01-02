using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Threading;
using Microsoft.Win32;

namespace Padoru
{
    /// <summary>Helpers for the window. Its layout is in .xaml files inside this app, which <see cref="Load"/> reads.</summary>
    static class Ui
    {
        const int DarkTitle = 20, TitleColor = 35;
        static bool isLight;

        /// <summary>Whether the windows are light now.</summary>
        public static bool IsLightNow { get { return isLight; } }

        public static object Load(string name)
        {
            using (Stream file = Assembly.GetExecutingAssembly().GetManifestResourceStream(name + ".xaml")) return XamlReader.Load(file);
        }

        public static T Find<T>(this FrameworkElement parent, string name) where T : class
        {
            return (T)parent.FindName(name);
        }

        public static void Show(this UIElement element, bool isShown)
        {
            element.Visibility = isShown ? Visibility.Visible : Visibility.Collapsed;
        }

        /// <summary>Scroll bars go away a moment after the page scrolled, unless the mouse is on them. Call this once.</summary>
        public static void FadeScrollBars()
        {
            EventManager.RegisterClassHandler(typeof(ScrollViewer), ScrollViewer.ScrollChangedEvent, new ScrollChangedEventHandler((sender, e) =>
            {
                if (e.OriginalSource == sender) Fade(((ScrollViewer)sender).Template.FindName("PART_VerticalScrollBar", (ScrollViewer)sender) as ScrollBar);
            }));
            EventManager.RegisterClassHandler(typeof(ScrollBar), UIElement.MouseEnterEvent, new MouseEventHandler((sender, e) => ((ScrollBar)sender).BeginAnimation(UIElement.OpacityProperty, null)));
            EventManager.RegisterClassHandler(typeof(ScrollBar), UIElement.MouseLeaveEvent, new MouseEventHandler((sender, e) => Fade((ScrollBar)sender)));
        }

        static void Fade(ScrollBar bar)
        {
            if (bar == null) return;
            bar.BeginAnimation(UIElement.OpacityProperty, null); // Shows it at once.
            // Until it begins, this costs nothing. Holding a value in an animation would redraw all the time.
            if (!bar.IsMouseOver && !bar.IsMouseCaptureWithin) bar.BeginAnimation(UIElement.OpacityProperty, new DoubleAnimation(1, 0, TimeSpan.FromSeconds(0.2)) { BeginTime = TimeSpan.FromSeconds(0.8) });
        }

        /// <summary>Whether Windows' own apps are light.</summary>
        public static bool IsWindowsLight()
        {
            return IsLight("AppsUseLightTheme");
        }

        static bool IsLight(string setting)
        {
            return !0.Equals(Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize", setting, 1));
        }

        /// <summary>Changes the colours of all windows, also open ones. Returns false if they already have these.</summary>
        public static bool Use(Look look)
        {
            bool wasLight = isLight;
            isLight = look == Look.Light || look == Look.System && IsWindowsLight();
            var colors = Application.Current.Resources.MergedDictionaries;
            if (colors.Count > 0 && isLight == wasLight) return false;
            colors.Clear();
            colors.Add((ResourceDictionary)Load(isLight ? "Light" : "Dark"));
            foreach (Window window in Application.Current.Windows) ColorTitle(window);
            return true;
        }

        /// <summary>Makes the title one with the window. Older versions of Windows ignore it, and keep theirs.</summary>
        public static void MatchTitle(Window window) { window.SourceInitialized += delegate { ColorTitle(window); }; }

        static void ColorTitle(Window window)
        {
            int on = isLight ? 0 : 1;
            Color back = ((SolidColorBrush)Application.Current.FindResource("Back")).Color;
            int color = back.R | back.G << 8 | back.B << 16;
            IntPtr handle = new WindowInteropHelper(window).Handle;
            bool canBeDark = DwmSetWindowAttribute(handle, DarkTitle, ref on, sizeof(int)) == 0;
            DwmSetWindowAttribute(handle, TitleColor, ref color, sizeof(int));
            AppIcon.Show(handle, isLight || !canBeDark, IsLight("SystemUsesLightTheme"));
        }

        /// <summary>For when Windows changed. The taskbar can change without the windows.</summary>
        public static void UpdateIcons()
        {
            foreach (Window window in Application.Current.Windows) ColorTitle(window);
        }

        [DllImport("dwmapi.dll")]
        static extern int DwmSetWindowAttribute(IntPtr window, int attribute, ref int value, int size);
    }

    /// <summary>One line in a list. The list only updates what changed, so the focus and the selection stay.</summary>
    sealed class Row : INotifyPropertyChanged
    {
        public string Id;
        bool isActive, isDragged;
        string badge = "", title = "", detail = "", problem = "", kind = "", icon = "", corner = "";

        public event PropertyChangedEventHandler PropertyChanged;

        /// <summary>The player indicator, such as "P1".</summary>
        public string Badge { get { return badge; } set { Set(ref badge, value, "Badge"); } }
        public string Title { get { return title; } set { Set(ref title, value, "Title"); } }
        public string Detail { get { return detail; } set { Set(ref detail, value, "Detail"); } }
        public string Problem { get { return problem; } set { Set(ref problem, value, "Problem"); } }

        /// <summary>The icon of the device itself.</summary>
        public string Kind { get { return kind; } set { Set(ref kind, value, "Kind"); } }

        /// <summary>From the icon font, see <see cref="ConnectionIcon"/>.</summary>
        public string Icon { get { return icon; } set { Set(ref icon, value, "Icon"); } }
        public string Corner { get { return corner; } set { Set(ref corner, value, "Corner"); } }

        /// <summary>Whether something is pressed on it right now.</summary>
        public bool IsActive { get { return isActive; } set { Set(ref isActive, value, "IsActive"); } }
        public bool IsDragged { get { return isDragged; } set { Set(ref isDragged, value, "IsDragged"); } }

        void Set(ref bool field, bool value, string name)
        {
            if (field == value) return;
            field = value;
            if (PropertyChanged != null) PropertyChanged(this, new PropertyChangedEventArgs(name));
        }

        void Set(ref string field, string value, string name)
        {
            value = value ?? "";
            if (field == value) return;
            field = value;
            if (PropertyChanged != null) PropertyChanged(this, new PropertyChangedEventArgs(name));
        }

        /// <summary>What screen readers say.</summary>
        public override string ToString()
        {
            return string.Join(", ", new[] { badge == "" ? "" : "Player " + badge.Substring(1), title, detail, problem }.Where(t => t != ""));
        }
    }

    /// <summary>Lets the user choose how a phone connects.</summary>
    sealed class ConnectionPicker : StackPanel
    {
        const string Up = "Use a better connection when available", Down = "Use another connection when the current one is lost";

        readonly CheckBox isAutomatic = new CheckBox { Content = "Switch automatically", HorizontalAlignment = HorizontalAlignment.Left };
        readonly CheckBox isUp = new CheckBox { Content = Wrapped(Up), HorizontalAlignment = HorizontalAlignment.Left };
        readonly CheckBox isDown = new CheckBox { Content = Wrapped(Down), HorizontalAlignment = HorizontalAlignment.Left, Margin = new Thickness(0, 12, 0, 0) };
        readonly StackPanel moves = new StackPanel { Margin = new Thickness(0, 16, 0, 0) };
        readonly Grid options = new Grid { Margin = new Thickness(0, 16, 0, 0) };
        readonly Dictionary<ConnectionMode, RadioButton> modes = new Dictionary<ConnectionMode, RadioButton>();
        readonly TextBlock note = new TextBlock { Margin = new Thickness(0, 8, 0, 0) };
        ConnectionMode? shown;
        string connection;
        bool wasClicked;

        /// <summary>Called when the user chose another mode.</summary>
        public Action<ConnectionMode> OnPick = delegate { };

        /// <summary>Called when the user chose whether it may switch up, and down.</summary>
        public Action<bool, bool> OnLet = delegate { };

        public ConnectionPicker()
        {
            var title = new TextBlock { Text = "Connection" };
            title.SetResourceReference(StyleProperty, "Heading");
            title.Margin = new Thickness(0, 0, 0, 12);
            note.SetResourceReference(StyleProperty, "Note");
            Children.Add(title);
            Children.Add(isAutomatic);
            Children.Add(note);
            Children.Add(moves);
            moves.Children.Add(isUp);
            moves.Children.Add(isDown);
            AutomationProperties.SetName(isUp, Up);
            AutomationProperties.SetName(isDown, Down);
            isUp.Click += delegate { OnLet(isUp.IsChecked == true, isDown.IsChecked == true); };
            isDown.Click += delegate { OnLet(isUp.IsChecked == true, isDown.IsChecked == true); };
            Children.Add(options);
            AddColumn("Cable", ConnectionMode.WinUsb, CableSetup.WiredNames);
            AddColumn("Wireless", ConnectionMode.WiFi, CableSetup.WirelessNames);
            // Without it, the phone stays with what it uses right now, so turning it off never interrupts a game.
            isAutomatic.Click += delegate { Pick(isAutomatic.IsChecked == true ? ConnectionMode.Automatic : ModeSync.Of(connection)); };
        }

        static TextBlock Wrapped(string text) { return new TextBlock { Text = text, TextWrapping = TextWrapping.Wrap }; }

        void AddColumn(string name, ConnectionMode first, string[] names)
        {
            var column = new StackPanel { Margin = new Thickness(options.Children.Count == 0 ? 0 : 16, 0, 0, 0) };
            var title = new TextBlock { Text = name, Margin = new Thickness(0, 0, 0, 4) };
            title.SetResourceReference(TextBlock.ForegroundProperty, "Soft");
            column.Children.Add(title);
            for (int i = 0; i < names.Length; i++)
            {
                ConnectionMode mode = first + i;
                RadioButton option = modes[mode] = new RadioButton { Content = names[i], GroupName = "Modes" };
                option.Click += delegate { Pick(mode); };
                column.Children.Add(option);
            }
            Grid.SetColumn(column, options.ColumnDefinitions.Count);
            options.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            options.Children.Add(column);
        }

        void Pick(ConnectionMode mode)
        {
            ConnectionMode? before = shown;
            wasClicked = true;
            shown = null; // The user may say no, so whatever counts then has to be shown again.
            if (mode != before) OnPick(mode);
        }

        /// <param name="current">How the phone is connected now, by its id.</param>
        /// <param name="lacksAdmin">Whether this app has no administrator rights.</param>
        public void Show(ConnectionMode mode, string current, bool mayMoveUp, bool mayMoveDown, bool lacksAdmin)
        {
            connection = current;
            foreach (var option in modes) option.Value.IsEnabled = ModeSync.IsPossible(option.Key, current, lacksAdmin);
            note.Text = mode == ConnectionMode.Automatic ? "Padoru picks the best connection."
                : "Padoru only uses the one you choose." + (modes[ConnectionMode.WinUsb].IsEnabled ? "" : " WinUSB needs administrator rights, so open Padoru again and click Yes.");
            isUp.IsChecked = mayMoveUp;
            isDown.IsChecked = mayMoveDown;
            if (mode == shown) return;
            shown = mode;
            isAutomatic.IsChecked = mode == ConnectionMode.Automatic;
            options.Show(mode != ConnectionMode.Automatic);
            moves.Show(mode == ConnectionMode.Automatic);
            if (wasClicked && options.IsVisible) Dispatcher.BeginInvoke(new Action(options.BringIntoView), DispatcherPriority.Background); // Once it has its size.
            wasClicked = false;
            foreach (var option in modes) option.Value.IsChecked = option.Key == mode;
        }
    }
}
