using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>What the button of a step does.</summary>
    enum GuideAction { None, Bluetooth, WinUsb }

    /// <summary>One page of a <see cref="Guide"/>.</summary>
    sealed class GuideStep
    {
        public string Title, Text;

        /// <summary>The name of its drawing in Guide.xaml.</summary>
        public string Picture;

        public GuideAction Action;
    }

    /// <summary>How to connect a phone in one way, step by step. The last step ends once a phone arrived.</summary>
    sealed class Guide
    {
        public ConnectionMode Mode;
        public string Name, About;
        public GuideStep[] Steps;

        /// <summary>The connection of a phone that came in this way since, or null.</summary>
        /// <param name="before">The connections from when the guide was opened.</param>
        public string Arrived(IEnumerable<string> before, IEnumerable<string> now)
        {
            return now.Except(before).FirstOrDefault(c => ModeSync.Of(c) == Mode);
        }
    }

    /// <summary>
    /// The phone that came while a <see cref="Guide"/> is open. It stays that one while it's connected in any way, as phones can
    /// change between their connections for a moment before the new one is steady.
    /// </summary>
    sealed class Arrival
    {
        /// <summary>How long a phone can be away before it counts as gone. Changing its USB mode can take some seconds.</summary>
        public const int GoneMs = 5000;

        readonly Guide guide;
        readonly string[] before;
        readonly Func<string, string> deviceOf;
        readonly Func<long> clock;
        string device;
        long seen; // When it was connected last.

        /// <param name="before">The connections from when the guide was opened.</param>
        /// <param name="deviceOf">Which phone a connection belongs to.</param>
        /// <param name="clock">Milliseconds since any fixed point.</param>
        public Arrival(Guide guide, string[] before, Func<string, string> deviceOf, Func<long> clock)
        {
            this.guide = guide;
            this.before = before;
            this.deviceOf = deviceOf;
            this.clock = clock;
        }

        /// <summary>What the phone uses now, or used last, or null if nobody came.</summary>
        public string Connection { get; private set; }

        /// <param name="now">All connections there are.</param>
        public string Look(string[] now)
        {
            if (Connection != null && !now.Contains(Connection))
            {
                string other = now.FirstOrDefault(c => deviceOf(c) == device);
                if (other != null) Connection = other;
                else if (clock() - seen < GoneMs) return Connection;
                else Connection = null;
            }
            if (Connection == null) Connection = guide.Arrived(before, now);
            if (Connection == null) return null;
            device = deviceOf(Connection); // Each time, as it may only say who it is after it connected.
            seen = clock();
            return Connection;
        }
    }

    static class Guides
    {
        const string OpenThere = "Open Padoru on the phone";

        /// <param name="pc">What phones call this PC.</param>
        public static Guide[] All(string pc)
        {
            const string typeCode = "The first time, the phone shows a code. Padoru asks for it here by itself.";
            return new[]
            {
                new Guide
                {
                    Mode = ConnectionMode.WiFi, Name = "Wi-Fi", About = "No cable. The phone and this PC need the same network.", Steps = new[]
                    {
                        new GuideStep { Title = OpenThere, Text = "Connect it to the same network as this PC first. Guest networks often don't work.", Picture = "Open" },
                        new GuideStep { Title = "Pick this PC", Text = "On the phone, tap the top of the screen, then PC, then " + pc + ".", Picture = "Pick" },
                        new GuideStep { Title = "Type the code", Text = typeCode, Picture = "Code" },
                    }
                },
                new Guide
                {
                    Mode = ConnectionMode.Bluetooth, Name = "Bluetooth", About = "No cable and no network.", Steps = new[]
                    {
                        new GuideStep { Title = OpenThere, Text = "Tap the top of the screen, then PC, then Pair a new PC with Bluetooth. Keep Padoru open.", Picture = "Pair" },
                        new GuideStep
                        {
                            Title = "Add the phone in Windows", Picture = "Add", Action = GuideAction.Bluetooth,
                            Text = "Open the settings, click Add device, then Bluetooth, and pick the phone. If it was paired before, remove it on both sides first."
                        },
                        new GuideStep { Title = "Wait for the phone", Text = "Accept on both sides if they ask. If nothing happens, tap the top of the screen in Padoru, then PC, then " + pc + ".", Picture = "Open" },
                    }
                },
                new Guide
                {
                    Mode = ConnectionMode.WinUsb, Name = "Cable (WinUSB)", About = "Recommended, as it's the fastest. Set it up once per phone.", Steps = new[]
                    {
                        new GuideStep { Title = "Plug in the phone", Text = "Unlock it, too. Some cables only charge, so try another one if it isn't found.", Picture = "Plug" },
                        new GuideStep
                        {
                            Title = "Set it up", Picture = "Allow", Action = GuideAction.WinUsb,
                            Text = "Click the button. When the phone asks to open Padoru, tick Always and tap OK. File Explorer can't show the phone's files while it plays like this."
                        },
                        new GuideStep { Title = OpenThere, Text = "It connects by itself, also the next time you plug it in and open Padoru.", Picture = "Play" },
                    }
                },
                new Guide
                {
                    Mode = ConnectionMode.Midi, Name = "Cable (MIDI)", About = "For phones that don't work with WinUSB. Chosen on the phone each time.", Steps = new[]
                    {
                        new GuideStep { Title = "Plug in the phone", Text = "Then open Padoru on it.", Picture = "Plug" },
                        new GuideStep { Title = "Choose MIDI on the phone", Text = "Swipe down, tap the USB notification and choose MIDI. Some phones only list it in Android's developer options.", Picture = "Midi" },
                        new GuideStep { Title = "Go back to Padoru", Text = "If it doesn't connect, plug the cable in again. Then choose File transfer first, and MIDI after that.", Picture = "Play" },
                    }
                },
                new Guide
                {
                    Mode = ConnectionMode.Tethering, Name = "Cable (USB Tethering)", About = "If the others don't work. This PC may use the phone's internet.", Steps = new[]
                    {
                        new GuideStep { Title = "Plug in the phone", Text = "Then open Padoru on it.", Picture = "Plug" },
                        new GuideStep { Title = "Turn on USB Tethering", Text = "It's in the phone's settings, under hotspot or connection sharing. It turns itself off when you unplug the cable.", Picture = "Tether" },
                        new GuideStep { Title = "Pick this PC", Text = "In Padoru on the phone, tap the top of the screen, then PC, then " + pc + ". " + typeCode, Picture = "Code" },
                    }
                },
            };
        }
    }

    /// <summary>A problem and what to do about it, or what a phone still needs.</summary>
    sealed class Topic
    {
        /// <summary>What it's about, for its heading. Only in the help.</summary>
        public string Group;

        public string Question, Answer;

        /// <summary>The guide that shows it, and at which step. Null for none.</summary>
        public ConnectionMode? Mode;
        public int Step;
    }

    static class Help
    {
        public static readonly Topic[] All =
        {
            new Topic
            {
                Group = "Connecting", Question = "Which connection should I use?",
                Answer = "A cable with WinUSB is the fastest. Without a cable, use Wi-Fi. Bluetooth works without a network. Padoru picks the best one that's ready, unless you choose one under Controllers."
            },
            new Topic
            {
                Group = "Connecting", Question = "The phone doesn't find this PC over Wi-Fi", Mode = ConnectionMode.WiFi,
                Answer = "Connect both to the same network. Guest networks and VPNs often keep them apart. Padoru only shows up on networks that you called your own, which you can change under Settings, Manage networks, and the phone asks about it too. If Windows asked about its firewall, Padoru has to be allowed there."
            },
            new Topic
            {
                Group = "Connecting", Question = "Why does Padoru ask about my network?",
                Answer = "So that this PC and the phone never show up on public or shared networks. Both ask once for each new network, and send nothing there before that. If it's your own, choose Yes. Everywhere else, use Bluetooth or a cable. You can change it here under Settings, Manage networks, and on the phone under Connection, Current network."
            },
            new Topic
            {
                Group = "Connecting", Question = "When does a phone have to pair again?", Mode = ConnectionMode.WiFi, Step = 1,
                Answer = "Pairing over Wi-Fi is needed once for each phone and PC. After that, only if the phone was removed here, this PC was unpaired on the phone, or the app's data was cleared. If the phone says that it isn't paired over Wi-Fi, tap that or choose this PC on it and type the new code here."
            },
            new Topic
            {
                Group = "Connecting", Question = "Bluetooth doesn't connect or pair", Mode = ConnectionMode.Bluetooth, Step = 1,
                Answer = "Remove the phone in Windows' Bluetooth settings, remove this PC on the phone, and pair them again."
            },
            new Topic
            {
                Group = "Connecting", Question = "The phone disconnects while I play",
                Answer = "Keep Padoru open on the phone. It disconnects when you switch to another app or lock the screen, and connects again when you come back."
            },
            new Topic
            {
                Group = "Cable", Question = "Nothing happens when I plug in the phone", Mode = ConnectionMode.WinUsb,
                Answer = "Open Padoru on the phone first. Some cables only charge, so try another one. Then tap the phone's USB notification and choose File transfer. The first time, the phone also needs to be set up here."
            },
            new Topic
            {
                Group = "Cable", Question = "Padoru opens by itself when I plug in the phone",
                Answer = "Under Devices, open the phone and turn off \"Open Padoru on it when you plug it in\". A phone that only uses the cable needs this, so pair it over Wi-Fi first."
            },
            new Topic
            {
                Group = "Cable", Question = "MIDI doesn't connect", Mode = ConnectionMode.Midi, Step = 2,
                Answer = "After using WinUSB, some phones ignore MIDI until the cable is unplugged. Nothing happens when you choose it, and the phone shows no error. Unplug the cable, plug it back in, choose File transfer, and then MIDI."
            },
            new Topic
            {
                Group = "Cable", Question = "My PC doesn't show the phone's files",
                Answer = "It can't while the phone plays through WinUSB. Close Padoru on the phone and wait 30 seconds. Some phones only charge after that, so choose File transfer in the USB notification. If that doesn't help, plug the cable in again."
            },
            new Topic
            {
                Group = "Playing", Question = "The game doesn't react",
                Answer = "Open Controllers and press something. If the phone's icon lights up, Padoru works, so restart the game. Some only look for controllers when they start."
            },
            new Topic
            {
                Group = "Playing", Question = "There's a delay when I press something", Mode = ConnectionMode.WinUsb,
                Answer = "Use the cable with WinUSB if you can. On Wi-Fi, use 5 GHz and stay near the router. Bluetooth gets slower when many devices use it."
            },
            new Topic
            {
                Group = "Playing", Question = "How do I play with friends?",
                Answer = "Click Add a phone for each one. Up to 4 can play, external controllers included."
            },
            new Topic
            {
                Group = "Playing", Question = "How do I change who is player 1?",
                Answer = "Open Controllers and drag one phone onto another. Windows decides the order of external controllers."
            },
        };

        static readonly char[] Spaces = { ' ' };

        /// <summary>Whether all of these words are in it, in any order.</summary>
        public static bool Finds(Topic topic, string text)
        {
            return text.Split(Spaces, StringSplitOptions.RemoveEmptyEntries).All(w => Has(topic.Group + " " + topic.Question + " " + topic.Answer, w));
        }

        /// <summary>Whether to open it, as what was searched for is only in the answer.</summary>
        public static bool IsInAnswer(Topic topic, string text)
        {
            return text.Trim().Length > 1 && Finds(topic, text)
                && text.Split(Spaces, StringSplitOptions.RemoveEmptyEntries).Any(w => !Has(topic.Question, w) && Has(topic.Answer, w));
        }

        static bool Has(string text, string word) { return text.IndexOf(word, StringComparison.CurrentCultureIgnoreCase) >= 0; }

        /// <summary>What to do until the phone uses what was chosen for it. Null if it does already.</summary>
        /// <param name="connection">How it's connected now, or null.</param>
        /// <param name="isPaired">For Wi-Fi, which also counts for USB Tethering.</param>
        /// <param name="isSetUp">For WinUSB.</param>
        public static Topic Switching(ConnectionMode mode, string connection, bool isPaired, bool isSetUp)
        {
            if (mode == ConnectionMode.Automatic || connection != null && ModeSync.Of(connection) == mode) return null;
            var what = new Topic { Mode = mode };
            bool isTethered = connection != null && ModeSync.Of(connection) == ConnectionMode.Tethering;
            string code = isPaired ? "" : " It asks for a code the first time.";
            switch (mode)
            {
                case ConnectionMode.WiFi:
                    what.Question = "Waiting for Wi-Fi";
                    what.Answer = isTethered ? "Turn off USB Tethering on the phone, as Windows can leave Wi-Fi because of it. Both need the same network."
                        : "Connect the phone to the same network as this PC, then pick this PC on it." + code;
                    what.Step = isPaired ? 0 : 1;
                    break;
                case ConnectionMode.WinUsb:
                    what.Question = "Waiting for the cable";
                    what.Answer = !isSetUp ? "This phone needs to be set up for WinUSB first."
                        : isTethered ? "Turn off USB Tethering on the phone. If it doesn't connect then, tap its USB notification and choose File transfer."
                        : "Plug in the phone and unlock it.";
                    what.Step = isSetUp ? 0 : 1;
                    break;
                case ConnectionMode.Midi:
                    what.Question = "Waiting for MIDI";
                    what.Answer = "Plug in the phone, tap its USB notification and choose MIDI.";
                    what.Step = 1;
                    break;
                case ConnectionMode.Tethering:
                    what.Question = "Waiting for USB Tethering";
                    what.Answer = "Plug in the phone and turn on USB Tethering in its settings." + code;
                    what.Step = 1;
                    break;
                default:
                    what.Mode = ConnectionMode.Bluetooth;
                    what.Question = "Waiting for Bluetooth";
                    what.Answer = "Pair the phone with this PC if it isn't yet, and keep Padoru open on it.";
                    break;
            }
            if (connection != null) what.Answer = "Still on " + Wired.ConnectionOf(connection) + " until then. " + what.Answer;
            return what;
        }
    }

    /// <summary>One way to connect, and whether a phone can use it already.</summary>
    sealed class Way
    {
        public ConnectionMode Mode;
        public string Name, State;
        public bool IsUsed;

        /// <summary>Whether there's nothing left to do for it.</summary>
        public bool IsReady { get { return IsUsed || State == Ways.Ready; } }
    }

    static class Ways
    {
        public const string Ready = "Ready";

        /// <param name="isPaired">For Wi-Fi, which also counts for USB Tethering.</param>
        /// <param name="wasOnBluetooth">Whether it ever connected over Bluetooth, as far as that's known.</param>
        /// <param name="isSetUp">For WinUSB. Null while its cable isn't known.</param>
        /// <param name="connection">How it's connected now, or null.</param>
        public static Way[] Of(bool isPaired, bool wasOnBluetooth, bool? isSetUp, string connection)
        {
            string paired = isPaired ? Ready : "Needs pairing";
            var all = new[]
            {
                new Way { Mode = ConnectionMode.WiFi, Name = "Wi-Fi", State = paired },
                new Way { Mode = ConnectionMode.Bluetooth, Name = "Bluetooth", State = wasOnBluetooth ? Ready : "Needs pairing" },
                new Way { Mode = ConnectionMode.WinUsb, Name = "Cable (WinUSB)", State = isSetUp == true ? Ready : "Needs setup" },
                new Way { Mode = ConnectionMode.Midi, Name = "Cable (MIDI)", State = "Choose it on the phone" },
                new Way { Mode = ConnectionMode.Tethering, Name = "Cable (USB Tethering)", State = isPaired ? "Turn it on on the phone" : paired },
            };
            foreach (Way used in all.Where(w => connection != null && w.Mode == ModeSync.Of(connection)))
            {
                used.IsUsed = true;
                used.State = "Connected";
            }
            return all;
        }
    }
}
