using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    static class HidingTests
    {
        const string Phone = "1a2b3c4d5e6f", Keyboard = "0a0b0c0d0e0f";

        sealed class Pc
        {
            public readonly Dictionary<string, bool> Entries = new Dictionary<string, bool> { { Phone, true }, { Keyboard, true } };
            public readonly HashSet<string> Connected = new HashSet<string>(), Talking = new HashSet<string>();
            public readonly List<string> Did = new List<string>(), Saved = new List<string>();
            public bool Refuses;
            public long Now;
            Hiding hiding;

            public Pc() { Restart(); }

            public void Restart()
            {
                hiding = new Hiding(Saved.ToList(), hidden => { Saved.Clear(); Saved.AddRange(hidden); }, Connected.Contains, a => a == Phone, Talking.Contains,
                    (address, isOn) => { Did.Add((isOn ? "on " : "off ") + address); if (!Refuses) Entries[address] = isOn; return !Refuses; });
            }

            public string Closing(bool worksAlone, bool hasLeft)
            {
                Did.Clear();
                hiding.Close(Entries.ToDictionary(e => e.Key, e => e.Value), a => worksAlone, a => hasLeft);
                return string.Join(", ", Did);
            }

            public string After(int ms)
            {
                Did.Clear();
                for (long end = Now + ms; Now < end; Now += 250) hiding.Look(Entries.ToDictionary(e => e.Key, e => e.Value), Now);
                return string.Join(", ", Did);
            }
        }

        public static void Run(Action<string, object, object> check)
        {
            var pc = new Pc();
            check("a phone that isn't connected is soon hidden from games, other devices aren't", "off " + Phone, pc.After(1000));
            check("that's remembered", Phone, string.Join(",", pc.Saved));
            pc.Connected.Add(Phone);
            check("it's shown as soon as it calls", "on " + Phone, pc.After(250));
            check("and stays while it's connected", "", pc.After(20000));
            check("nothing is remembered then", 0, pc.Saved.Count);
            pc.Connected.Clear();
            check("a short gap doesn't hide it", "", pc.After(500));
            pc.Connected.Add(Phone);
            pc.After(1000);
            pc.Connected.Clear();
            check("the gap starts again each time", "", pc.After(500));
            pc.Talking.Add(Phone);
            check("one that still sends input is never hidden", "", pc.After(10000));
            pc.Talking.Clear();
            check("it's hidden once it left", "off " + Phone, pc.After(5000));

            pc.Restart();
            pc.Connected.Add(Phone);
            check("after a restart of this app it's still shown when it calls", "on " + Phone, pc.After(1000));

            pc = new Pc();
            pc.After(1000);
            pc.Connected.Add(Phone);
            pc.After(250);
            pc.Connected.Clear();
            check("its first call fails, as it was hidden, so it stays shown for the next ones", "", pc.After(6000));
            pc.Connected.Add(Phone);
            check("which get through", "", pc.After(1000));
            pc.Connected.Clear();
            check("a phone that only called is hidden later", "off " + Phone, pc.After(3000));
            pc.Connected.Add(Phone);
            pc.Talking.Add(Phone);
            pc.After(1000);
            pc.Connected.Clear();
            pc.Talking.Clear();
            check("one that sent input was really here, so it's hidden soon after it left", "off " + Phone, pc.After(1000));

            pc = new Pc();
            pc.Entries[Phone] = false;
            pc.Connected.Add(Phone);
            check("what the user switched off stays off", "", pc.After(5000));

            pc = new Pc();
            pc.After(1000);
            check("one that needs this app stays hidden when it closes", "", pc.Closing(false, false));
            check("one that works without it is shown again", "on " + Phone, pc.Closing(true, false));
            check("and isn't remembered as hidden", 0, pc.Saved.Count);

            pc = new Pc();
            pc.Connected.Add(Phone);
            pc.After(1000);
            check("closing doesn't cut off one that plays", "", pc.Closing(false, false));
            check("one that just left is hidden at once, although Windows still says it's there", "off " + Phone, pc.Closing(false, true));
            pc = new Pc();
            check("so is one that has been away for a moment", "off " + Phone, pc.Closing(false, false));
            pc = new Pc();
            pc.Entries[Phone] = false;
            check("closing leaves alone what the user switched off", "", pc.Closing(true, false));

            pc = new Pc { Refuses = true };
            check("if Windows refuses, it's tried again, but not all the time", 3, pc.After(25000).Split(',').Length);
            check("and it doesn't count as hidden", 0, pc.Saved.Count);
        }
    }
}
