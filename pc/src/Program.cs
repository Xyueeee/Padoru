using System;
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
        const string Waiting = "Waiting for your phone...\nOpen Padoru on it and connect to this PC.";
        const string Connected = "Phone connected.\nGames now see an Xbox controller.";

        readonly Label status = new Label { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleCenter };
        readonly Button install = new Button { Text = "Install driver", AutoSize = true, FlatStyle = FlatStyle.Flat };
        readonly LinkLabel licence = new LinkLabel { Text = "Licence", AutoSize = true, LinkColor = Color.White };
        readonly FlowLayoutPanel driverPanel = new FlowLayoutPanel { Dock = DockStyle.Bottom, AutoSize = true, Visible = false };
        Thread worker;
        string lastStatus; // Only used by the worker.
        volatile bool closing;

        public MainWindow()
        {
            Text = "Padoru";
            Font = new Font("Segoe UI", 11);
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(400, 150);
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(0x1B, 0x0D, 0x10);
            ForeColor = Color.FromArgb(0xFF, 0xF6, 0xF0);
            Padding = new Padding(16);
            status.Text = "Starting...";
            Controls.Add(status);

            licence.Margin = new Padding(12, 9, 0, 0);
            driverPanel.Controls.Add(install);
            driverPanel.Controls.Add(licence);
            Controls.Add(driverPanel);
            install.Click += delegate { InstallDriver(); };
            licence.LinkClicked += delegate { MessageBox.Show(this, DriverInstaller.Licence, "ViGEmBus licence"); };

            Shown += delegate { StartWorker(Run); };
            FormClosing += delegate
            {
                closing = true;
                // Gives the worker time to unplug the virtual controller.
                if (worker != null && worker.IsAlive) worker.Join(3000);
            };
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
            try
            {
                // Stays plugged in while the phone reconnects, because many games cope badly with losing a controller.
                using (var xbox = new VirtualXbox())
                {
                    while (!closing)
                    {
                        using (PhonePad phone = PhonePad.Find())
                        {
                            if (phone != null)
                            {
                                Forward(phone, xbox);
                                xbox.Send(XboxReport.Neutral);
                            }
                        }
                        SetStatus(Waiting);
                        for (int i = 0; i < 10 && !closing; i++) Thread.Sleep(100);
                    }
                }
            }
            catch (DriverMissingException)
            {
                SetStatus("Padoru needs the ViGEmBus driver to act as an Xbox controller. You only install it once.");
                ShowDriverPanel();
            }
            catch (Exception e)
            {
                SetStatus("Couldn't create the virtual Xbox controller.\n" + e.Message);
            }
        }

        void Forward(PhonePad phone, VirtualXbox xbox)
        {
            while (!closing)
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
                SetStatus(report == null ? Waiting : Connected);
                byte[] converted = report == null ? XboxReport.Neutral : XboxReport.FromPhone(report);
                if (converted != null) xbox.Send(converted);
            }
        }

        void SetStatus(string text)
        {
            if (closing || text == lastStatus) return;
            lastStatus = text;
            BeginInvoke((Action)(() => status.Text = text));
        }
    }
}
