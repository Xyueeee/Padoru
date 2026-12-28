using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Threading;
using System.Windows.Forms;

namespace Padoru
{
    static class Program
    {
        [STAThread]
        static void Main()
        {
            bool first;
            using (new Mutex(true, "PadoruPcApp", out first))
            {
                if (!first)
                {
                    MessageBox.Show("Padoru is already running.", "Padoru");
                    return;
                }
                Application.EnableVisualStyles();
                Application.Run(new MainWindow());
            }
        }
    }

    sealed class MainWindow : Form
    {
        const string Waiting = "Waiting for your phone...\nOpen Padoru on it and pick this PC.";
        const string Connected = "Phone connected over {0}.\nGames now see an Xbox controller.";
        const string Bluetooth = "Bluetooth";

        readonly Label status = new Label { Dock = DockStyle.Top, Height = 84, TextAlign = ContentAlignment.MiddleCenter };
        readonly Label input = new Label { Dock = DockStyle.Top, Height = 40, TextAlign = ContentAlignment.TopCenter, AutoEllipsis = true };
        readonly System.Windows.Forms.Timer inputTimer = new System.Windows.Forms.Timer { Interval = 60 };
        readonly Label phonesTitle = new Label { Text = "Phones paired over Wi-Fi", Dock = DockStyle.Top, Height = 32 };
        readonly PhoneList phones = new PhoneList { Dock = DockStyle.Fill };
        readonly LinkLabel bluetoothSettings = new LinkLabel
        {
            Text = "Pair or remove phones on Bluetooth", Dock = DockStyle.Bottom, AutoSize = true, LinkColor = Color.White
        };
        readonly Button install = new Button { Text = "Install driver", AutoSize = true, FlatStyle = FlatStyle.Flat };
        readonly LinkLabel licence = new LinkLabel { Text = "Licence", AutoSize = true, LinkColor = Color.White };
        readonly FlowLayoutPanel driverPanel = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, Visible = false };
        Thread worker;
        volatile string connected; // The id of the phone in use.
        volatile byte[] latest; // What the virtual controller last got.
        byte[] unseen; // The last press since the window looked, as a quick tap can be over by then.
        volatile Pairings pairings;
        volatile WifiHost host;
        volatile Exception wifiFailure;
        CodeDialog question; // Open right now, about the phone with this id:
        string questionId;
        string lastStatus; // Only used while holding status.
        volatile bool closing;

        public MainWindow()
        {
            Text = "Padoru";
            Font = new Font("Segoe UI", 11);
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(460, 360);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(0x1B, 0x0D, 0x10);
            ForeColor = Color.FromArgb(0xFF, 0xF6, 0xF0);
            Padding = new Padding(16);
            status.Text = "Starting...";
            phonesTitle.Font = new Font(Font, FontStyle.Bold);
            phones.Unpair += Unpair;
            bluetoothSettings.LinkClicked += delegate { Process.Start("ms-settings:bluetooth"); };
            // What's docked to an edge has to come after what fills the rest.
            Controls.Add(phones);
            Controls.Add(phonesTitle);
            Controls.Add(input);
            Controls.Add(status);
            Controls.Add(bluetoothSettings);

            licence.Margin = new Padding(12, 9, 0, 0);
            driverPanel.Controls.Add(install);
            driverPanel.Controls.Add(licence);
            Controls.Add(driverPanel);
            install.Click += delegate { InstallDriver(); };
            licence.LinkClicked += delegate { MessageBox.Show(this, DriverInstaller.Licence, "ViGEmBus licence"); };

            // Input can come faster than it's worth drawing, so this only looks now and then.
            inputTimer.Tick += delegate { ShowInput(); };
            inputTimer.Start();
            Shown += delegate { StartWorker(Run); };
            FormClosing += delegate
            {
                closing = true;
                // Gives the worker time to unplug the virtual controller.
                if (worker != null && worker.IsAlive) worker.Join(3000);
            };
        }

        /// <summary>Shows that input arrives. Games and websites can ignore it while they aren't the window in front.</summary>
        void ShowInput()
        {
            byte[] report = Interlocked.Exchange(ref unseen, null) ?? latest;
            string pressed = report == null ? "" : XboxReport.Pressed(report);
            input.Text = connected == null ? "" : pressed == "" ? "Press something on the phone to test it." : "Pressed: " + pressed;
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
                    return;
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
            // Stays plugged in while the phone reconnects, because many games cope badly with losing a controller.
            using (var xbox = new VirtualXbox())
            {
                Stopwatch clock = Stopwatch.StartNew();
                Func<byte[], bool> send = report =>
                {
                    bool sent = xbox.Send(report);
                    if (sent)
                    {
                        latest = report;
                        if (XboxReport.Pressed(report) != "") Interlocked.Exchange(ref unseen, report);
                    }
                    return sent;
                };
                var pad = new SharedPad(send, phone =>
                {
                    connected = phone;
                    SetStatus(phone == null ? Waiting : string.Format(Connected, phone == Bluetooth ? Bluetooth : "Wi-Fi"));
                    RefreshPhones();
                }, () => clock.ElapsedMilliseconds);
                SetStatus(Waiting);
                using (StartWifi(pad))
                {
                    while (!closing)
                    {
                        using (PhonePad phone = PhonePad.Find())
                        {
                            if (phone != null)
                            {
                                Forward(phone, pad);
                                pad.Report(Bluetooth, null);
                            }
                        }
                        pad.Retry();
                        if (wifiFailure != null) throw new IOException(wifiFailure.Message, wifiFailure);
                        Pause(10);
                    }
                }
            }
        }

        /// <summary>Returns null if Wi-Fi isn't possible, so that Bluetooth still works.</summary>
        WifiLink StartWifi(SharedPad pad)
        {
            try
            {
                pairings = new Pairings(Pairings.DefaultPath);
                Stopwatch clock = Stopwatch.StartNew();
                host = new WifiHost(pairings.PcId, pairings.Keys,
                    (id, name, code) => BeginInvoke((Action)(() => AskToPair(id, name, code))),
                    () => clock.ElapsedMilliseconds);
                host.OnUnpaired = id => BeginInvoke((Action)(() => Forget(id)));
                host.OnStartedOver = id => BeginInvoke((Action)(() =>
                {
                    if (question != null && questionId == id) question.DialogResult = DialogResult.Abort;
                }));
                RefreshPhones();
                return new WifiLink(pairings.PcId, host, pad.Report, e => wifiFailure = e);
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
            if (allowed) SavePhones();
        }

        void Unpair(string id)
        {
            string question = "Unpair \"" + pairings.Names[id] + "\"? It has to pair again before it can connect over Wi-Fi.";
            if (MessageBox.Show(this, question, "Padoru", MessageBoxButtons.OKCancel) != DialogResult.OK) return;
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
            BeginInvoke((Action)(() => phones.Fill(pairings.Names, connected)));
        }

        void Forward(PhonePad phone, SharedPad pad)
        {
            while (!closing && wifiFailure == null)
            {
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
                pad.Report(Bluetooth, report);
                pad.Retry();
            }
        }

        void SetStatus(string text)
        {
            lock (status)
            {
                if (closing || text == lastStatus) return;
                lastStatus = text;
                BeginInvoke((Action)(() => status.Text = text));
            }
        }
    }
}
