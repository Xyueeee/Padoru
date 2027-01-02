using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;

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

    /// <summary>A question and its answer, or what a phone still needs.</summary>
    sealed class Topic
    {
        /// <summary>What it's about, for its heading. Only in the help.</summary>
        public string Group;

        public string Question, Answer;

        /// <summary>The guide that shows it, and at which step. Null for none.</summary>
        public ConnectionMode? Mode;
        public int Step;

        /// <summary>What people may search for that isn't in the text.</summary>
        public string Words = "";
    }

    /// <summary>The questions and answers, which are the same in both apps. help/Help.txt explains its format.</summary>
    static class Help
    {
        /// <summary>An icon in an answer, by name.</summary>
        public static readonly Regex Icon = new Regex(@"\[(\w+)\]");

        public static readonly Topic[] All = Read(Resource());

        static string Resource()
        {
            using (var reader = new StreamReader(typeof(Help).Assembly.GetManifestResourceStream("Help.txt"))) return reader.ReadToEnd();
        }

        public static Topic[] Read(string text)
        {
            var topics = new List<Topic>();
            string group = "";
            foreach (string line in text.Split('\n').Select(l => l.Trim()))
            {
                Topic last = topics.LastOrDefault();
                if (line.StartsWith("= ")) group = line.Substring(2);
                else if (line.StartsWith("? ")) topics.Add(new Topic { Group = group, Question = line.Substring(2), Answer = "" });
                else if (line == "" || last == null || line.StartsWith("@phone ")) continue;
                else if (line.StartsWith("@words ")) last.Words = line.Substring(7);
                else if (line.StartsWith("@pc "))
                {
                    string[] to = line.Split(' '); // The guide, and the step if it isn't the first.
                    last.Mode = (ConnectionMode)Enum.Parse(typeof(ConnectionMode), to[1]);
                    last.Step = to.Length > 2 ? int.Parse(to[2]) : 0;
                }
                else last.Answer += (last.Answer == "" ? "" : "\n") + line;
            }
            return topics.ToArray();
        }

        const int Short = 2;

        /// <summary>Whether all of these words are in it, in any order.</summary>
        public static bool Finds(Topic topic, string text)
        {
            string[] title = Words(topic.Group + " " + topic.Question + " " + topic.Words), answer = Words(topic.Answer);
            return Asked(text).All(w => Starts(title, w) || IsAnswered(answer, w));
        }

        /// <summary>Whether to open it, as what was searched for is only in the answer.</summary>
        public static bool IsInAnswer(Topic topic, string text)
        {
            string[] question = Words(topic.Question), answer = Words(topic.Answer);
            return text.Trim().Length > 1 && Finds(topic, text) && Asked(text).Any(w => !Starts(question, w) && IsAnswered(answer, w));
        }

        static bool Starts(string[] words, string asked) { return words.Any(w => w.StartsWith(asked, StringComparison.Ordinal)); }

        /// <summary>One or two letters start a word in nearly every answer, so there they have to be all of it.</summary>
        static bool IsAnswered(string[] words, string asked) { return asked.Length > Short ? Starts(words, asked) : words.Contains(asked); }

        /// <summary>What was typed, with "wi-fi" as one word.</summary>
        static string[] Asked(string text) { return Split(text.Replace("-", "")); }

        /// <summary>Its words, where "Wi-Fi" and "WinUSB" are found as one word and as two.</summary>
        static string[] Words(string text)
        {
            text = Regex.Replace(text, @"(?<=\p{Ll})(?=\p{Lu})", "-");
            return Split(text + " " + text.Replace("-", ""));
        }

        /// <summary>Many people leave out the apostrophe, and some keyboards type a curly one.</summary>
        static string[] Split(string text)
        {
            return Regex.Split(text.Replace("'", "").Replace("\u2019", "").ToLowerInvariant(), @"[^\p{L}\p{N}]+").Where(w => w != "").ToArray();
        }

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
