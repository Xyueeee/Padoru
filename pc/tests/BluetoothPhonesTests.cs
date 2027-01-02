using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace Padoru
{
    static class BluetoothPhonesTests
    {
        const string Id = "bluetooth:1";

        /// <summary>A phone with some version of the app. Time goes by while it's being read.</summary>
        sealed class Phone : IPhonePad
        {
            public long Now;
            public ConnectionMode Mode = ConnectionMode.Automatic;
            public bool IsNew, SaysMode = true, IsGone, IsBroken;
            public string Id; // Null for v1.2, which can't say it.
            public int LostAnswers;
            public bool Taps; // Presses a button every second, and says when.
            public long ClaimedMs = -9999, Claims = -9999;
            public readonly List<byte> Told = new List<byte>();
            public Action<Phone> EachTime = delegate { };
            public int ToGames, ToPc;
            public byte Kind; // What it says about itself. 0x20 from v1.4 on.
            public readonly List<int> Players = new List<int>();

            public bool IsPrivate { get; set; }
            public byte? Message { get; set; }
            public byte? Rumble { get; set; }
            public Action Meanwhile { private get; set; }
            public Action<byte> Said { private get; set; }
            public readonly List<string> Rumbles = new List<string>(); // When, and how strong.
            public bool MayClaim { get; set; }
            public byte Claim { get; set; }
            public Phone() { IsPrivate = true; Meanwhile = delegate { }; Said = delegate { }; }

            public byte[] Read(int timeoutMs)
            {
                for (int i = 0; i < 4; i++) // It says something every 100 ms, and hears rumble sooner.
                {
                    Now += 25;
                    if (i == 3) break;
                    Meanwhile();
                    HearRumble();
                }
                EachTime(this);
                if (IsBroken) throw new IOException("gone");
                bool isAnswer = false, isAsked = false;
                if (IsPrivate && (Message != null || MayClaim && Now - Claims >= 1000))
                {
                    byte said = Message ?? Claim;
                    if (Message == null) Claims = Now;
                    Message = null;
                    Told.Add(said);
                    Said(said);
                    if (said == ModeSync.BluetoothWho && Id != null) isAsked = LostAnswers-- <= 0;
                    else if (said >= 0x10 && said < 0x17 && SaysMode)
                    {
                        var theirs = (ConnectionMode)(said - 0x10);
                        if (theirs == Mode) IsNew = false;
                        else if (!IsNew) Mode = theirs;
                    }
                    else if ((Kind & 0x20) != 0 && said >= 0x50 && said <= 0x54) Players.Add(said - 0x50);
                    else ClaimedMs = said == 1 || Id != null && said >= 0x40 && said < 0x44 ? Now : -9999;
                    isAnswer = SaysMode && Mode == ConnectionMode.Plain;
                }
                HearRumble();
                if (IsGone) return null;
                if (isAsked) return Identity(Id, Kind, Taps ? (int)(Now % 1000) * 4 << 5 | 2 : 0);
                bool isClaimed = Now - ClaimedMs < 3000 && !(SaysMode && Mode == ConnectionMode.Plain);
                if (!isClaimed) ToGames++;
                if (!isClaimed && !isAnswer) return IsPrivate ? null : Report(0);
                ToPc++;
                return Report(SaysMode ? ((int)Mode + 1) << 3 | (IsNew ? 0x40 : 0) | (Id == null ? 0 : 0x80) : 0);
            }

            void HearRumble()
            {
                if (Rumble != null) Rumbles.Add(Now + ":" + (Rumble.Value - 0x80));
                Rumble = null;
            }

            static byte[] Identity(string id, byte kind, int times)
            {
                byte[] bytes = Hex.Parse(id);
                byte sum = 0x5a;
                foreach (byte b in bytes) sum ^= b;
                return new byte[] { 1, (byte)times, 0x80 }.Concat(bytes).Concat(new byte[] { sum, kind, (byte)(times >> 8) }).ToArray();
            }

            public void Tell(byte message) { Told.Add(message); }

            byte[] Report(int bits) { return new byte[] { 1, (byte)(Taps && Now % 1000 >= 500 ? 0 : 1), (byte)bits, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 }; }
        }

        sealed class Run1
        {
            public DeviceBook Book = new DeviceBook();
            public int Reports;
            public string Last = "nothing";
            public BluetoothPhones.End End;
            public Func<long, bool> IsRefused = delegate { return false; };
            public readonly HashSet<string> From = new HashSet<string>(); // Which phones the input counted for.
            public bool SawIdentity;
            long now;
            public readonly Latency Latency;
            public Func<long, int> Player = delegate { return 1; };
            public Func<long, byte> Motor = delegate { return 0; };

            public Run1(ConnectionMode mode, bool isNew = false)
            {
                Latency = new Latency(() => now);
                Device device = Book.Add(Id, "Phone");
                device.Modes.Pick(mode);
                if (!isNew) device.Modes.Delivered();
            }

            public ModeSync Modes { get { return Book.Find(Id).Modes; } }

            public Run1 For(Phone phone, int ms)
            {
                long end = phone.Now + ms;
                End = BluetoothPhones.Listen(phone, Id, "Phone", Book, (c, r) =>
                    {
                        Latency.Heard(c, r);
                        Last = r == null ? "gone" : "input";
                        if (r == null) return;
                        Reports++;
                        From.Add(Book.DeviceOf(c));
                        SawIdentity |= ModeSync.IdentityOf(r) != null;
                    },
                    () => IsRefused(phone.Now), () => (now = phone.Now) >= end, () => phone.Now, () => new Feedback(Player(phone.Now), Motor(phone.Now), 0), Latency);
                return this;
            }
        }

        static void WhoIsThere(Action<string, object, object> check)
        {
            const string id = "0a1b2c3d4e5f6071";
            var phone = new Phone { Id = id };
            var run = new Run1(ConnectionMode.Automatic).For(phone, 5000);
            check("a phone says who it is before its input counts", id, string.Join(",", run.From));
            check("so it's the same one as on the other connections", id, string.Join(",", run.Book.Devices.Select(d => d.Id)));
            check("and is asked once", 1, phone.Told.Count(t => t == ModeSync.BluetoothWho));
            run.Latency.Start(Id);
            phone.Taps = true;
            run.For(phone, 25000);
            check("the latency test asks it about each press", "True False", run.Latency.IsDone + " " + run.Latency.IsUnanswered);
            check("three times, besides who it is each time it connects", 2 + 3 * Latency.Presses, phone.Told.Count(t => t == ModeSync.BluetoothWho));
            check("what it says isn't input", "False True", run.SawIdentity + " " + (run.Reports > 40));

            run = new Run1(ConnectionMode.Automatic);
            run.Book.Add(id, "Known").Modes.Hear(ConnectionMode.WiFi, false);
            run.For(new Phone { Id = id, Mode = ConnectionMode.WiFi }, 3000);
            check("keeps the name and mode it has", "Known WiFi 1", run.Book.Find(Id).Name + " " + run.Book.Find(Id).Modes.Mode + " " + run.Book.Devices.Length);
            run = new Run1(ConnectionMode.WiFi, true);
            phone = new Phone { Id = id };
            run.For(phone, 4000);
            check("what was chosen for it before v1.3 knew that still counts", "WiFi WiFi False", phone.Mode + " " + run.Book.Find(Id).Modes.Mode + " " + run.Book.Find(Id).Modes.IsNew);

            phone = new Phone { Taps = true };
            run = new Run1(ConnectionMode.Automatic).For(phone, 5000);
            run.Latency.Start(Id);
            run.For(phone, 6000);
            check("an older app can't be timed", true, run.Latency.IsUnanswered);
            check("an older app is never asked, as it would stop talking", false, phone.Told.Contains(ModeSync.BluetoothWho));
            check("and stays an entry of its own", Id, string.Join(",", run.From));
            phone = new Phone { Id = id, LostAnswers = 2 };
            run = new Run1(ConnectionMode.Automatic).For(phone, 5000);
            check("asks again if the answer got lost", id, string.Join(",", run.From));
            phone = new Phone { Id = id, LostAnswers = 999 };
            run = new Run1(ConnectionMode.Automatic).For(phone, 9000);
            check("but input matters more than knowing", "bluetooth:1 True", string.Join(",", run.From) + " " + (run.Reports > 50));

            run = new Run1(ConnectionMode.Automatic);
            phone = new Phone { Id = id, EachTime = p => { if (p.Now == 2000) run.Book.Forget(id); } };
            run.For(phone, 5000);
            check("a phone that was removed while it plays is back in the list", id, string.Join(",", run.Book.Devices.Select(d => d.Id)));
            phone.EachTime = p => { if (p.Now == 7000) run.Book.Forget(id); if (p.Now == 8000) run.Book.Find(id).Modes.Pick(ConnectionMode.WiFi); };
            run.For(phone, 5000);
            check("and a choice for it still reaches it", "WiFi False", phone.Mode + " " + run.Book.Find(id).Modes.IsNew);
            phone = new Phone { EachTime = p => { if (p.Now == 2000) run.Book.Forget(Id); } };
            run = new Run1(ConnectionMode.Automatic);
            run.For(phone, 5000);
            check("so is one with an older app", Id, string.Join(",", run.Book.Devices.Select(d => d.Id)));

            phone = new Phone { Id = id, Mode = ConnectionMode.Plain };
            run = new Run1(ConnectionMode.Plain).For(phone, 6000);
            check("a plain controller says it too", id, run.Book.DeviceOf(Id));
            check("without games noticing", true, phone.ToGames >= 58);
            phone = new Phone { Id = id };
            new Run1(ConnectionMode.Automatic) { IsRefused = now => now > 2000 }.For(phone, 9000);
            check("one that has no place hears why", ModeSync.BluetoothFull, phone.Told.Last());
        }

        static void Numbers(Action<string, object, object> check)
        {
            const string id = "0a1b2c3d4e5f6071";
            var phone = new Phone { Id = id, Kind = 0x22 };
            var run = new Run1(ConnectionMode.Automatic) { Player = now => now < 3000 ? 1 : 2 }.For(phone, 8000);
            check("a phone hears its player number, and a new one", "1 2", string.Join(" ", phone.Players.Distinct()));
            check("again and again, but not all the time", true, phone.Players.Count >= 6 && phone.Players.Count <= 10);
            check("while its input goes on", "True True", (run.Reports > 70) + " " + (phone.ToGames < 5));

            foreach (byte kind in new byte[] { 0x02, 0x01, 0x12, 0 })
            {
                phone = new Phone { Id = id, Kind = kind };
                run = new Run1(ConnectionMode.Automatic).For(phone, 8000);
                check("v1.3 never gets one, as it would stop talking, kind " + kind, "False True", phone.Told.Any(t => t >= 0x50) + " " + (phone.ToGames < 5));
            }
            phone = new Phone();
            new Run1(ConnectionMode.Automatic).For(phone, 8000);
            check("nor does v1.2", false, phone.Told.Any(t => t >= 0x50));
            phone = new Phone { Id = id, Kind = 0x22, Mode = ConnectionMode.Plain };
            new Run1(ConnectionMode.Plain).For(phone, 8000);
            check("nor a plain controller, which has none", 0, phone.Players.Count);
            phone = new Phone { Id = id, Kind = 0x22 };
            run = new Run1(ConnectionMode.WiFi, true).For(phone, 6000);
            check("a new choice still reaches it", "WiFi False", phone.Mode + " " + run.Book.Find(id).Modes.IsNew);
        }

        public static void Run(Action<string, object, object> check)
        {
            Rumbles(check);
            var phone = new Phone();
            var run = new Run1(ConnectionMode.Automatic).For(phone, 5000);
            check("a phone's input arrives", true, run.Reports > 40);
            check("and goes nowhere else once it was asked", true, phone.ToGames < 3);
            check("at the end it's let go of", "gone Stopped", run.Last + " " + run.End);

            phone = new Phone { Mode = ConnectionMode.WiFi, IsNew = true };
            run = new Run1(ConnectionMode.Automatic).For(phone, 2000);
            check("follows the phone's choice", ConnectionMode.WiFi, run.Modes.Mode);
            check("and says so, or it would stay new there", false, phone.IsNew);
            run.Modes.Pick(ConnectionMode.Bluetooth);
            run.For(phone, 3000);
            check("so a later choice here isn't undone by it", "Bluetooth Bluetooth", phone.Mode + " " + run.Modes.Mode);
            phone = new Phone();
            new Run1(ConnectionMode.Automatic).For(phone, 5000);
            check("without a new choice, it isn't told any", false, phone.Told.Any(t => t >= 0x10 && t < 0x17));
            phone = new Phone();
            run = new Run1(ConnectionMode.WinUsb, true).For(phone, 4000);
            check("the phone follows this one's", "WinUsb False", phone.Mode + " " + run.Modes.IsNew);

            phone = new Phone { SaysMode = false };
            run = new Run1(ConnectionMode.WiFi, true).For(phone, 20000);
            check("a phone with an older app can't answer, so it isn't told forever", false, run.Modes.IsNew);
            check("but its input counts", "Stopped True", run.End + " " + (run.Reports > 100));

            // Plain controllers belong to games.
            phone = new Phone { Mode = ConnectionMode.Automatic };
            run = new Run1(ConnectionMode.Plain, true).For(phone, 8000);
            check("a phone becomes a plain controller", "Plain False", phone.Mode + " " + run.Modes.IsNew);
            int before = phone.ToGames;
            run.For(phone, 5000);
            check("from then on, games get all of its input", 50, phone.ToGames - before);
            phone.Mode = ConnectionMode.Bluetooth;
            phone.IsNew = true;
            run.For(phone, 5000);
            check("and it can stop being one, without another connection to say it", ConnectionMode.Bluetooth, run.Modes.Mode);
            phone = new Phone { Mode = ConnectionMode.Plain };
            run = new Run1(ConnectionMode.Automatic).For(phone, 5000);
            check("one that already is says so", ConnectionMode.Plain, run.Modes.Mode);
            check("and is never told to go", false, phone.Told.Contains(ModeSync.BluetoothReplaced));

            phone = new Phone { SaysMode = false };
            run = new Run1(ConnectionMode.Plain).For(phone, 9000);
            check("one with an older app is left alone for good", "LeftAlone True", run.End + " " + (phone.Now < 3000));
            phone = new Phone { IsPrivate = false };
            check("so is one that was paired long ago", BluetoothPhones.End.LeftAlone, new Run1(ConnectionMode.Plain).For(phone, 9000).End);
            run = new Run1(ConnectionMode.Automatic).For(new Phone { IsPrivate = false }, 2000);
            check("which works otherwise", "input", run.Reports > 10 ? "input" : "nothing");
            run = new Run1(ConnectionMode.Plain, true).For(new Phone { IsPrivate = false }, 20000);
            check("it can be made plain too, although it never hears that", "LeftAlone False", run.End + " " + run.Modes.IsNew);

            phone = new Phone();
            run = new Run1(ConnectionMode.Automatic) { IsRefused = now => now > 2000 }.For(phone, 9000);
            check("a phone without a place is told", "Refused True", run.End + " " + (phone.Told.Last() == ModeSync.BluetoothReplaced));
            phone = new Phone { EachTime = p => p.IsGone = p.Now > 2000 };
            run = new Run1(ConnectionMode.Automatic).For(phone, 20000);
            check("a quiet phone is gone, although Windows still lists it", "Silent gone True", run.End + " " + run.Last + " " + (phone.Now < 6000));
            phone = new Phone { EachTime = p => p.IsBroken = p.Now > 2000 };
            check("so is one that Windows says is gone", "Silent gone", new Run1(ConnectionMode.Automatic).For(phone, 9000).End + " gone");

            WhoIsThere(check);
            Numbers(check);

            check("addresses", "True False False False", string.Join(" ",
                new[] { "0a1b2c3d4e5f", "000000000000", "", "not an address" }.Select(PhonePad.IsAddress)));
        }

        static void Rumbles(Action<string, object, object> check)
        {
            const string id = "0a1b2c3d4e5f6071";
            Func<long, byte> motor = now => now >= 2010 && now < 3000 ? (byte)255 : (byte)0;
            var phone = new Phone { Id = id, Kind = 0x22 };
            new Run1(ConnectionMode.Automatic) { Motor = motor }.For(phone, 6000);
            check("rumble is said, repeated and ended once", "90 90 90 90 0", string.Join(" ", phone.Rumbles.Select(r => r.Split(':')[1])));
            check("at once, and not only after the phone's next report", "2025", phone.Rumbles[0].Split(':')[0]);
            check("and the phone stays claimed meanwhile", true, phone.ToGames <= 2);
            phone = new Phone { Id = id, Kind = 2 };
            new Run1(ConnectionMode.Automatic) { Motor = motor }.For(phone, 6000);
            check("v1.3 never gets it, as it would take it for the PC app leaving", 0, phone.Rumbles.Count);
            phone = new Phone { Id = id, Kind = 0x22, Mode = ConnectionMode.Plain };
            new Run1(ConnectionMode.Plain) { Motor = motor }.For(phone, 6000);
            check("nor a phone that's a plain controller", 0, phone.Rumbles.Count);
        }
    }
}
