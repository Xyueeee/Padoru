using System;
using System.Collections.Generic;
using System.Collections.ObjectModel;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Documents;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using Microsoft.Win32;

namespace Padoru
{
    /// <summary>
    /// The app's window. It looks at the <see cref="Engine"/> a few times a second and shows what changed, so nothing that
    /// happens there has to wait for it.
    /// </summary>
    sealed class MainWindow
    {
        const int LookMs = 100, SetupMs = 3000, MenuMs = 150;
        const double AroundPad = 350, AroundPicture = 330; // What else is on those pages, in height.
        const string LogOfAll = "Everything";
        const string PhoneIcon = "\uE8EA", TabletIcon = "\uE70A", ControllerIcon = "\uE7FC"; // From Windows' own icons.

        public readonly Window Window = (Window)Ui.Load("Window");

        readonly Engine engine;
        readonly CableSetup cable;
        readonly Dialogs ask;
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly DispatcherTimer timer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(LookMs) };
        readonly FrameworkElement[] pages;
        readonly Button back;
        const int BackupsPage = 2, SettingsPage = 3, HelpPage = 4, LogPage = 5, DevicePage = 6, AddPage = 7, NetworksPage = 8; // The first ones are in the order of the menu.

        readonly ListBox tabs, devices, places, ways, deviceWaysList;
        readonly ObservableCollection<Row> deviceRows = new ObservableCollection<Row>(), placeRows = new ObservableCollection<Row>();
        readonly ObservableCollection<Row> deviceWays = new ObservableCollection<Row>();
        readonly ConnectionPicker connection = new ConnectionPicker();
        readonly PadView pad;
        readonly GuideView picture = new GuideView();
        readonly Guide[] guides = Guides.All(Environment.MachineName);
        readonly TextBox logText;
        readonly ComboBox logFilter;
        FocusWatcher focus;
        List<Place> shownPlaces = new List<Place>();
        string openDevice; // The one whose page is open, by id.
        bool isAdding; // Whether the pages for adding a phone are open.
        bool isManaging; // Whether the list of networks is open.
        Guide guide; // The one that's open there, or null while picking one.
        int step;
        string guideDevice; // The phone that the guide is for, by id, or null for a new one.
        Action leaveGuide; // Goes back to where it was opened, or null for the ways to connect.
        Topic switching; // What the selected phone still needs, or null.
        Arrival arrival; // The phone that came since the guide was opened.
        string shownLogFor;
        string[] logPhones = new string[0]; // Their ids, as in the filter, which starts with everything.
        int shownLog = -1;
        readonly LiveReader live;
        readonly RumbleTest rumble = new RumbleTest(Controllers.Rumble);
        readonly LatencyView timing;
        readonly UpdateRateView updates = new UpdateRateView();
        bool isTiming; // Whether the selected controller's test is open: latency for a phone, the update rate for others.
        readonly Settings settings = new Settings(Settings.DefaultPath);
        readonly History<View> history = new History<View>((a, b) => a.IsSame(b));
        readonly Dictionary<Topic, Expander> topics = new Dictionary<Topic, Expander>();
        readonly Dictionary<string, TextBlock> groups = new Dictionary<string, TextBlock>(); // The headings of the help.
        readonly HashSet<Topic> opened = new HashSet<Topic>(); // By the search, which also closes them.
        bool isMoving; // Whether a page is being opened again, by going back or forward.
        bool hasStarted;
        Way[] shownWays = new Way[0]; // For the phone whose page is open.
        string shownPhone; // The one whose controller is selected, by id, or null.
        bool hasPicked, isPicking; // Whether the user chose the selected controller, and whether it's being selected here right now.
        Point? dragStart;
        NetworkFacts asked; // The network that the question at the top is about, or null.
        string shownNetworks;
        volatile HashSet<string> notSetUp = new HashSet<string>(); // Phones that WinUSB isn't set up for. Replaced, never changed.
        long setupMs = -SetupMs;
        int isLookingAtSetup;

        public MainWindow()
        {
            Log.Write("Padoru " + Version + " on " + Environment.OSVersion.VersionString + (Admin.IsAdmin ? ", as administrator." : ", without administrator rights."));
            Ui.Use(settings.Look);
            if (!Admin.IsAdmin) Find<TextBlock>("LacksAdmin").Text = "Padoru has no administrator rights, so WinUSB doesn't work, and phones that were hidden can't connect over Bluetooth. Close Padoru, open it again and click Yes.";
            Ui.MatchTitle(Window);
            Ui.FadeScrollBars();
            // Large scaling leaves little room, even on a large screen.
            Window.Width = Math.Min(Window.Width, SystemParameters.WorkArea.Width);
            Window.Height = Math.Min(Window.Height, SystemParameters.WorkArea.Height);
            ask = new Dialogs(Window);
            engine = new Engine(action => Window.Dispatcher.BeginInvoke(action), ask);
            cable = new CableSetup(engine, ask);
            pad = new PadView(() => clock.ElapsedMilliseconds);

            tabs = Find<ListBox>("Tabs");
            devices = Find<ListBox>("Devices");
            places = Find<ListBox>("Places");
            ways = Find<ListBox>("Ways");
            back = Find<Button>("Back");
            logText = Find<TextBox>("LogText");
            logFilter = Find<ComboBox>("LogFilter");
            pages = new[] { "DevicesPage", "ControllersPage", "BackupsPage", "SettingsPage", "HelpPage", "LogPage", "DevicePage", "AddPage", "NetworksPage" }.Select(Find<FrameworkElement>).ToArray();
            devices.ItemsSource = deviceRows;
            places.ItemsSource = placeRows;
            for (int i = 1; i <= Players.Max; i++) placeRows.Add(new Row { Id = i.ToString(), Badge = "P" + i });
            places.SelectedIndex = 0;
            Find<ContentControl>("Pad").Content = pad.View;
            Find<ContentControl>("Keys").Content = pad.Keys;
            Find<Live>("Pad").Describe = Find<Live>("Keys").Describe = pad.Describe;
            Find<ContentControl>("Picture").Content = picture.View;
            Find<ContentControl>("PlaceConnection").Content = connection;
            deviceWaysList = Find<ListBox>("DeviceWays");
            deviceWaysList.ItemsSource = deviceWays;
            FillHelp();
            FillSettings();
            ways.ItemsSource = guides.Select(g => RowOf(g.Mode, g.Name, g.About)).ToArray();

            tabs.SelectionChanged += delegate { OpenPage(null); };
            // Clicking the page that's open leaves the pages below it.
            live = new LiveReader(Window.Dispatcher, DrawPad);
            UIElementCollection kinds = Find<WrapPanel>("Rumble").Children; // In the order of RumbleKind.
            for (int i = 0; i < kinds.Count; i++)
            {
                var kind = (RumbleKind)i;
                ((Button)kinds[i]).Click += delegate { rumble.Start(places.SelectedIndex + 1, kind); };
            }
            timing = new LatencyView(engine.Latency);
            Find<Button>("StartTest").Click += delegate { OpenTiming(); };
            WhenPicked(tabs, item =>
            {
                if (openDevice != null || isAdding || isManaging || isTiming) OpenPage(null);
                ShowMenu(false);
            });
            WhenPicked(devices, item => OpenPage(((Row)item.Content).Id));
            WhenPicked(ways, item => OpenGuide(guides[ways.ItemContainerGenerator.IndexFromContainer(item)]));
            WhenPicked(deviceWaysList, item =>
            {
                string device = openDevice;
                int picked = deviceWaysList.ItemContainerGenerator.IndexFromContainer(item);
                Place place = Opened() == null ? null : PlaceOf(Opened());
                // Nothing to explain then. How it's connected is shown and changed there.
                if (place != null && shownWays[picked].IsReady) Test(place.Connection);
                else OpenGuide(guides[picked], 0, device, () => OpenPage(device));
            });
            Find<Border>("Shade").MouseLeftButtonDown += delegate { ShowMenu(false); };
            Window.PreviewKeyDown += (sender, e) =>
            {
                bool isMenu = Find<Grid>("Menu").IsVisible;
                if (e.Key == Key.Escape && !isMenu && Find<TextBox>("Search").IsKeyboardFocused && Find<TextBox>("Search").Text != "")
                {
                    Find<TextBox>("Search").Clear();
                    e.Handled = true;
                    return;
                }
                if (e.Key != Key.Escape || !isMenu && !back.IsVisible || logFilter.IsDropDownOpen) return;
                e.Handled = true;
                if (isMenu) ShowMenu(false);
                else GoBack();
            };
            Window.PreviewMouseDown += (sender, e) =>
            {
                if (e.ChangedButton != MouseButton.XButton1 && e.ChangedButton != MouseButton.XButton2) return;
                e.Handled = true;
                Move(e.ChangedButton == MouseButton.XButton1 ? -1 : 1);
            };
            Window.PreviewKeyDown += (sender, e) =>
            {
                Key key = e.Key == Key.System ? e.SystemKey : e.Key;
                bool isAlt = Keyboard.Modifiers == ModifierKeys.Alt, isBack = key == Key.BrowserBack || isAlt && key == Key.Left;
                if (key == Key.F && Keyboard.Modifiers == ModifierKeys.Control && pages[HelpPage].IsVisible) Find<TextBox>("Search").Focus();
                else if (isBack || key == Key.BrowserForward || isAlt && key == Key.Right) Move(isBack ? -1 : 1);
                else return;
                e.Handled = true;
            };
            places.SelectionChanged += delegate
            {
                if (!isPicking) hasPicked = true;
                shownPhone = null;
                if (isTiming && !isPicking) OpenPage(null);
                else Refresh();
            };
            WhenPicked(places, item => { if (isTiming) OpenPage(null); });
            places.PreviewKeyDown += (sender, e) =>
            {
                if (e.Key != Key.System || e.SystemKey != Key.Up && e.SystemKey != Key.Down) return; // With Alt.
                e.Handled = true;
                MovePlace(e.SystemKey == Key.Up ? -1 : 1);
            };
            places.PreviewMouseLeftButtonDown += (sender, e) => dragStart = CanDrag(RowAt(places, e.OriginalSource)) ? e.GetPosition(places) : (Point?)null;
            places.PreviewMouseMove += (sender, e) => Drag(e);
            places.DragOver += (sender, e) =>
            {
                e.Effects = CanDrop(e) == 0 ? DragDropEffects.None : DragDropEffects.Move;
                e.Handled = true;
            };
            places.Drop += (sender, e) => MoveTo(CanDrop(e));
            places.GiveFeedback += delegate { MoveDragged(); };

            Window.SizeChanged += delegate { Fit(); };
            Find<ScrollViewer>("ControllerScroll").SizeChanged += delegate { Fit(); };
            Find<ScrollViewer>("AddPage").SizeChanged += delegate { Fit(); };

            Click("InstallDriver", engine.InstallDriver);
            Click("AllowNetwork", () => AnswerNetwork(true));
            Click("RefuseNetwork", () => AnswerNetwork(false));
            Click("ManageNetworks", OpenNetworks);
            Click("Licence", () => ask.Tell(DriverInstaller.Licence));
            Click("OpenMenu", () => ShowMenu(true));
            Click("CloseMenu", () => ShowMenu(false));
            Click("AddPhone", () => OpenAdding(null));
            Click("StepAction", DoStep);
            Click("PreviousStep", () => { if (arrival.Connection != null) OpenPage(null); else GoTo(step - 1); });
            Click("NextStep", () => { if (arrival.Connection != null) Test(arrival.Connection); else GoTo(step + 1); });
            Click("TurnOffCable", cable.TurnOff);
            Click("Back", GoBack);
            Click("ChangeConnection", () => { if (Opened() != null && PlaceOf(Opened()) != null) Test(PlaceOf(Opened()).Connection); });
            Find<CheckBox>("OpensApp").Click += delegate
            {
                bool opens = Find<CheckBox>("OpensApp").IsChecked == true;
                if (Opened() != null) engine.Book.LetOpen(Opened(), opens);
            };
            Click("RemoveDevice", () => { if (Opened() != null && engine.Remove(Opened())) OpenPage(null); });
            Click("MoveUp", () => MovePlace(-1));
            Click("MoveDown", () => MovePlace(1));
            Click("CopyLog", CopyLog);
            Click("ShowSwitching", () =>
            {
                if (switching != null) OpenGuide(GuideFor(switching), switching.Step, shownPhone, () => OpenPage(null));
            });
            connection.OnLet = (up, down) =>
            {
                Device device = Playing();
                if (device == null) return;
                device.Modes.Let(up, down);
                Log.Write("Chosen here: " + (up ? "uses" : "doesn't use") + " a better connection by itself, " + (down ? "uses" : "doesn't use") + " another one when it's lost.", device.Id);
            };
            connection.OnPick = mode => { if (Playing() != null) cable.Pick(Playing(), mode); };

            timer.Tick += delegate
            {
                Refresh();
                cable.Follow();
            };
            Window.ContentRendered += delegate
            {
                if (hasStarted) return;
                hasStarted = true;
                // The first time takes much longer, which is seen less now than when the page opens.
                pad.Show(XboxReport.Neutral, Enumerable.Repeat(1, Presses.Count).ToArray());
                pad.Show(XboxReport.Neutral, null);
                FrameworkElement controllers = Find<FrameworkElement>("ControllersPage");
                Visibility was = controllers.Visibility;
                controllers.Opacity = 0;
                controllers.Visibility = Visibility.Visible;
                Window.UpdateLayout();
                controllers.Visibility = was;
                controllers.Opacity = 1;
                focus = new FocusWatcher();
                engine.Start();
                timer.Start();
            };
            Window.Closing += delegate
            {
                timer.Stop();
                live.Dispose();
                rumble.Dispose();
                SystemEvents.UserPreferenceChanged -= FollowWindows;
                if (hasStarted) focus.Dispose();
                engine.Stop();
            };
            OpenPage(null);
        }

        static string Version { get { return FileVersionInfo.GetVersionInfo(typeof(MainWindow).Assembly.Location).ProductVersion; } }

        T Find<T>(string name) where T : class { return Window.Find<T>(name); }

        void Click(string button, Action action) { Find<Button>(button).Click += delegate { action(); }; }

        /// <summary>Calls this with what was clicked, or chosen with Enter or Space.</summary>
        static void WhenPicked(ListBox list, Action<ListBoxItem> action)
        {
            Action<object> pick = source =>
            {
                var element = source as DependencyObject;
                var item = element == null ? null : ItemsControl.ContainerFromElement(list, element) as ListBoxItem;
                if (item != null) action(item);
            };
            list.PreviewMouseLeftButtonUp += (sender, e) => pick(e.OriginalSource);
            list.PreviewKeyDown += (sender, e) =>
            {
                if (e.Key != Key.Enter && e.Key != Key.Space) return;
                e.Handled = true;
                pick(e.OriginalSource); // With Tab, it has the focus but isn't selected.
            };
        }

        static Row RowOf(ConnectionMode mode, string title, string detail)
        {
            string[] icon = ConnectionIcon.Of(mode);
            return new Row { Id = mode.ToString(), Title = title, Detail = detail, Icon = icon[0], Corner = icon[1] };
        }

        /// <summary>Drawings and the list of controllers grow with the window. Texts only get more room, as long lines are hard to read.</summary>
        void Fit()
        {
            Find<ColumnDefinition>("PlacesColumn").Width = new GridLength(Limit(240 + (Window.ActualWidth - 940) * 0.15, 240, 340));
            var page = Find<ScrollViewer>("ControllerScroll");
            var part = Find<StackPanel>("ControllerPart");
            if (page.ActualWidth > 0) pad.Fit(Math.Min(page.ActualWidth, part.MaxWidth) - part.Margin.Left - part.Margin.Right, page.ActualHeight - AroundPad);
            var adding = Find<ScrollViewer>("AddPage");
            if (adding.ActualHeight == 0) return;
            picture.View.MaxHeight = Limit(adding.ActualHeight - AroundPicture, 220, 300);
            Find<StackPanel>("GuidePart").MaxWidth = Math.Max(620, picture.View.MaxHeight * 520 / 220 + 32); // As wide as the drawing.
        }

        static double Limit(double value, double least, double most) { return Math.Max(least, Math.Min(most, value)); }

        void ShowMenu(bool isOpen)
        {
            var menu = Find<Grid>("Menu");
            if (menu.IsVisible == isOpen) return;
            bool hadFocus = menu.IsKeyboardFocusWithin;
            menu.Show(isOpen);
            if (!isOpen)
            {
                if (hadFocus) Find<Button>("OpenMenu").Focus();
                return;
            }
            var panel = Find<Border>("MenuPanel");
            var place = new TranslateTransform();
            panel.RenderTransform = place;
            if (SystemParameters.ClientAreaAnimation) place.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(-panel.Width, 0, TimeSpan.FromMilliseconds(MenuMs)) { EasingFunction = new CubicEase() });
            menu.UpdateLayout();
            var item = tabs.ItemContainerGenerator.ContainerFromIndex(tabs.SelectedIndex) as ListBoxItem;
            if (item != null) item.Focus();
        }

        /// <summary>A page as the user left it, for going back and forward.</summary>
        sealed class View
        {
            public int Tab, Step;
            public string Device, GuideDevice;
            public bool IsAdding, IsManaging, IsTiming;
            public Guide Guide;
            public Action Leave;

            public bool IsSame(View other)
            {
                return Tab == other.Tab && Step == other.Step && Device == other.Device && IsAdding == other.IsAdding && IsManaging == other.IsManaging && IsTiming == other.IsTiming && Guide == other.Guide;
            }
        }

        void Remember()
        {
            if (!isMoving) history.Visit(new View { Tab = Math.Max(0, tabs.SelectedIndex), Step = guide == null ? 0 : step, Device = openDevice, GuideDevice = guideDevice, IsAdding = isAdding, IsManaging = isManaging, IsTiming = isTiming, Guide = guide, Leave = leaveGuide });
        }

        /// <summary>Like in a browser, with the mouse's side buttons or Alt and an arrow.</summary>
        void Move(int by)
        {
            if (Find<Grid>("Menu").IsVisible)
            {
                ShowMenu(false);
                return;
            }
            View next = history.Move(by, v => !v.IsTiming && (v.Device == null || engine.Book.Devices.Any(d => d.Id == v.Device)) && (v.Tab != LogPage || settings.ShowsLog));
            if (next == null) return;
            isMoving = true;
            tabs.SelectedIndex = next.Tab;
            if (next.Guide != null) OpenGuide(next.Guide, next.Step, next.GuideDevice, next.Leave);
            else if (next.IsAdding) OpenAdding(null);
            else if (next.IsManaging) OpenNetworks();
            else OpenPage(next.Device);
            isMoving = false;
        }

        void GoBack()
        {
            if (guide != null && leaveGuide != null) leaveGuide();
            else if (guide != null) OpenAdding(null);
            else OpenPage(null);
        }

        /// <summary>For the selected controller.</summary>
        void OpenTiming()
        {
            isAdding = isManaging = false;
            guide = null;
            openDevice = null;
            hasPicked = true; // Another controller that joins must not take over.
            rumble.Stop();
            ShowPage(1, true);
            Find<ScrollViewer>("ControllerScroll").ScrollToTop();
        }

        void OpenNetworks()
        {
            isManaging = true;
            isAdding = false;
            guide = null;
            openDevice = null;
            ShowPage(NetworksPage);
        }

        /// <param name="device">The phone whose own page to open, or null for the page that's selected in the menu.</param>
        void OpenPage(string device)
        {
            isAdding = false;
            isManaging = false;
            guide = null;
            openDevice = device;
            if (device == null) devices.SelectedIndex = -1;
            ShowPage(device != null ? DevicePage : Math.Max(0, tabs.SelectedIndex));
        }

        /// <param name="next">Null to let the user pick one.</param>
        void OpenAdding(Guide next)
        {
            isAdding = true;
            isManaging = false;
            openDevice = null;
            guide = next;
            ways.SelectedIndex = -1;
            deviceWaysList.SelectedIndex = -1;
            ShowPage(AddPage);
        }

        Guide GuideFor(Topic topic) { return guides.First(g => g.Mode == topic.Mode); }

        void FillHelp()
        {
            var list = Find<StackPanel>("Topics");
            foreach (Topic topic in Help.All)
            {
                if (!groups.ContainsKey(topic.Group))
                {
                    var heading = groups[topic.Group] = new TextBlock { Text = topic.Group };
                    heading.SetResourceReference(FrameworkElement.StyleProperty, "Heading");
                    heading.Margin = new Thickness(12, 24, 12, 4);
                    list.Children.Add(heading);
                }
                list.Children.Add(topics[topic] = ViewOf(topic));
            }
            Find<TextBox>("Search").TextChanged += delegate { SearchHelp(); };
            Click("ClearSearch", () =>
            {
                Find<TextBox>("Search").Clear();
                Find<TextBox>("Search").Focus();
            });
        }

        /// <summary>Only shows what was searched for, and opens it if that's in the answer. That's undone once it doesn't match any more.</summary>
        void SearchHelp()
        {
            string text = Find<TextBox>("Search").Text;
            Find<TextBlock>("SearchHint").Show(text == "");
            Find<Button>("ClearSearch").Show(text != "");
            var found = new HashSet<Topic>(topics.Keys.Where(t => Help.Finds(t, text)));
            foreach (var topic in topics)
            {
                topic.Value.Show(found.Contains(topic.Key));
                bool isInside = Help.IsInAnswer(topic.Key, text);
                if (isInside && !topic.Value.IsExpanded) topic.Value.IsExpanded = opened.Add(topic.Key);
                else if (!isInside && opened.Remove(topic.Key)) topic.Value.IsExpanded = false;
            }
            foreach (var group in groups) group.Value.Show(found.Any(t => t.Group == group.Key));
            Find<TextBlock>("NothingFound").Show(found.Count == 0);
        }

        void FillSettings()
        {
            var look = Find<ComboBox>("LookChoice");
            foreach (string name in new[] { "Same as Windows", "Dark", "Light" }) look.Items.Add(name); // As in Look.
            look.SelectedIndex = (int)settings.Look;
            look.SelectionChanged += delegate
            {
                settings.Look = (Look)look.SelectedIndex;
                settings.Save();
                UseLook();
            };
            var log = Find<CheckBox>("ShowsLog");
            log.IsChecked = settings.ShowsLog;
            Find<ListBoxItem>("LogTab").Show(settings.ShowsLog);
            log.Click += delegate
            {
                settings.ShowsLog = log.IsChecked == true;
                settings.Save();
                Find<ListBoxItem>("LogTab").Show(settings.ShowsLog);
            };
            SystemEvents.UserPreferenceChanged += FollowWindows;
        }

        void FollowWindows(object sender, UserPreferenceChangedEventArgs e) { Window.Dispatcher.BeginInvoke(new Action(() => { UseLook(); Ui.UpdateIcons(); })); }

        void UseLook()
        {
            if (!Ui.Use(settings.Look)) return;
            pad.Recolor();
            timing.Recolor();
            updates.Recolor();
        }

        /// <summary>A question that opens its answer.</summary>
        Expander ViewOf(Topic topic)
        {
            var answer = new StackPanel();
            var text = new TextBlock { Visibility = Visibility.Visible }; // The style hides those without a Text, which this has none of because of the icons.
            text.SetResourceReference(FrameworkElement.StyleProperty, "Note");
            string[] parts = Help.Icon.Split(topic.Answer); // Every second one is the name of an icon.
            for (int i = 0; i < parts.Length; i++) text.Inlines.Add(i % 2 == 0 ? new Run(parts[i]) : (Inline)HelpIcon.Of(parts[i]));
            answer.Children.Add(text);
            if (topic.Mode != null)
            {
                var show = new Button { Content = "Show me how", HorizontalAlignment = HorizontalAlignment.Left, Margin = new Thickness(0, 12, 0, 0) };
                show.Click += delegate { OpenGuide(GuideFor(topic), topic.Step, null, () => OpenPage(null)); };
                answer.Children.Add(show);
            }
            return new Expander { Header = topic.Question, Content = answer };
        }

        /// <param name="first">The step to start with.</param>
        /// <param name="device">The phone that it's for, by id, or null for a new one.</param>
        /// <param name="leave">Goes back to where it was opened, or null for the ways to connect.</param>
        void OpenGuide(Guide next, int first = 0, string device = null, Action leave = null)
        {
            guideDevice = device;
            leaveGuide = leave;
            arrival = new Arrival(next, engine.Active().Select(p => p.Connection).ToArray(), engine.Book.DeviceOf, () => clock.ElapsedMilliseconds);
            step = first;
            OpenAdding(next);
        }

        void ShowPage(int page, bool isTiming = false)
        {
            this.isTiming = isTiming;
            if (!isTiming) StopTests();
            for (int i = 0; i < pages.Length; i++) pages[i].Show(i == page);
            bool isBelow = page >= DevicePage || isTiming;
            back.Show(isBelow);
            AutomationProperties.SetName(back, isTiming ? "Back to controllers" : isManaging ? "Back to settings" : guide == null ? "Back to devices" : leaveGuide == null ? "Back to the ways to connect" : "Back");
            Find<Button>("AddPhone").Show(page == 0);
            Find<Marquee>("PageTitle").Text = guide != null ? guide.Name : isTiming ? TestOf(Selected()) : new[] { "Devices", "Controllers", "Backups", "Settings", "Help", "Log", "", "Add a phone", "Networks" }[page];
            Find<Grid>("PickWay").Show(guide == null);
            Find<StackPanel>("GuidePart").Show(guide != null);
            picture.Show(guide == null ? null : guide.Steps[step].Picture);
            Refresh();
            if (isBelow) back.Focus();
            Remember();
        }

        void GoTo(int next)
        {
            step = next;
            picture.Show(guide.Steps[step].Picture);
            ShowGuide();
            Remember();
            Find<Button>(step == guide.Steps.Length - 1 ? "PreviousStep" : "NextStep").Focus(); // The one that was used can be gone.
        }

        void DoStep()
        {
            if (guide.Steps[step].Action == GuideAction.Bluetooth) Process.Start("ms-settings:bluetooth");
            else cable.SetUp(engine.Book.Devices.FirstOrDefault(d => d.Id == guideDevice));
        }

        /// <summary>Opens the controller of the phone on this connection.</summary>
        void Test(string connection)
        {
            Refresh(); // Phones that just joined can have changed places since.
            Place place = shownPlaces.FirstOrDefault(p => p.Connection == connection);
            if (place != null) places.SelectedIndex = place.Number - 1;
            if (tabs.SelectedIndex == 1) OpenPage(null);
            else tabs.SelectedIndex = 1;
        }

        void ShowGuide()
        {
            if (guide == null) return;
            string arrived = arrival.Look(engine.Active().Select(p => p.Connection).ToArray());
            GuideStep shown = guide.Steps[step];
            bool isLast = step == guide.Steps.Length - 1, isDone = arrived != null, isCable = guide.Mode == ConnectionMode.WinUsb;
            Device device = isDone ? engine.Book.Find(arrived) : null;
            string status = Advice.WithoutPlayers(engine.Status);
            if (isDone) picture.Show(guide.Mode == ConnectionMode.WiFi || guide.Mode == ConnectionMode.Bluetooth ? "Open" : "Play");
            else picture.Show(shown.Picture);
            Find<TextBlock>("StepCount").Text = isDone ? "Done" : "Step " + (step + 1) + " of " + guide.Steps.Length;
            Find<TextBlock>("StepTitle").Text = isDone ? (device == null ? "The phone" : TitleOf(device)) + " is connected" : shown.Title;
            Find<TextBlock>("StepText").Text = isDone ? "Games see an XInput (Xbox) controller now." : shown.Text;
            Find<TextBlock>("StepProblem").Text = isDone ? "" : isCable && !Admin.IsAdmin && step == 1
                ? "Padoru isn't running as administrator, so it can't use WinUSB. Close it, open it again and click Yes." : "";
            // What went wrong, or that it's busy, is only in the status.
            Find<TextBlock>("StepWaiting").Text = isDone ? "" : engine.IsChangingCable ? status : status.Contains(Engine.AllTaken) ? Engine.AllTaken : isLast ? "Waiting for the phone..." : "";
            var next = Find<Button>("NextStep");
            var action = Find<Button>("StepAction");
            action.Show(!isDone && shown.Action != GuideAction.None);
            action.Content = shown.Action == GuideAction.Bluetooth ? "Bluetooth settings" : "Set up WinUSB";
            action.IsEnabled = !cable.IsBusy && (shown.Action != GuideAction.WinUsb || Admin.IsAdmin);
            next.Show(isDone || !isLast);
            next.Content = isDone ? "Test it" : "Next";
            if (isDone || shown.Action == GuideAction.None) next.SetResourceReference(FrameworkElement.StyleProperty, "MainButton");
            else next.ClearValue(FrameworkElement.StyleProperty);
            Find<Button>("PreviousStep").Content = isDone ? "Close" : "Previous";
            Find<Button>("PreviousStep").Show(isDone || step > 0);
            Find<Button>("TurnOffCable").Show(!isDone && isCable && step == 0 && cable.IsOn);
            Find<Button>("TurnOffCable").IsEnabled = !cable.IsBusy;
        }

        Device Opened() { return openDevice == null ? null : engine.Book.Devices.FirstOrDefault(d => d.Id == openDevice); }

        Place Selected() { return shownPlaces.ElementAtOrDefault(places.SelectedIndex); }

        /// <summary>The phone at the selected place, or null.</summary>
        Device Playing()
        {
            Place place = Selected();
            return place == null || place.Kind != PlaceKind.Phone ? null : engine.Book.Find(place.Connection);
        }

        static Row RowAt(ListBox list, object source)
        {
            var element = source as DependencyObject;
            var item = element == null ? null : ItemsControl.ContainerFromElement(list, element) as ListBoxItem;
            return item == null ? null : item.Content as Row;
        }

        void Refresh()
        {
            bool isSeen = Window.WindowState != WindowState.Minimized;
            shownPlaces = Places.List(engine.Now(), engine.Others, engine.Book.DeviceOf);
            live.Follow(isSeen && pages[1].IsVisible && shownPlaces.Any(IsLive), shownPlaces.Where(p => p.Kind == PlaceKind.Other).Select(p => p.Number), IsBehindGame());
            // Setting it up needs the phone's answer, which only Padoru there can give.
            engine.IsSettingUp = guide != null && guide.Mode == ConnectionMode.WinUsb; // First, as it remembers which phones are here already.
            engine.Book.MayReturn = guide != null;
            if (!isSeen) return;
            LookAtSetup();
            ShowNetwork();
            if (pages[NetworksPage].IsVisible) ShowNetworks();
            if (pages[BackupsPage].IsVisible) ShowBackups();
            if (pages[0].IsVisible) ShowDevices();
            if (pages[1].IsVisible) ShowPlaces();
            else rumble.Stop();
            if (pages[LogPage].IsVisible) ShowLog();
            if (pages[DevicePage].IsVisible) ShowDevice();
            if (pages[AddPage].IsVisible) ShowGuide();
        }

        /// <summary>Asks about a new network, and reminds of a refused one once the user wants Wi-Fi.</summary>
        void ShowNetwork()
        {
            Device device = pages[1].IsVisible ? Playing() : pages[DevicePage].IsVisible ? Opened() : null;
            Place place = device == null ? null : PlaceOf(device);
            bool wantsWifi = guide != null && guide.Mode == ConnectionMode.WiFi || device != null && device.Modes.Mode == ConnectionMode.WiFi && (place == null || Wired.ConnectionOf(place.Connection) != "Wi-Fi");
            asked = engine.NetworkBook.ToAsk(engine.Networks, wantsWifi);
            Find<Border>("Network").Show(asked != null);
            if (asked == null) return;
            bool isNew = engine.NetworkBook.TrustOf(asked) == Trust.New;
            string name = NameOf(asked);
            SetText("NetworkTitle", isNew ? "Is " + name + " your own network?" : "Wi-Fi is off on " + (string.IsNullOrEmpty(asked.Name) ? "this network" : name));
            SetText("NetworkText", isNew ? "Phones can only find this PC over Wi-Fi if you choose Yes. On a public or shared network, choose No and use Bluetooth or a cable."
                : "You said that it isn't your own network. Bluetooth and the cable work.");
            Find<Button>("AllowNetwork").Content = isNew ? "Yes" : "Use it";
            Find<Button>("RefuseNetwork").Show(isNew);
        }

        /// <summary>Screen readers say it again whenever it's set.</summary>
        void SetText(string name, string text)
        {
            var block = Find<TextBlock>(name);
            if (block.Text != text) block.Text = text;
        }

        static string NameOf(NetworkFacts network) { return string.IsNullOrEmpty(network.Name) ? "this" : "\"" + network.Name + "\""; }

        void AnswerNetwork(bool isOwn)
        {
            if (asked == null) return;
            engine.NetworkBook.Answer(asked, isOwn);
            Refresh();
        }

        /// <summary>A switch for each network. The one that this PC is on comes first, then those from before.</summary>
        void ShowNetworks()
        {
            NetworkFacts[] here = engine.Networks.Where(n => new[] { Trust.New, Trust.Yes, Trust.No }.Contains(engine.NetworkBook.TrustOf(n))).GroupBy(n => n.Id).Select(g => g.First()).ToArray();
            KnownNetwork[] known = engine.NetworkBook.Known;
            var all = here.Select(n => new { n.Id, n.Name, IsHere = true, Known = known.FirstOrDefault(k => k.Id == n.Id) })
                .Concat(known.Where(k => here.All(n => n.Id != k.Id)).Select(k => new { k.Id, k.Name, IsHere = false, Known = k })).ToArray();
            string key = string.Join("\n", all.Select(n => n.Id + n.Name + n.IsHere + (n.Known == null ? "" : n.Known.IsAllowed.ToString())));
            if (key == shownNetworks) return;
            shownNetworks = key;
            var list = Find<StackPanel>("NetworkList");
            bool hadFocus = list.IsKeyboardFocusWithin;
            list.Children.Clear();
            foreach (var network in all) list.Children.Add(NetworkRow(network.Id, network.Name, network.IsHere, network.Known));
            Find<TextBlock>("NoNetworks").Show(all.Length == 0);
            if (hadFocus) back.Focus(); // What had it is gone.
        }

        /// <param name="known">Null if it was never added.</param>
        FrameworkElement NetworkRow(string id, string name, bool isHere, KnownNetwork known)
        {
            string title = string.IsNullOrEmpty(name) ? "Network without a name" : name;
            var texts = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            texts.Children.Add(new TextBlock { Text = title, TextWrapping = TextWrapping.Wrap });
            var note = new TextBlock { Text = known == null ? "This PC is on it now. Wi-Fi stays off here until you add it." : "This PC is on it now." };
            note.SetResourceReference(FrameworkElement.StyleProperty, "Note");
            if (isHere) texts.Children.Add(note);
            var row = new DockPanel();
            if (known == null)
            {
                var add = new Button { Content = "Add", Margin = new Thickness(16, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center };
                AutomationProperties.SetName(add, "Add " + title);
                add.Click += delegate { engine.NetworkBook.Answer(id, name, true); Refresh(); };
                DockPanel.SetDock(add, Dock.Right);
                row.Children.Add(add);
                row.Children.Add(texts);
                row.Margin = new Thickness(12);
            }
            else
            {
                var remove = new Button { Content = "\uE74D", ToolTip = "Remove", Margin = new Thickness(0, 0, 4, 0), VerticalAlignment = VerticalAlignment.Center };
                remove.SetResourceReference(FrameworkElement.StyleProperty, "IconButton");
                AutomationProperties.SetName(remove, "Remove " + title);
                remove.Click += delegate { engine.NetworkBook.Forget(id); Refresh(); };
                DockPanel.SetDock(remove, Dock.Right);
                row.Children.Add(remove);
                var allows = new CheckBox { Content = texts, IsChecked = known.IsAllowed, BorderThickness = new Thickness(0) };
                AutomationProperties.SetName(allows, "Use Wi-Fi on " + title);
                allows.SetResourceReference(FrameworkElement.StyleProperty, "SettingSwitch");
                allows.Click += delegate { engine.NetworkBook.Answer(id, name, allows.IsChecked == true); Refresh(); };
                row.Children.Add(allows);
            }
            var line = new Border { Child = row, BorderThickness = new Thickness(0, 0, 0, 1) };
            line.SetResourceReference(Border.BorderBrushProperty, "Line");
            return line;
        }

        Backup[] shownBackups;
        bool areShownLight;

        /// <summary>A row for each layout that a phone keeps here, the newest first.</summary>
        void ShowBackups()
        {
            Backup[] all = engine.Backups.All;
            if (all == shownBackups && areShownLight == Ui.IsLightNow) return;
            shownBackups = all;
            areShownLight = Ui.IsLightNow;
            var list = Find<StackPanel>("BackupList");
            bool hadFocus = list.IsKeyboardFocusWithin;
            list.Children.Clear();
            foreach (Backup backup in all) list.Children.Add(BackupRow(backup));
            Find<TextBlock>("NoBackups").Show(all.Length == 0);
            if (hadFocus) Find<Button>("OpenMenu").Focus(); // What had it is gone.
        }

        FrameworkElement BackupRow(Backup backup)
        {
            var texts = new StackPanel { VerticalAlignment = VerticalAlignment.Center };
            texts.Children.Add(new TextBlock { Text = backup.Name, TextWrapping = TextWrapping.Wrap });
            string size = backup.Size < 1000000 ? Math.Max(1, backup.Size / 1000) + " KB" : (backup.Size / 1e6).ToString("0.0", CultureInfo.InvariantCulture) + " MB";
            var note = new TextBlock { Text = Backups.TimeOf(backup).ToString("d MMM yyyy, HH:mm", CultureInfo.InvariantCulture) + ", " + size };
            note.SetResourceReference(FrameworkElement.StyleProperty, "Note");
            texts.Children.Add(note);
            var delete = new Button { Content = "\uE74D", ToolTip = "Delete", Margin = new Thickness(16, 0, 0, 0), VerticalAlignment = VerticalAlignment.Center };
            delete.SetResourceReference(FrameworkElement.StyleProperty, "IconButton");
            AutomationProperties.SetName(delete, "Delete " + backup.Name);
            delete.Click += delegate
            {
                if (!ask.Confirm("Delete the backup of \"" + backup.Name + "\"?\n\nThe layout stays on the phone. This can't be undone.", "Delete")) return;
                if (!engine.Backups.Delete(backup.Id)) ask.Tell("The backup couldn't be deleted. Another program may be using it. Try again in a moment.");
                Refresh();
            };
            DockPanel.SetDock(delete, Dock.Right);
            var row = new DockPanel { Margin = new Thickness(12, 8, 4, 8) };
            row.Children.Add(delete);
            FrameworkElement look = PictureOf(backup);
            DockPanel.SetDock(look, Dock.Left);
            row.Children.Add(look);
            row.Children.Add(texts);
            var line = new Border { Child = row, BorderThickness = new Thickness(0, 0, 0, 1) };
            line.SetResourceReference(Border.BorderBrushProperty, "Line");
            return line;
        }

        /// <summary>The same small drawing as in the phone's list of layouts. Empty for a backup from before it had one.</summary>
        FrameworkElement PictureOf(Backup backup)
        {
            const double Width = 110, Height = 50; // As on the phone.
            var place = new Border { Width = Width, Height = Height, Margin = new Thickness(0, 0, 16, 0), VerticalAlignment = VerticalAlignment.Center };
            byte[] file = engine.Backups.PreviewOf(backup.Id, Ui.IsLightNow);
            if (file != null)
                try
                {
                    var image = new BitmapImage();
                    image.BeginInit();
                    image.CacheOption = BitmapCacheOption.OnLoad;
                    image.StreamSource = new MemoryStream(file);
                    image.DecodePixelWidth = 352; // It comes from a phone, so it could be anything.
                    image.EndInit();
                    var picture = new Image { Source = image, Stretch = Stretch.Uniform };
                    RenderOptions.SetBitmapScalingMode(picture, BitmapScalingMode.HighQuality); // Or thin lines break up.
                    place.Child = picture;
                    return place;
                }
                catch (Exception e) // Whatever Windows makes of a file that isn't a picture.
                {
                    Log.Write("Couldn't show a backup's picture: " + e.Message);
                }
            place.BorderThickness = new Thickness(1);
            place.SetResourceReference(Border.BorderBrushProperty, "Line");
            place.SetResourceReference(Border.CornerRadiusProperty, "Round");
            place.ToolTip = "Back it up again to see it here";
            return place;
        }

        /// <summary>Asks Windows now and then which phones aren't set up for WinUSB. That can take long, so not here.</summary>
        void LookAtSetup()
        {
            if (clock.ElapsedMilliseconds - setupMs < SetupMs || cable.IsBusy || Interlocked.Exchange(ref isLookingAtSetup, 1) == 1) return;
            setupMs = clock.ElapsedMilliseconds;
            Device[] all = engine.Book.Devices;
            ThreadPool.QueueUserWorkItem(delegate
            {
                try
                {
                    notSetUp = new HashSet<string>(all.Where(d => d.Serial != null && !UsbSetup.IsSetUp(d.Serial)).Select(d => d.Id));
                }
                catch (Exception e) // Windows' device list can change at any time. The next look may work.
                {
                    Log.Write("USB setup: " + e.Message);
                }
                isLookingAtSetup = 0;
            });
        }

        void ShowDevices()
        {
            string[] status = Advice.WithoutPlayers(engine.Status).Split(new[] { '\n' }, 2);
            Find<TextBlock>("Status").Text = status[0];
            Find<TextBlock>("StatusMore").Text = status.Length > 1 ? status[1] : "";
            Find<WrapPanel>("Driver").Show(engine.NeedsDriver);
            Device[] all = engine.Book.Devices.OrderBy(d => PlaceOf(d) == null).ToArray(); // Those that are connected first.
            for (int i = deviceRows.Count - 1; i >= 0; i--) if (all.All(d => d.Id != deviceRows[i].Id)) deviceRows.RemoveAt(i);
            for (int i = 0; i < all.Length; i++)
            {
                Row row = deviceRows.FirstOrDefault(r => r.Id == all[i].Id);
                if (row == null) deviceRows.Insert(i, row = new Row { Id = all[i].Id });
                else if (deviceRows.IndexOf(row) != i) deviceRows.Move(deviceRows.IndexOf(row), i);
                Place place = PlaceOf(all[i]);
                row.Title = TitleOf(all[i]);
                row.Kind = IconOf(all[i]);
                row.Detail = StateOf(all[i], place);
                string[] icon = ConnectionIcon.Of(place == null ? null : place.Connection, all[i].Modes.Mode);
                row.Icon = icon[0];
                row.Corner = icon[1];
                // Its page also says how to connect, and what else it could use.
                bool isFine = place == null || all[i].Modes.Mode == ConnectionMode.Automatic;
                row.Problem = isFine && !engine.IsStuck(all[i]) ? "" : AdviceFor(all[i], place);
            }
            devices.Show(all.Length > 0);
        }

        Place PlaceOf(Device device) { return shownPlaces.FirstOrDefault(p => p.Kind == PlaceKind.Phone && p.Device == device.Id); }

        static string IconOf(Device device) { return device != null && device.IsTablet ? TabletIcon : PhoneIcon; }

        /// <summary>Two phones can have the same name. Their number stays, whatever their order is.</summary>
        string TitleOf(Device device)
        {
            string name = Engine.NameOf(device);
            int same = engine.Book.Devices.Count(d => Engine.NameOf(d) == name && string.CompareOrdinal(d.Id, device.Id) < 0);
            return same == 0 ? name : name + ", " + (same + 1);
        }

        static string StateOf(Device device, Place place)
        {
            return place != null ? Wired.ConnectionOf(place.Connection) + (device.Modes.Mode == ConnectionMode.Automatic ? ", chosen automatically" : "")
                : device.Modes.Mode == ConnectionMode.Plain ? "DirectInput" : "Not connected";
        }

        string AdviceFor(Device device, Place place)
        {
            return Advice.For(device.Modes.Mode, place == null ? null : Wired.ConnectionOf(place.Connection), engine.IsStuck(device), cable.IsLate(device),
                notSetUp.Contains(device.Id) && (place == null || engine.IsNewOnCable));
        }

        void ShowDevice()
        {
            Device device = Opened();
            if (device == null)
            {
                OpenPage(null); // It was removed, here or on the phone.
                return;
            }
            Place place = PlaceOf(device);
            ConnectionMode mode = device.Modes.Mode;
            Find<Marquee>("PageTitle").Text = TitleOf(device);
            Find<TextBlock>("DeviceState").Text = place != null ? "Connected as P" + place.Number + "." : StateOf(device, null) + ".";
            Find<TextBlock>("DeviceMode").Text = mode == ConnectionMode.Automatic ? "Switches automatically." : "Only uses " + CableSetup.NameOf(mode).Split(new[] { ", " }, StringSplitOptions.None)[1] + ".";
            if (place == null) Find<TextBlock>("DeviceMode").Text += " To change that, tap the top of the screen in Padoru on the phone.";
            Find<TextBlock>("DeviceProblem").Text = AdviceFor(device, place) ?? "";
            Way[] all = Ways.Of(engine.IsPaired(device.Id), device.Bluetooth != null || engine.Book.WasOn(device.Id, Wired.BluetoothPrefix), device.Serial == null ? (bool?)null : !notSetUp.Contains(device.Id),
                place == null ? null : place.Connection);
            shownWays = all;
            for (int i = deviceWays.Count; i < all.Length; i++) deviceWays.Add(RowOf(all[i].Mode, all[i].Name, ""));
            for (int i = 0; i < all.Length; i++) deviceWays[i].Detail = all[i].State;
            Find<Button>("ChangeConnection").Show(place != null);
            Find<Button>("RemoveDevice").IsEnabled = !cable.IsBusy;
            // Other ways to use the cable never open it.
            var opens = Find<CheckBox>("OpensApp");
            bool isOnlyWay = mode == ConnectionMode.WinUsb || !engine.HasOtherWay(device);
            opens.Show(mode == ConnectionMode.WinUsb || mode == ConnectionMode.Automatic);
            opens.IsEnabled = !isOnlyWay;
            opens.IsChecked = isOnlyWay || device.OpensApp;
            Find<TextBlock>("OpensAppNote").Text = isOnlyWay ? "Always on, as it only uses the cable. Pair it over Wi-Fi and let it switch automatically to change this."
                : "If off, open it yourself. It connects over Wi-Fi or Bluetooth, then moves to the cable.";
        }

        void ShowPlaces()
        {
            for (int i = 0; i < placeRows.Count; i++)
            {
                Place place = shownPlaces[i];
                Device device = place.Connection == null ? null : engine.Book.Find(place.Connection);
                if (!IsLive(place)) placeRows[i].IsActive = false;
                placeRows[i].Title = place.Kind == PlaceKind.Phone ? device == null ? "Phone" : TitleOf(device) : place.Kind == PlaceKind.Other ? place.Name : "Free";
                placeRows[i].Detail = place.Kind == PlaceKind.Phone ? Wired.ConnectionOf(place.Connection) : place.Kind == PlaceKind.Other ? "External controller"
                    : place.Number == engine.Target ? "Moving here..." : place.Kind == PlaceKind.Ready ? "Ready for a phone" : "";
                placeRows[i].Icon = place.Kind == PlaceKind.Phone ? IconOf(device) : place.Kind == PlaceKind.Other ? ControllerIcon : "";
                placeRows[i].Corner = place.Kind == PlaceKind.Phone ? ConnectionIcon.Of(place.Connection, ConnectionMode.Automatic)[0] : "";
            }
            Place first = shownPlaces.FirstOrDefault(p => p.Kind == PlaceKind.Phone) ?? shownPlaces.FirstOrDefault(IsLive);
            Place moved = shownPhone == null ? null : shownPlaces.FirstOrDefault(p => PhoneOf(p) == shownPhone);
            if (moved != null && moved.Number != places.SelectedIndex + 1)
            {
                bool hadFocus = places.IsKeyboardFocusWithin;
                Pick(moved); // Stays with the phone, not with the number.
                var item = places.ItemContainerGenerator.ContainerFromIndex(places.SelectedIndex) as ListBoxItem;
                if (hadFocus && item != null) item.Focus();
            }
            else if (!hasPicked && first != null && Selected().Kind != PlaceKind.Phone)
            {
                Pick(first); // Phones first, as they have more to choose here.
            }
            Place selected = Selected();
            shownPhone = PhoneOf(selected); // It can have joined since the place was selected.
            Find<Button>("MoveUp").IsEnabled = selected != null && selected.CanMoveUp;
            Find<Button>("MoveDown").IsEnabled = selected != null && selected.CanMoveDown;
            if (isTiming && !IsLive(selected))
            {
                OpenPage(null); // It left, or a free place was selected.
                return;
            }
            Find<StackPanel>("Live").Show(IsLive(selected) && !isTiming);
            Find<ContentControl>("Timing").Show(isTiming);
            Find<TextBlock>("PlaceState").Show(!isTiming);
            if (selected == null) return;
            if (isTiming) ShowTest(selected);
            Find<Marquee>("PlaceName").Text = placeRows[places.SelectedIndex].Title;
            Find<TextBlock>("PlaceState").Text = selected.Kind == PlaceKind.Phone ? "Press a button or move a stick to test this controller."
                : selected.Kind == PlaceKind.Other ? "Press a button or move a stick to test this controller. Only Windows can change which player it is."
                : selected.Kind == PlaceKind.Ready ? "Games see a controller here already. The next phone gets it."
                : "The next phone or controller can get this place.";
            Find<TextBlock>("RumbleNote").Text = selected.Kind == PlaceKind.Phone ? "No rumble? On the phone, check Game rumble in the options of the active layout. Padoru v1.5 or later is required."
                : "No rumble? Not every controller supports it.";
            Find<TextBlock>("TestTitle").Text = TestOf(selected);
            Find<Button>("StartTest").Content = "Test " + TestOf(selected).ToLowerInvariant();
            Find<TextBlock>("TestAbout").Text = selected.Kind == PlaceKind.Phone ? "Press buttons on this controller and see how long they take to reach games."
                : "Move a stick and see how often this controller sends something new.";
            Device playing = Playing();
            connection.IsEnabled = !cable.IsBusy;
            connection.Show(playing != null);
            if (playing != null) connection.Show(playing.Modes.Mode, selected.Connection, playing.Modes.MayMoveUp, playing.Modes.MayMoveDown, !Admin.IsAdmin);
            ShowSwitching(playing == null ? null : Help.Switching(playing.Modes.Mode, selected.Connection, engine.IsPaired(playing.Id), !notSetUp.Contains(playing.Id)));
        }

        /// <summary>Selects this one without the user.</summary>
        void Pick(Place place)
        {
            isPicking = true;
            places.SelectedIndex = place.Number - 1;
            isPicking = false;
        }

        /// <summary>Only Padoru on a phone can say when something was touched.</summary>
        static string TestOf(Place place) { return place == null || place.Kind == PlaceKind.Phone ? "Latency" : "Update rate"; }

        void ShowTest(Place of)
        {
            bool isPhone = of.Kind == PlaceKind.Phone;
            Find<Marquee>("PageTitle").Text = TestOf(of);
            Find<ContentControl>("Timing").Content = isPhone ? timing.View : updates.View;
            if (isPhone)
            {
                updates.Stop();
                timing.Follow(of.Connection);
            }
            else
            {
                engine.Latency.Stop();
                updates.Follow(of.Number, of.Name);
            }
        }

        void StopTests()
        {
            engine.Latency.Stop();
            updates.Stop();
        }

        /// <param name="what">What the selected phone still needs, or null.</param>
        void ShowSwitching(Topic what)
        {
            bool isNew = what != null && (switching == null || switching.Answer != what.Answer);
            switching = what;
            var box = Find<Border>("Switching");
            box.Show(what != null);
            if (!isNew) return;
            Find<TextBlock>("SwitchingTitle").Text = what.Question;
            Find<TextBlock>("SwitchingText").Text = what.Answer;
            Window.Dispatcher.BeginInvoke(new Action(() => box.BringIntoView(new Rect(0, 0, box.ActualWidth, box.ActualHeight + 20))), DispatcherPriority.Background); // Once it has its size.
        }

        string PhoneOf(Place place) { return place == null || place.Kind != PlaceKind.Phone ? null : engine.Book.DeviceOf(place.Connection); }

        void MovePlace(int by)
        {
            Place selected = Selected();
            if (selected == null || (by < 0 ? !selected.CanMoveUp : !selected.CanMoveDown)) return;
            List<Place> open = shownPlaces.Where(p => p.Kind != PlaceKind.Other).ToList();
            MoveTo(open[open.IndexOf(selected) + by].Number);
        }

        void MoveTo(int number)
        {
            Place selected = Selected();
            if (number != 0 && selected != null && engine.Move(selected.Number, number)) Refresh();
        }

        /// <summary>Only phones can change places.</summary>
        bool CanDrag(Row row) { return row != null && shownPlaces[placeRows.IndexOf(row)].Kind == PlaceKind.Phone; }

        void Drag(MouseEventArgs e)
        {
            if (e.LeftButton != MouseButtonState.Pressed) dragStart = null;
            else if (places.IsMouseCaptured) places.ReleaseMouseCapture(); // Or every row under the mouse would be selected.
            Place selected = Selected();
            if (dragStart == null || selected == null || selected.Kind != PlaceKind.Phone) return;
            Vector moved = e.GetPosition(places) - dragStart.Value;
            if (Math.Abs(moved.Y) < SystemParameters.MinimumVerticalDragDistance && Math.Abs(moved.X) < SystemParameters.MinimumHorizontalDragDistance) return;
            dragStart = null;
            Row row = placeRows[places.SelectedIndex];
            var dragged = Find<Border>("Dragged");
            Find<ContentControl>("DraggedRow").Content = new Row { Title = row.Title, Detail = row.Detail, Icon = row.Icon, Corner = row.Corner, IsActive = true };
            row.IsDragged = true;
            MoveDragged();
            dragged.Show(true);
            try
            {
                DragDrop.DoDragDrop(places, row, DragDropEffects.Move); // Until it's dropped.
            }
            finally
            {
                dragged.Show(false);
                row.IsDragged = false;
            }
        }

        /// <summary>Windows says nothing about the mouse while something is dragged, so this asks.</summary>
        void MoveDragged()
        {
            const int beside = 16;
            NativePoint mouse;
            if (!GetCursorPos(out mouse)) return;
            Point at = Find<Canvas>("Over").PointFromScreen(new Point(mouse.X, mouse.Y));
            Canvas.SetLeft(Find<Border>("Dragged"), at.X + beside);
            Canvas.SetTop(Find<Border>("Dragged"), at.Y + beside);
        }

        [StructLayout(LayoutKind.Sequential)]
        struct NativeRect
        {
            public int Left, Top, Right, Bottom;
        }

        [DllImport("user32.dll")]
        static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")]
        static extern IntPtr GetShellWindow();
        [DllImport("user32.dll")]
        static extern bool GetWindowRect(IntPtr window, out NativeRect at);

        [StructLayout(LayoutKind.Sequential)]
        struct NativePoint
        {
            public int X, Y;
        }

        [DllImport("user32.dll")]
        static extern bool GetCursorPos(out NativePoint point);

        /// <summary>Returns the number of the place under the mouse, or 0 if the phone can't go there.</summary>
        int CanDrop(DragEventArgs e)
        {
            Row row = RowAt(places, e.OriginalSource);
            Place target = row == null || !e.Data.GetDataPresent(typeof(Row)) ? null : shownPlaces[placeRows.IndexOf(row)];
            return target == null || target == Selected() || target.Kind == PlaceKind.Other ? 0 : target.Number;
        }

        /// <summary>Whether there's a controller to show at this place, a phone or a real one.</summary>
        static bool IsLive(Place place) { return place != null && (place.Kind == PlaceKind.Phone || place.Kind == PlaceKind.Other); }

        /// <summary>Whether something else fills the screen, such as a game, which needs the processor more.</summary>
        bool IsBehindGame()
        {
            IntPtr front = GetForegroundWindow();
            NativeRect at;
            if (Window.IsActive || front == IntPtr.Zero || front == GetShellWindow() || !GetWindowRect(front, out at)) return false;
            System.Drawing.Rectangle screen = System.Windows.Forms.Screen.FromHandle(front).Bounds;
            return at.Left <= screen.Left && at.Top <= screen.Top && at.Right >= screen.Right && at.Bottom >= screen.Bottom;
        }

        /// <summary>Draws the live controller.</summary>
        /// <param name="real">What games see of the controllers that aren't Padoru's, by place.</param>
        void DrawPad(byte[][] real)
        {
            foreach (Place place in shownPlaces.Where(IsLive))
            {
                byte[] own = real[place.Number - 1];
                placeRows[place.Number - 1].IsActive = place.Kind == PlaceKind.Other ? own != null && XboxReport.IsUsed(own) : engine.IsUsed(place.Number);
            }
            if (isTiming)
            {
                if (Selected().Kind == PlaceKind.Phone) timing.Draw();
                else updates.Draw();
                return;
            }
            if (!IsLive(Selected())) return;
            int[] presses;
            byte[] state = engine.Look(places.SelectedIndex + 1, out presses) ?? real[places.SelectedIndex]; // The second isn't one of Padoru's.
            pad.Show(state ?? XboxReport.Neutral, presses);
        }

        void ShowLog()
        {
            Device[] all = engine.Book.Devices;
            string[] names = all.Select(TitleOf).ToArray();
            if (!logFilter.IsDropDownOpen && !logFilter.Items.Cast<string>().SequenceEqual(new[] { LogOfAll }.Concat(names)))
            {
                string before = LogPhone();
                logPhones = all.Select(d => d.Id).ToArray();
                logFilter.Items.Clear();
                logFilter.Items.Add(LogOfAll);
                foreach (string name in names) logFilter.Items.Add(name);
                logFilter.SelectedIndex = Array.IndexOf(logPhones, before) + 1;
            }
            string phone = LogPhone();
            if (shownLog == Log.Version && phone == shownLogFor) return;
            bool isAtEnd = phone != shownLogFor || logText.VerticalOffset + logText.ViewportHeight >= logText.ExtentHeight - 1;
            shownLog = Log.Version;
            shownLogFor = phone;
            logText.Text = Log.TextOf(phone);
            if (isAtEnd) logText.ScrollToEnd(); // Or it would jump away from what the user is reading.
        }

        /// <summary>The phone that the log is about, or null for everything.</summary>
        string LogPhone() { return logPhones.ElementAtOrDefault(logFilter.SelectedIndex - 1); }

        void CopyLog()
        {
            try
            {
                Clipboard.SetText(Log.TextOf(LogPhone()));
            }
            catch (ExternalException) // Another program is using the clipboard.
            {
                ask.Tell("The clipboard is busy. Try again in a moment.");
            }
        }
    }
}
