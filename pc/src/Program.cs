using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace Padoru
{
    static class Program
    {
        const string MutexName = "PadoruPcApp";

        static bool IsRunning()
        {
            try
            {
                using (Mutex.OpenExisting(MutexName)) return true;
            }
            catch (WaitHandleCannotBeOpenedException)
            {
                return false;
            }
            catch (UnauthorizedAccessException) // It runs as administrator, and this one doesn't.
            {
                return true;
            }
        }

        [STAThread]
        static int Main(string[] arguments)
        {
            UsbSetup.Result? done = UsbSetup.Handle(arguments);
            if (done != null) return (int)done;

            if (IsRunning())
            {
                MessageBox.Show("Padoru is already running.", "Padoru");
                return 0;
            }
            if (!Admin.IsAdmin)
                using (Process elevated = Admin.Start("")) // If the user says no, this one carries on without.
                    if (elevated != null) return 0;

            bool first;
            using (new Mutex(true, MutexName, out first))
            {
                if (!first) return 0; // Another one started while the user was being asked.
                Application.EnableVisualStyles();
                Wired.Load();
                ModeSync.Load();
                Application.Run(new MainWindow());
                return 0;
            }
        }
    }

    sealed class MainWindow : Form
    {
        const int SettleMs = 700, TellMs = 1000, MaxTells = 5;
        const int LookMs = 1000; // For another phone on Bluetooth, while one is in use.
        const int SilentMs = 3000; // A phone that's still there repeats itself much more often.
        static readonly Color Background = Color.FromArgb(0x1B, 0x0D, 0x10), Foreground = Color.FromArgb(0xFF, 0xF6, 0xF0);
        const string PlugIn = "Plug in the phone and unlock it, then click Retry. If it still isn't found, turn off USB Tethering on the phone, tap its USB notification and choose File transfer.";
        const string StopTethering = "The phone is still using USB Tethering, which only the phone can turn off.\n\n1. Turn off USB Tethering on the phone.\n"
            + "2. Tap the phone's USB notification and choose File transfer.\n3. Click Retry.";
        const string SamePhone = "Another \"{0}\" is already paired. Is it the same phone, for example after reinstalling the app? Yes removes the old one from the list.";
        const string TurnOnUsb = "Use \"{0}\" with the cable?\n\nWindows will ask for permission once. The phone will ask to open Padoru, "
            + "so tick Always and tap OK there. After that, just plug it in.\n\nThis PC then uses the phone's USB connection only for Padoru, whichever USB mode it's in. To open its files here, turn this off again.";
        const string UsbIsOff = "WinUSB is off. To open the phone's files, swipe down on the phone, tap its USB notification and choose File transfer. "
            + "Android only lets you change the USB mode yourself.";
        const string UseMidi = "Open Padoru on the phone. If it doesn't connect by itself, tap the phone's USB notification and choose MIDI. Some phones "
            + "only list it in Android's developer options.\n\nIf that doesn't work either, choose File transfer first, then MIDI again.";
        const string UseTethering = "Turn on USB Tethering on the phone, then go back to Padoru. If its settings didn't open by themselves, tap the text at the "
            + "top of Padoru and choose \"Turn on USB Tethering\".\n\nIt uses the same pairing as Wi-Fi, so the first time, compare the code on both and allow the phone here. "
            + "This PC may use the phone's internet while it's on.";
        const string NoId = "0000000000000000"; // Only Wi-Fi needs a real one.
        const string TurnOffUsb = "Turn off WinUSB for every phone? You can then open their files on this PC again.";

        readonly Label status = new Label { Dock = DockStyle.Top, Height = 84, TextAlign = ContentAlignment.MiddleCenter };
        readonly Label input = new Label { Dock = DockStyle.Top, Height = 40, TextAlign = ContentAlignment.TopCenter, AutoEllipsis = true };
        readonly System.Windows.Forms.Timer inputTimer = new System.Windows.Forms.Timer { Interval = 60 };
        readonly Label phonesTitle = new Label { Text = "Phones paired for Wi-Fi and USB Tethering", Dock = DockStyle.Top, Height = 32 };
        readonly PhoneList phones = new PhoneList { Dock = DockStyle.Fill };
        readonly LinkLabel bluetoothSettings = new LinkLabel
        {
            Text = "Pair or remove phones on Bluetooth", Dock = DockStyle.Bottom, AutoSize = true, LinkColor = Color.White
        };
        readonly LinkLabel usbOn = new LinkLabel
        {
            Text = "Set up a phone for WinUSB", Dock = DockStyle.Bottom, AutoSize = true, LinkColor = Color.White
        };
        readonly LinkLabel usbOff = new LinkLabel
        {
            Text = "Turn off WinUSB, to open phones' files again", Dock = DockStyle.Bottom, AutoSize = true, LinkColor = Color.White
        };
        readonly ComboBox kind = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 105, AccessibleName = "Connection" };
        readonly ComboBox option = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 235, AccessibleName = "Type of connection" };
        readonly Label chosen = new Label { AutoSize = true, Margin = new Padding(6, 7, 0, 0) }; // Instead of the options while it's automatic.
        readonly FlowLayoutPanel modePanel = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, Margin = Padding.Empty };
        readonly Label adminNote = new Label
        {
            Text = "Not running as administrator. Everything works, but setting up or turning off WinUSB needs it, and will ask again.",
            Dock = DockStyle.Bottom, Height = 64
        };
        readonly TabControl tabs = new TabControl { Dock = DockStyle.Fill };
        readonly TabPage main = Page("Controller"), logPage = Page("Log");
        readonly TextBox log = new TextBox
        {
            Dock = DockStyle.Fill, Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Vertical,
            BackColor = Background, ForeColor = Foreground, BorderStyle = BorderStyle.None, Font = new Font("Consolas", 9)
        };
        readonly Button copyLog = new Button { Text = "Copy log", Dock = DockStyle.Bottom, AutoSize = true, FlatStyle = FlatStyle.Flat };
        int shownLog;
        readonly Button install = new Button { Text = "Install driver", AutoSize = true, FlatStyle = FlatStyle.Flat };
        readonly LinkLabel licence = new LinkLabel { Text = "Licence", AutoSize = true, LinkColor = Color.White };
        readonly FlowLayoutPanel driverPanel = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, Visible = false };
        Thread worker;
        volatile string connected; // The id of the phone in use.
        volatile byte[] latest; // What the virtual controller last got.
        byte[] unseen; // The last press since the window looked, as a quick tap can be over by then.
        volatile Pairings pairings;
        volatile WifiHost host;
        volatile WifiLink wifi;
        volatile string described; // The last status about which phone is connected.
        volatile UsbPhones usb;
        volatile MidiPhones midi;
        volatile bool settingUpUsb;
        volatile Exception wifiFailure;
        // Only used by the window's own thread:
        ConnectionMode? beforeAdopted, adoptedMode;
        readonly Stopwatch sinceAdopted = Stopwatch.StartNew();
        string shownMode;
        bool isAsking; // A question about the cable is open.
        FocusWatcher focus;
        CodeDialog question; // Open right now, about the phone with this id:
        string questionId;
        string lastStatus; // Only used while holding status.
        volatile bool closing;

        public MainWindow()
        {
            Text = "Padoru";
            Font = new Font("Segoe UI", 11);
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(480, 500);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            Log.Write("Padoru " + Application.ProductVersion + " on " + Environment.OSVersion.VersionString
                + (Admin.IsAdmin ? ", as administrator." : ", without administrator rights."));
            status.Text = "Starting...";
            phonesTitle.Font = new Font(Font, FontStyle.Bold);
            phones.Unpair += Unpair;
            bluetoothSettings.LinkClicked += delegate { Process.Start("ms-settings:bluetooth"); };
            // What's docked to an edge has to come after what fills the rest.
            main.Controls.Add(phones);
            main.Controls.Add(phonesTitle);
            main.Controls.Add(input);
            main.Controls.Add(status);
            main.Controls.Add(bluetoothSettings);
            usbOn.LinkClicked += delegate { SetUpUsb(); };
            usbOff.LinkClicked += delegate
            {
                if (Confirm(TurnOffUsb)) ChangeUsb("Turning off WinUSB...", UsbSetup.TurnOff, CableNext.Files, UsbIsOff);
            };
            kind.Items.AddRange(new object[] { "Automatic", "Wired", "Wireless" });
            kind.SelectionChangeCommitted += delegate { PickKind(); };
            option.SelectionChangeCommitted += delegate { PickOption(); };
            modePanel.Controls.Add(new Label { Text = "Connection:", AutoSize = true, Margin = new Padding(0, 7, 6, 0) });
            modePanel.Controls.Add(kind);
            modePanel.Controls.Add(option);
            modePanel.Controls.Add(chosen);
            ModeSync.Current.OnAdopted = before => BeginInvoke((Action)(() =>
            {
                if (beforeAdopted == null) beforeAdopted = before;
                adoptedMode = null; // Waits again, as another change may follow.
                if (!isAsking && !settingUpUsb) ShowMode();
            }));
            main.Controls.Add(modePanel);
            main.Controls.Add(usbOn);
            main.Controls.Add(usbOff);
            usbOff.Visible = UsbSetup.IsOn;
            ShowMode();
            if (!Admin.IsAdmin) main.Controls.Add(adminNote);

            licence.Margin = new Padding(12, 9, 0, 0);
            driverPanel.Controls.Add(install);
            driverPanel.Controls.Add(licence);
            main.Controls.Add(driverPanel);
            logPage.Controls.Add(log);
            logPage.Controls.Add(copyLog);
            copyLog.Click += delegate { Clipboard.SetText(Log.Text); };
            tabs.TabPages.Add(main);
            tabs.TabPages.Add(logPage);
            Controls.Add(tabs);
            install.Click += delegate { InstallDriver(); };
            licence.LinkClicked += delegate { MessageBox.Show(this, DriverInstaller.Licence, "ViGEmBus licence"); };

            // Input can come faster than it's worth drawing, so this only looks now and then.
            inputTimer.Tick += delegate
            {
                ShowInput();
                ShowLog();
                if (beforeAdopted != null && !isAsking && !settingUpUsb) FollowPhone();
            };
            inputTimer.Start();
            Shown += delegate
            {
                focus = new FocusWatcher();
                StartWorker(Run);
            };
            FormClosing += delegate
            {
                closing = true;
                if (focus != null) focus.Dispose();
                // Gives the worker time to unplug the virtual controller.
                if (worker != null && worker.IsAlive) worker.Join(3000);
            };
        }

        /// <summary>Shows that input arrives. Games and websites can ignore it while they aren't the window in front.</summary>
        void ShowInput()
        {
            byte[] report = Interlocked.Exchange(ref unseen, null) ?? latest;
            string pressed = report == null ? "" : XboxReport.Pressed(report);
            string phone = connected;
            chosen.Text = phone == null ? "Nothing connected yet" : "Using " + Wired.ConnectionOf(phone);
            input.Text = phone == null ? "" : pressed == "" ? "Press something on the phone to test it." : "Pressed: " + pressed;
        }

        static TabPage Page(string title)
        {
            return new TabPage(title) { BackColor = Background, ForeColor = Foreground, Padding = new Padding(12) };
        }

        void ShowLog()
        {
            if (tabs.SelectedTab != logPage || shownLog == Log.Version) return;
            shownLog = Log.Version;
            log.Text = Log.Text;
            log.Select(log.TextLength, 0);
            log.ScrollToCaret();
        }

        void StartWorker(ThreadStart work)
        {
            worker = new Thread(work) { IsBackground = true, Priority = ThreadPriority.AboveNormal };
            worker.Start();
        }

        void InstallDriver()
        {
            driverPanel.Visible = false;
            StartWorker(delegate
            {
                SetStatus("Installing the driver...\nFollow the steps in its window.");
                try
                {
                    using (var installer = new DriverInstaller()) installer.Run();
                }
                catch (Exception e)
                {
                    SetStatus("Couldn't install the driver.\n" + e.Message);
                    ShowDriverPanel();
                    return;
                }
                Run(); // Asks again if the driver still isn't there.
            });
        }

        void ShowDriverPanel()
        {
            if (!closing) BeginInvoke((Action)(() => driverPanel.Visible = true));
        }

        void Run()
        {
            while (!closing)
            {
                try
                {
                    Play();
                    continue; // Closing, or the kind of controller changed.
                }
                catch (DriverMissingException)
                {
                    SetStatus("Padoru needs the ViGEmBus driver to act as an Xbox controller. You only install it once.");
                    ShowDriverPanel();
                    return;
                }
                catch (Exception e)
                {
                    connected = null;
                    SetStatus("The virtual Xbox controller isn't working. Trying again...\n" + e.Message);
                    RefreshPhones();
                }
                Pause(30);
            }
        }

        void Pause(int tenths)
        {
            for (int i = 0; i < tenths && !closing; i++) Thread.Sleep(100);
        }

        void Play()
        {
            wifiFailure = null;
            // As a plain controller, a second one that does nothing would only confuse games.
            bool isPlain = IsPlain;
            if (!isPlain) SetStatus("Starting the virtual Xbox controller...");
            // Stays plugged in while the phone reconnects, because many games cope badly with losing a controller.
            using (VirtualXbox xbox = isPlain ? null : new VirtualXbox(() => closing))
            {
                Stopwatch clock = Stopwatch.StartNew();
                Func<byte[], bool> send = state =>
                {
                    bool sent = xbox == null || xbox.Send(state);
                    if (sent)
                    {
                        latest = state;
                        if (XboxReport.Pressed(state) != "") Interlocked.Exchange(ref unseen, state);
                    }
                    return sent;
                };
                string last = null;
                var pad = new SharedPad(send, phone =>
                {
                    // Not "another phone", as over Bluetooth it can't tell.
                    if (phone != null && last != null && ModeSync.Current.DeviceOf(phone) != ModeSync.Current.DeviceOf(last))
                        Log.Write("A newer connection took over.");
                    last = phone;
                    connected = phone;
                    Describe();
                    RefreshPhones();
                }, () => clock.ElapsedMilliseconds);
                // What isn't allowed counts as gone, so a connection that's no longer wanted lets go at once.
                Action<string, byte[]> report = (phone, input) =>
                {
                    if (input != null && pad.IsStarting(phone)) ModeSync.Current.Follow(phone);
                    pad.Report(phone, input, ModeSync.Allows(ModeSync.Current.Mode, phone));
                };
                ModeSync.Current.IsReplaced = phone => pad.IsReplaced(phone, ModeSync.Current.DeviceOf);
                described = null;
                Describe();
                using (var bluetooth = new BluetoothPhones())
                using (wifi = StartWifi(report))
                using (midi = new MidiPhones(pairings == null ? NoId : pairings.PcId, report) { IsPaused = settingUpUsb })
                using (usb = new UsbPhones(pairings == null ? NoId : pairings.PcId, report) { IsPaused = settingUpUsb })
                {
                    while (!closing && IsPlain == isPlain)
                    {
                        PhonePad phone = ModeSync.Current.MayUseBluetooth ? bluetooth.Next() : null;
                        while (phone != null)
                        {
                            PhonePad next;
                            using (phone) next = Forward(phone, pad, bluetooth);
                            pad.Report(PhonePad.Id, null);
                            phone = next;
                        }
                        pad.Retry();
                        Describe(); // Tethering can come and go, and the mode can change.
                        if (wifiFailure != null) throw new IOException(wifiFailure.Message, wifiFailure);
                        for (int i = 0; i < 10 && !closing && IsPlain == isPlain; i++) Thread.Sleep(100);
                    }
                }
                connected = null;
            }
        }

        static bool IsPlain { get { return ModeSync.Current.Mode == ConnectionMode.Plain; } }

        /// <summary>Shows what's connected, unless nothing changed, as another message may be there since.</summary>
        void Describe()
        {
            if (settingUpUsb) return; // That says what's going on until it's done.
            string phone = connected;
            WifiLink link = wifi;
            UsbPhones cable = usb;
            ConnectionMode mode = ModeSync.Current.Mode;
            string how = phone == null || mode == ConnectionMode.Plain ? null : Wired.ConnectionOf(phone);
            string text = how == null ? ModeSync.Waiting(mode, link == null || !link.IsCableThere) : ModeSync.Connected(mode, how, cable != null && cable.NeedsSetup);
            if (text == described) return;
            described = text;
            SetStatus(text);
        }

        static readonly string[] WiredNames = { "WinUSB (recommended)", "MIDI", "USB Tethering" };
        static readonly string[] WirelessNames = { "Wi-Fi", "Bluetooth (Xbox controller)", "Bluetooth (plain controller)" };

        /// <summary>Shows the mode in use. What can be chosen second depends on what was chosen first.</summary>
        void ShowMode()
        {
            ConnectionMode mode = ModeSync.Current.Mode;
            bool isWireless = ModeSync.IsWireless(mode), isAutomatic = mode == ConnectionMode.Automatic;
            kind.SelectedIndex = isAutomatic ? 0 : isWireless ? 2 : 1;
            option.Items.Clear();
            foreach (string name in isWireless ? WirelessNames : WiredNames) option.Items.Add(name);
            option.SelectedIndex = isWireless ? mode - ConnectionMode.WiFi : (int)(ModeSync.TypeOf(mode) ?? Wired.Current);
            option.Visible = !isAutomatic;
            chosen.Visible = isAutomatic;
            string now = isAutomatic ? "Automatic" : kind.Text + ", " + option.Text;
            if (now != shownMode) Log.Write("Connection: " + now + ".");
            shownMode = now;
            usbOn.Visible = !isWireless && Wired.Current == WiredType.WinUsb;
        }

        void PickKind()
        {
            ConnectionMode mode = kind.SelectedIndex == 0 ? ConnectionMode.Automatic
                : kind.SelectedIndex == 2 ? ConnectionMode.WiFi : ModeSync.Of(Wired.Current);
            // Going from one wireless mode to wireless changes nothing.
            if (kind.SelectedIndex != 2 || !ModeSync.IsWireless(ModeSync.Current.Mode)) PickMode(mode, Wired.Current);
        }

        void PickOption()
        {
            ConnectionMode mode = ModeSync.Current.Mode;
            var type = (WiredType)option.SelectedIndex;
            if (ModeSync.IsWireless(mode)) PickMode(ConnectionMode.WiFi + option.SelectedIndex, Wired.Current);
            else PickMode(ModeSync.Of(type), type);
        }

        void PickMode(ConnectionMode mode, WiredType type)
        {
            if (mode == ModeSync.Current.Mode && type == Wired.Current) return;
            ChangeMode(mode, type, () => ModeSync.Current.Pick(mode), null);
        }

        /// <summary>
        /// Follows a phone that changed the mode. Waits until its user stopped changing it and nothing else is going on here,
        /// as this can ask questions and take a while. Only the last change counts then.
        /// </summary>
        void FollowPhone()
        {
            if (adoptedMode == ModeSync.Current.Mode && sinceAdopted.ElapsedMilliseconds < SettleMs) return;
            if (adoptedMode != ModeSync.Current.Mode)
            {
                adoptedMode = ModeSync.Current.Mode;
                sinceAdopted.Restart();
                return;
            }
            ConnectionMode mode = ModeSync.Current.Mode, before = beforeAdopted.Value;
            beforeAdopted = null;
            adoptedMode = null;
            ChangeMode(mode, ModeSync.TypeOf(mode) ?? Wired.Current, delegate { }, () =>
            {
                if (ModeSync.Current.Mode == mode) ModeSync.Current.Pick(before); // Unless it changed again meanwhile.
            });
        }

        /// <param name="then">Called once the cable is ready for it.</param>
        /// <param name="otherwise">Called if the user said no, or it failed. Can be null.</param>
        void ChangeMode(ConnectionMode mode, WiredType type, Action then, Action otherwise)
        {
            isAsking = true;
            try
            {
                UseCableFor(mode, type, then, otherwise);
            }
            finally
            {
                isAsking = false;
            }
        }

        void UseCableFor(ConnectionMode mode, WiredType type, Action then, Action otherwise)
        {
            Wired.Goodbye = null;
            // Otherwise a phone would stay in accessory mode, or its MIDI wouldn't work.
            bool mustLeave = ModeSync.TypeOf(mode) != null && type != WiredType.WinUsb && UsbSetup.MustLeave;
            if (type == WiredType.WinUsb || type == Wired.Current && !mustLeave)
            {
                bool isNewType = type != Wired.Current;
                Wired.Pick(type);
                then();
                ShowMode();
                if (type == WiredType.WinUsb && (isNewType || ModeSync.Current.Mode == ConnectionMode.WinUsb) && !UsbSetup.IsOn) SetUpUsb();
                return;
            }
            Action use = () =>
            {
                Wired.Pick(type);
                then();
            };
            CableNext next = type == WiredType.Midi ? CableNext.Midi : CableNext.Tethering;
            // Only if it was chosen here. The phone tells its own user what to do, and the next change would wait for the answer.
            string how = otherwise != null ? null : type == WiredType.Midi ? UseMidi : UseTethering;
            if (!mustLeave)
            {
                Wired.Goodbye = Wired.NextMessage(next); // For a phone in MIDI mode.
                use();
                ShowMode();
                if (how != null) MessageBox.Show(this, how, "Padoru");
            }
            else ChangeUsb("Making way for " + WiredNames[(int)type] + "...", UsbSetup.Leave, next, how, use, otherwise);
        }

        void SetUpUsb()
        {
            List<UsbSetup.Phone> found;
            while ((found = UsbSetup.Phones()).Count == 0)
            {
                string phone = connected;
                if (phone != null && phone.StartsWith(Wired.UsbPrefix))
                {
                    MessageBox.Show(this, "This phone is already set up and connected.", "Padoru");
                    return;
                }
                bool isTethering = UsbSetup.IsTethering;
                Log.Write(isTethering ? "USB setup: the phone is still tethering." : "USB setup: no phone found.");
                if (MessageBox.Show(this, isTethering ? StopTethering : PlugIn, "Padoru", MessageBoxButtons.RetryCancel) != DialogResult.Retry) return;
            }
            foreach (UsbSetup.Phone phone in found)
            {
                if (!Confirm(string.Format(TurnOnUsb, phone.Name))) continue;
                ChangeUsb("Setting up WinUSB. This can take a minute...", () => UsbSetup.TurnOn(phone.Id));
                return;
            }
        }

        bool Confirm(string question)
        {
            return MessageBox.Show(this, question, "Padoru", MessageBoxButtons.OKCancel) == DialogResult.OK;
        }

        void ChangeUsb(string busy, Func<UsbSetup.Result> change, CableNext? next = null, string afterwards = null, Action onDone = null, Action otherwise = null)
        {
            usbOn.Enabled = usbOff.Enabled = kind.Enabled = option.Enabled = false;
            string before = lastStatus;
            Wired.Goodbye = next == null ? null : Wired.NextMessage(next.Value);
            SetUsbPaused(true); // Only one program can use a phone's USB connection at a time.
            SetStatus(busy);
            new Thread(() =>
            {
                UsbSetup.Result result;
                try
                {
                    UsbPhones current = usb;
                    if (current != null) current.WaitUntilFree();
                    result = change();
                }
                catch (Exception e)
                {
                    Log.Write("USB setup: " + e.Message);
                    result = UsbSetup.Result.Failed;
                }
                Log.Write("USB setup: " + result + ".");
                bool isOn = UsbSetup.IsOn;
                if (closing) return;
                if (lastStatus == busy) SetStatus(before);
                BeginInvoke((Action)(() =>
                {
                    usbOn.Enabled = usbOff.Enabled = true;
                    kind.Enabled = option.Enabled = true;
                    usbOff.Visible = isOn;
                    if (result == UsbSetup.Result.Done && onDone != null) onDone();
                    if (result != UsbSetup.Result.Done && otherwise != null) otherwise();
                    SetUsbPaused(false); // Only now, as it could take the phone back before the new choice counts.
                    ShowMode();
                    if (result == UsbSetup.Result.Done && afterwards != null) MessageBox.Show(this, afterwards, "Padoru");
                    if (result == UsbSetup.Result.NotSupported) MessageBox.Show(this, "This phone doesn't support it.", "Padoru");
                    if (result == UsbSetup.Result.Failed) MessageBox.Show(this, "That didn't work. Unplug the phone, plug it back in and try again.", "Padoru");
                }));
            }) { IsBackground = true }.Start();
        }

        void SetUsbPaused(bool isPaused)
        {
            settingUpUsb = isPaused;
            MidiPhones other = midi;
            if (other != null) other.IsPaused = isPaused;
            UsbPhones current = usb;
            if (current != null) current.IsPaused = isPaused;
        }

        /// <summary>Returns null if Wi-Fi isn't possible, so that Bluetooth still works.</summary>
        WifiLink StartWifi(Action<string, byte[]> report)
        {
            try
            {
                pairings = new Pairings(Pairings.DefaultPath);
                Stopwatch clock = Stopwatch.StartNew();
                host = new WifiHost(pairings.PcId, pairings.Keys,
                    (id, name, code) => BeginInvoke((Action)(() => AskToPair(id, name, code))),
                    () => clock.ElapsedMilliseconds);
                host.OnMode = (id, state) => ModeSync.Current.Hear(id, state);
                host.OnUnpaired = id => BeginInvoke((Action)(() => Forget(id)));
                host.OnStartedOver = id => BeginInvoke((Action)(() =>
                {
                    if (question != null && questionId == id) question.DialogResult = DialogResult.Abort;
                }));
                RefreshPhones();
                return new WifiLink(pairings.PcId, host, report, e => wifiFailure = e);
            }
            catch (Exception e)
            {
                SetStatus("Bluetooth works, but Wi-Fi couldn't start.\n" + e.Message);
                return null;
            }
        }

        void AskToPair(string id, string name, string code)
        {
            // The dialog opens centred on this window, which is off-screen while minimized.
            if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
            Activate();
            DialogResult answer;
            questionId = id;
            using (question = new CodeDialog(name, code)) answer = question.ShowDialog(this);
            question = null;
            if (answer == DialogResult.Abort) return; // The phone started over, and has a new code.
            bool allowed = answer == DialogResult.OK;
            if (allowed) pairings.Names[id] = name; // First, as saving needs a name for every key.
            host.Answer(id, code, allowed);
            if (!allowed) return;
            SavePhones();
            List<string> others = pairings.SameName(id);
            if (others.Count == 0 || MessageBox.Show(this, string.Format(SamePhone, name), "Padoru", MessageBoxButtons.YesNo) != DialogResult.Yes) return;
            foreach (string other in others)
            {
                host.Unpair(other);
                pairings.Names.Remove(other);
            }
            SavePhones();
        }

        void Unpair(string id)
        {
            if (!Confirm("Unpair \"" + pairings.Names[id] + "\"? It has to pair again before it can connect over Wi-Fi.")) return;
            host.Unpair(id);
            Forget(id);
        }

        void Forget(string id)
        {
            pairings.Names.Remove(id);
            SavePhones();
        }

        void SavePhones()
        {
            RefreshPhones();
            try
            {
                pairings.Save();
            }
            catch (Exception e)
            {
                SetStatus("Couldn't save the paired phones, so this only lasts until Padoru closes.\n" + e.Message);
            }
        }

        void RefreshPhones()
        {
            if (closing || pairings == null) return;
            BeginInvoke((Action)(() => phones.Fill(pairings.Names, connected == null ? null : connected.Replace(Wired.TetherPrefix, ""))));
        }

        /// <summary>Uses a phone on Bluetooth until it's gone or another one takes over. Returns that one if it's on Bluetooth too.</summary>
        PhonePad Forward(PhonePad phone, SharedPad pad, BluetoothPhones bluetooth)
        {
            // On another thread, as looking takes a moment, which would hold up the input.
            Task<PhonePad> look = null;
            PhonePad next = null;
            bool isReplaced = false;
            Stopwatch sinceLook = Stopwatch.StartNew();
            Listen(phone, pad, () =>
            {
                if (look == null && sinceLook.ElapsedMilliseconds >= LookMs) look = Task.Run((Func<PhonePad>)bluetooth.Next);
                else if (look != null && look.IsCompleted)
                {
                    next = look.IsFaulted ? null : look.Result;
                    look = null;
                    sinceLook.Restart();
                }
                return isReplaced = next != null || pad.IsReplaced(PhonePad.Id, ModeSync.Current.DeviceOf);
            });
            if (look != null)
            {
                try
                {
                    next = look.Result;
                }
                catch (AggregateException) { } // A phone left while looking at it.
            }
            if (isReplaced || next != null) phone.Tell(ModeSync.BluetoothReplaced);
            bluetooth.Leave(isReplaced || next != null, next);
            return next;
        }

        void Listen(PhonePad phone, SharedPad pad, Func<bool> isOver)
        {
            Stopwatch quiet = Stopwatch.StartNew(), sinceTold = null;
            int tells = 0;
            // Once it's quiet, others get a chance.
            while (!closing && wifiFailure == null && ModeSync.Current.MayUseBluetooth && quiet.ElapsedMilliseconds < SilentMs)
            {
                phone.MayClaim = !IsPlain;
                if (!ModeSync.Current.IsNew) tells = 0;
                else if (phone.Message == null && (sinceTold == null || sinceTold.ElapsedMilliseconds >= TellMs))
                {
                    if (tells == MaxTells) ModeSync.Current.Delivered();
                    else if (phone.IsPrivate) phone.Message = ModeSync.Current.BluetoothMessage;
                    tells++;
                    sinceTold = Stopwatch.StartNew();
                }
                byte[] report;
                try
                {
                    report = phone.Read(500);
                }
                catch (IOException)
                {
                    return;
                }
                // The phone repeats itself every 100 ms, so silence means it's gone, even though Windows can keep listing
                // it for a while. Let go of everything.
                if (report != null)
                {
                    quiet.Restart();
                    if (phone.IsPrivate) ModeSync.Current.HearBluetooth(report);
                }
                if (report != null && pad.IsStarting(PhonePad.Id)) ModeSync.Current.Follow(PhonePad.Id);
                pad.Report(PhonePad.Id, report);
                pad.Retry();
                if (isOver()) return;
            }
        }

        void SetStatus(string text)
        {
            lock (status)
            {
                if (closing || text == lastStatus) return;
                lastStatus = text;
                Log.Write(text);
                BeginInvoke((Action)(() => status.Text = text));
            }
        }
    }
}
