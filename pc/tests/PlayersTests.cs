using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Threading;

namespace Padoru
{
    static class PlayersTests
    {
        const string A = "aaaaaaaaaaaaaaaa", B = "bbbbbbbbbbbbbbbb", C = "cccccccccccccccc", D = "dddddddddddddddd", E = "eeeeeeeeeeeeeeee", Bluetooth = "bluetooth:1";

        /// <summary>Stands in for Windows and its driver: a new controller takes the lowest free place.</summary>
        sealed class World
        {
            public readonly List<Pad> Pads = new List<Pad>();
            public readonly Dictionary<string, string> Cables = new Dictionary<string, string>();
            public readonly Players Players;
            public int Real, Taken, Plugged, Changes; // Taken is the place of a real one.
            public Action WhilePlugging;
            public readonly List<string> Moves = new List<string>();
            public long Now = 100000;
            public Exception Failure;
            public bool HasNoPlace, KeepsNone;
            public readonly List<string> Order = new List<string>(); // As the user wants it.

            public World()
            {
                Players = new Players(PlugIn, () => Real, c => Cables.ContainsKey(c) ? Cables[c] : c, () => Changes++, () => Now, () => !KeepsNone, d => Order.IndexOf(d));
                Players.Moved += (from, to) => Moves.Add(from + ">" + to);
                Players.Tend();
            }

            IPad PlugIn()
            {
                if (Failure != null) throw Failure;
                Plugged++;
                int place = HasNoPlace ? 0 : Enumerable.Range(1, 9).First(p => p != Taken && Pads.All(x => x.Place != p));
                if (WhilePlugging != null) WhilePlugging();
                if (place > Players.Max) place = 0;
                var pad = new Pad { World = this, Place = place };
                Pads.Add(pad);
                return pad;
            }

            /// <summary>Phones repeat themselves, so this lets time go by while these keep sending.</summary>
            public void Run(int ms, params string[] sending)
            {
                for (long end = Now + ms; Now < end;)
                {
                    Now += 100;
                    foreach (string connection in sending) Players.Report(connection, Pressed(0));
                    Players.Retry();
                    Players.Tend();
                }
            }

            /// <summary>Such as "1:aa 2:- 3:bb", by place. A dash is a controller that nobody uses.</summary>
            public string Seats
            {
                get { return string.Join(" ", Players.Now().Select(p => p.Place + ":" + (p.Connection == null ? "-" : p.Connection.Substring(0, 2)))); }
            }

            /// <summary>The buttons that games see at this place.</summary>
            public int At(int place) { return Pads.Single(p => p.Place == place).Buttons; }
        }

        sealed class Pad : IPad
        {
            public World World;
            public int? Place { get; set; }
            public bool Refuses;
            public Motors Motors { get; set; }
            public ManualResetEvent Busy; // Windows takes its time until this is set.
            public Exception Failure;
            public int Buttons;
            public readonly List<int> All = new List<int>();

            public bool Send(byte[] report)
            {
                if (Busy != null) Busy.WaitOne(5000);
                if (Failure != null) throw Failure;
                if (Refuses) return false;
                Buttons = BitConverter.ToUInt16(report, 0);
                All.Add(Buttons);
                return true;
            }

            public void Dispose() { World.Pads.Remove(this); }
        }

        const int ButtonA = 0x1000, ButtonB = 0x2000;

        static byte[] Pressed(byte buttons)
        {
            var report = new byte[14];
            report[0] = 1;
            report[1] = buttons;
            report[3] = 8;
            return report;
        }

        /// <summary>The window asks all the time, so it would freeze.</summary>
        static void SlowWindows(Action<string, object, object> check)
        {
            var w = new World();
            w.Players.Report(A, Pressed(1));
            w.Players.Tend();
            w.Players.Report(A, Pressed(1));
            using (var busy = new ManualResetEvent(false))
            using (var answered = new ManualResetEvent(false))
            {
                w.Pads[0].Busy = busy;
                var phone = new Thread(() => w.Players.Report(A, Pressed(0)));
                phone.Start();
                Thread.Sleep(100);
                string seen = null;
                var window = new Thread(() =>
                {
                    int[] presses;
                    bool isThere = w.Players.Look(1, out presses) != null;
                    seen = w.Players.Now().Count + " " + isThere + " " + w.Players.IsUsed(1);
                    answered.Set();
                });
                window.Start();
                check("the window never waits for Windows to take a report", true, answered.WaitOne(1000));
                busy.Set();
                phone.Join();
                window.Join();
                check("and still sees the controller", "1 True True", seen);
            }
        }

        public static void Run(Action<string, object, object> check)
        {
            Rumble(check);
            SlowWindows(check);
            Seats(check);
            Handover(check);
            Unknown(check);
            Full(check);
            Swap(check);
            Reorder(check);
            FreePlaces(check);
            Numbers(check);
            SavedOrder(check);
            Failures(check);
            Plain(check);
        }

        /// <summary>What each phone is told.</summary>
        static void Numbers(Action<string, object, object> check)
        {
            var w = new World();
            check("nobody has a number before there's input", 0, w.Players.PlaceOf(A));
            foreach (string phone in new[] { A, B }) w.Players.Report(phone, Pressed(0));
            w.Run(1500, A, B);
            Func<string> numbers = () => w.Players.PlaceOf(A) + " " + w.Players.PlaceOf(B) + " " + w.Players.PlaceOf(C);
            check("each phone has its number", "1 2 0", numbers());
            w.Players.Move(1, 2);
            check("which moves with it", "2 1 0", numbers());
            w.Cables[Bluetooth] = A;
            check("another connection of the same phone has the same one", 2, w.Players.PlaceOf(Bluetooth));
            w.Players.Report(Bluetooth, Pressed(0));
            w.Players.Report(A, null);
            check("so it stays while the phone moves over", "2 2", w.Players.PlaceOf(A) + " " + w.Players.PlaceOf(Bluetooth));
            w.Players.Report(Bluetooth, null);
            check("until it's gone", "0 1", w.Players.PlaceOf(A) + " " + w.Players.PlaceOf(B));

            w = new World { Real = 3 };
            foreach (string phone in new[] { A, B }) w.Players.Report(phone, Pressed(0));
            w.Run(1500, A, B);
            check("one without a place has none", 0, w.Players.PlaceOf(B));
        }

        static void Reorder(Action<string, object, object> check)
        {
            var w = new World();
            foreach (string phone in new[] { A, B, C }) w.Players.Report(phone, Pressed(0));
            w.Run(1500, A, B, C);
            check("moving the first one to the end", "True 1:bb 2:cc 3:aa", w.Players.Move(1, 3) + " " + w.Seats);
            check("and back", "True 1:aa 2:bb 3:cc", w.Players.Move(3, 1) + " " + w.Seats);
            check("moving to its own place changes nothing", "False 1:aa 2:bb 3:cc", w.Players.Move(2, 2) + " " + w.Seats);
            w.Players.Report(A, Pressed(1));
            w.Players.Move(1, 2);
            check("nothing stays pressed", "0 0", w.At(1) + " " + w.At(2));
            w.Players.Report(A, Pressed(1));
            check("a held button goes on at the new place", "0 " + ButtonA, w.At(1) + " " + w.At(2));

            w = new World { Real = 1 };
            w.Pads[0].Place = 1;
            w.Players.Report(A, Pressed(0));
            w.Players.Report(B, Pressed(0));
            w.Run(1500, A, B);
            w.Pads[1].Place = 3; // As a real one has the second.
            check("others keep their place in between", "True 1:bb 3:aa", w.Players.Move(1, 3) + " " + w.Seats);

            w.Players.Report(A, Pressed(1));
            w.Players.Report(A, Pressed(0));
            int[] presses;
            check("a quick tap can still be shown", "0 1", BitConverter.ToUInt16(w.Players.Look(3, out presses), 0) + " " + presses[12]);
            w.Players.Look(3, out presses);
            check("but only once", 0, presses.Sum());
            for (int i = 0; i < 5; i++) w.Players.Report(A, Pressed(1));
            w.Players.Look(3, out presses);
            check("a held button is one press", 1, presses[12]);
            w.Players.Report(A, Pressed(1));
            w.Players.Look(3, out presses);
            check("also when it's looked at in between", 0, presses[12]);
            w.Players.Report(A, Pressed(0));
            w.Players.Report(A, Pressed(1));
            w.Players.Move(3, 1);
            w.Players.Look(1, out presses);
            check("a tap from before the order changed isn't shown at the new place", 0, presses.Sum());
            check("there's nothing to see at a place without a controller", null, w.Players.Look(2, out presses));
        }

        /// <summary>Windows gives a new controller the lowest free place, so the others have to be filled for a moment.</summary>
        static void FreePlaces(Action<string, object, object> check)
        {
            var w = new World();
            w.Players.Report(A, Pressed(1));
            check("a place without a controller can be chosen", true, w.Players.Move(1, 4));
            check("the phone plays on where it is until then", "1:aa 4", w.Seats + " " + w.Players.Target);
            w.Run(100, A);
            check("the last place, with nobody in between", "4:aa 0 1>4", w.Seats + " " + w.Players.Target + " " + string.Join(" ", w.Moves));
            check("the other controllers are gone", 1, w.Pads.Count);
            w.Players.Report(A, Pressed(1));
            check("its buttons reach the new place", ButtonA, w.At(4));
            w.Run(3 * Players.KeepMs, A);
            check("it stays there", "4:aa", w.Seats);
            w.Players.Move(4, 1);
            w.Run(100, A);
            check("and back to the first", "1:aa", w.Seats);

            w = new World();
            foreach (string phone in new[] { A, B }) w.Players.Report(phone, Pressed(0));
            w.Run(1500, A, B);
            w.Players.Move(1, 4);
            w.Run(100, A, B);
            check("nobody else moves", "2:bb 4:aa", w.Seats);
            w.Players.Move(2, 1);
            w.Run(100, A, B);
            check("into the gap", "1:bb 4:aa", w.Seats);
            w.Players.Report(C, Pressed(0));
            w.Run(1500, A, B, C);
            check("a new phone gets the first free place", "1:bb 2:cc 4:aa", w.Seats);
            w.Run(20000, A, B, C);
            check("the order that was saved doesn't undo it", "1:bb 2:cc 4:aa", w.Seats);

            w = new World { Real = 1, Taken = 1 };
            w.Pads[0].Place = 2;
            foreach (string phone in new[] { A, B }) w.Players.Report(phone, Pressed(0));
            w.Run(1500, A, B);
            check("next to a real one", "2:aa 3:bb", w.Seats);
            w.Players.Move(2, 1);
            w.Run(100, A, B);
            check("its place can't be had", "2:aa 3:bb 0 2", w.Seats + " " + w.Players.Target + " " + w.Pads.Count);
            w.Real = w.Taken = 0;
            w.Players.Move(2, 1);
            w.Run(100, A, B);
            check("once it's gone, it can", "1:aa 3:bb", w.Seats);

            w = new World { Real = 2, Taken = 2 };
            w.Players.Report(A, Pressed(0));
            w.Players.Move(1, 4);
            w.WhilePlugging = () => w.Taken = 4; // Another one came first.
            w.Run(100, A);
            check("if someone else gets it first, nothing changes", "1:aa 0 1", w.Seats + " " + w.Players.Target + " " + w.Pads.Count);

            w = new World();
            w.Players.Report(A, Pressed(0));
            w.Players.Move(1, 3);
            w.Players.Report(A, null);
            w.Run(100);
            check("a phone that left isn't moved", "1:- 0 1", w.Seats + " " + w.Players.Target + " " + w.Pads.Count);
            w.Players.Report(A, Pressed(0));
            w.Players.Move(1, 3);
            w.WhilePlugging = () => w.Players.Report(A, null);
            w.Run(100);
            check("also if it leaves in the middle", "1:- 1", w.Seats + " " + w.Pads.Count);

            w = new World();
            w.Players.Report(A, Pressed(0));
            w.Players.Move(1, 3);
            w.Failure = new InvalidOperationException();
            w.Run(100, A);
            check("a failure leaves everything as it was", "1:aa 0 1", w.Seats + " " + w.Players.Target + " " + w.Pads.Count);
            w.Failure = null;
            w.Players.Move(1, 3);
            w.Players.Move(1, 2);
            w.Run(100, A);
            check("the last choice counts", "2:aa", w.Seats);
            check("no such place", "False False False", w.Players.Move(2, 5) + " " + w.Players.Move(2, 0) + " " + w.Players.Move(3, 1));
            w.Players.Report(A, null);
            check("nobody to move", false, w.Players.Move(2, 1));
        }

        static void SavedOrder(Action<string, object, object> check)
        {
            var w = new World();
            w.Order.AddRange(new[] { A, B });
            w.Players.Report(B, Pressed(0));
            w.Run(1000, B);
            w.Players.Report(A, Pressed(0));
            w.Run(1500, A, B);
            check("phones that join together get the order that was chosen before", "1:aa 2:bb", w.Seats);
            w.Players.Move(1, 2);
            w.Run(1000, A, B);
            check("a choice made now isn't undone", "1:bb 2:aa", w.Seats);

            w = new World();
            w.Order.AddRange(new[] { A, B });
            w.Players.Report(B, Pressed(0));
            w.Run(Players.TogetherMs + 1000, B);
            w.Players.Report(A, Pressed(0));
            w.Run(1500, A, B);
            check("nobody who plays already is moved", "1:bb 2:aa", w.Seats);

            w = new World();
            w.Order.Add(A);
            w.Players.Report(B, Pressed(0));
            w.Players.Report(C, Pressed(0));
            w.Players.Report(A, Pressed(0));
            w.Run(2500, A, B, C);
            check("new phones come after known ones, in the order they came", "1:aa 2:bb 3:cc", w.Seats);
        }

        static void Seats(Action<string, object, object> check)
        {
            var w = new World();
            check("a controller is there before any phone", "1:-", w.Seats);
            w.Players.Report(A, Pressed(1));
            check("the first phone gets it at once", "1:aa", w.Seats);
            check("and its input arrives", ButtonA, w.At(1));
            w.Players.Report(B, Pressed(2));
            check("connecting never waits for Windows", 1, w.Plugged);
            check("a second phone doesn't disturb the first", ButtonA, w.At(1));
            w.Players.Tend();
            check("then gets its own controller", "1:aa 2:bb", w.Seats);
            check("with what it pressed meanwhile", ButtonB, w.At(2));

            w.Players.Report(A, null);
            check("a phone that goes quiet lets go of everything", 0, w.At(1));
            w.Run(1000, B);
            w.Players.Report(C, Pressed(1));
            w.Run(1000, B, C);
            check("a new phone doesn't take the place of one that just dropped out", "1:- 2:bb 3:cc", w.Seats);
            w.Players.Report(A, Pressed(1));
            check("which gets its place back at once", "1:aa 2:bb 3:cc", w.Seats);

            w.Players.Report(A, null);
            w.Run(Players.KeepMs - 200, B, C);
            check("its place is kept for a while", 3, w.Pads.Count);
            w.Run(400, B, C);
            check("after that anyone can have it, and nobody else moves", "1:- 2:bb 3:cc", w.Seats);
            check("so someone who's left alone can still become player 1", "True 1:bb 2:- 3:cc", w.Players.Move(2, 1) + " " + w.Seats);
            w.Players.Move(1, 2);
            w.Players.Report(B, null);
            w.Players.Report(C, null);
            w.Run(2 * Players.KeepMs);
            check("one controller always stays, as games cope badly without", 1, w.Pads.Count);
            check("the first one of them", "1:-", w.Seats);
            w.Players.Dispose();
            check("closing unplugs all of them", 0, w.Pads.Count);

            w = new World { Real = 1 };
            w.Players.Report(A, Pressed(1), false);
            w.Run(500);
            check("one that isn't allowed gets no place", "1:-", w.Seats);
            w.Players.Report(A, Pressed(1));
            check("until it is", "1:aa", w.Seats);
            w.Players.Report(A, Pressed(1), false);
            check("and lets go once it isn't", "1:- 0", w.Seats + " " + w.At(1));
            w.Players.Report(A, new byte[] { 9, 9 });
            check("other messages change nothing", 0, w.At(1));
        }

        static void Handover(Action<string, object, object> check)
        {
            var w = new World();
            w.Cables["usb:1"] = A;
            w.Players.Report(A, Pressed(1));
            w.Players.Report("usb:1", Pressed(2));
            w.Players.Tend();
            check("a phone on two connections is one player", "1:us", w.Seats);
            check("and the one that started last counts", ButtonB, w.At(1));
            w.Players.Report(A, Pressed(1));
            check("the other can't take it back by carrying on", ButtonB, w.At(1));
            w.Players.Report("usb:1", null);
            check("without the cable, it goes on over Wi-Fi", "1:aa " + ButtonA, w.Seats + " " + w.At(1));
            w.Players.Report("usb:1", Pressed(2));
            w.Players.Report(A, null);
            check("the old connection going quiet changes nothing", "1:us " + ButtonB, w.Seats + " " + w.At(1));
            w.Players.Report("usb:1", null);
            check("after both, nothing stays pressed", 0, w.At(1));
        }

        /// <summary>A phone on Bluetooth can't say who it is, and one on the cable takes a moment.</summary>
        static void Unknown(Action<string, object, object> check)
        {
            var w = new World();
            w.Players.Report(A, Pressed(1));
            w.Players.Report(A, null);
            w.Players.Report(Bluetooth, Pressed(2));
            check("a phone that moved to Bluetooth keeps its place", "1:bl", w.Seats);
            w.Players.Report(A, Pressed(1)); // Bluetooth only counts as gone a few seconds later.
            w.Run(Players.DecideMs + 500, A);
            check("and when it moves back, although Bluetooth isn't over yet", "1:aa", w.Seats);
            w.Players.Report(Bluetooth, null);
            check("which changes nothing once it is", 1, w.Plugged);

            w = new World();
            w.Players.Report(Bluetooth, Pressed(1));
            w.Players.Report(A, Pressed(2));
            w.Run(Players.DecideMs - 200, Bluetooth, A);
            check("it takes a moment to see that they're two phones", 1, w.Plugged);
            w.Run(400, Bluetooth, A);
            check("then both play", "1:bl 2:aa", w.Seats);

            w = new World();
            w.Players.Report("usb:1", Pressed(1));
            check("a phone on the cable plays before it says who it is", "1:us", w.Seats);
            w.Cables["usb:1"] = A;
            w.Players.Report("usb:1", Pressed(1));
            w.Players.Report("usb:1", null);
            w.Players.Report(A, Pressed(1));
            check("and is known from then on", "1:aa", w.Seats);

            w = new World();
            w.Players.Report(A, Pressed(1));
            w.Players.Report("usb:1", Pressed(2));
            w.Players.Tend();
            w.Cables["usb:1"] = A;
            w.Players.Report("usb:1", Pressed(2));
            w.Run(2000, "usb:1", A);
            check("one that turns out to be playing already stays one player", "1:us 1", w.Seats + " " + w.Plugged);
        }

        static void Full(Action<string, object, object> check)
        {
            var w = new World();
            string[] four = { A, B, C, D }, five = { A, B, C, D, E };
            w.Run(1000, four);
            check("four phones", "1:aa 2:bb 3:cc 4:dd", w.Seats);
            w.Run(1000, five);
            check("a fifth gets no place", "1:aa 2:bb 3:cc 4:dd", w.Seats);
            check("and is told why, the others aren't", "Full None", w.Players.RefusalOf(E) + " " + w.Players.RefusalOf(D));
            check("so is this PC", Refusal.Full, w.Players.Notice);
            check("nothing extra is plugged in, not even briefly", 4, w.Plugged);
            w.Players.Report(E, null);
            check("it isn't refused any more once it's gone", Refusal.None, w.Players.RefusalOf(E));
            check("but this PC still says so for a moment", Refusal.Full, w.Players.Notice);
            w.Run(Players.NoticeMs, four);
            check("not for long", Refusal.None, w.Players.Notice);
            w.Players.Report(B, null);
            w.Run(500, A, C, D, E);
            check("one that left makes room", "1:aa 2:ee 3:cc 4:dd", w.Seats);
            check("without plugging anything in", 4, w.Plugged);

            w = new World { Real = 2 };
            w.Run(1000, A, B, C);
            check("real controllers count too", "1:aa 2:bb Full", w.Seats + " " + w.Players.RefusalOf(C));
            w.Real = 1;
            w.Run(500, A, B, C);
            check("until they leave", "1:aa 2:bb 3:cc None", w.Seats + " " + w.Players.RefusalOf(C));

            w = new World();
            w.Run(1000, four);
            w.Real = 1;
            w.Run(500, four);
            check("if a real one joins, the last phone gives up its place", "1:aa 2:bb 3:cc", w.Seats);
            check("and is told why", "GaveUp GaveUp", w.Players.RefusalOf(D) + " " + w.Players.Notice);
            w.Run(20000, four);
            check("also later", Refusal.GaveUp, w.Players.RefusalOf(D));
            w.Real = 0;
            w.Run(500, four);
            check("it's back once the real one leaves", "1:aa 2:bb 3:cc 4:dd None", w.Seats + " " + w.Players.RefusalOf(D));
            w.Players.Report(B, null);
            w.Real = 1;
            w.Run(500, A, C, D);
            check("a place that nobody uses goes first", "1:aa 3:cc 4:dd None", w.Seats + " " + w.Players.Notice);

            w = new World();
            w.Real = 4;
            w.Run(500);
            w.Run(500, A);
            check("four real ones leave none", " Full", w.Seats + " " + w.Players.RefusalOf(A));
        }

        static void Swap(Action<string, object, object> check)
        {
            var w = new World();
            w.Run(500, A, B);
            w.Players.Report(A, Pressed(1));
            w.Players.Report(B, Pressed(2));
            check("two players change places", true, w.Players.Move(1, 2));
            check("the controllers don't", "1:bb 2:aa 2", w.Seats + " " + w.Plugged);
            check("both let go of everything first", "0 0", w.At(1) + " " + w.At(2));
            w.Players.Report(A, Pressed(1));
            check("then go on at the new place", "0 " + ButtonA, w.At(1) + " " + w.At(2));
            w.Players.Report(A, null);
            check("they can also move to a place that nobody uses", true, w.Players.Move(1, 2));
            check("which is then kept for the other one", "1:- 2:bb", w.Seats);
            w.Players.Report(A, Pressed(1));
            check("who comes back there", "1:aa 2:bb", w.Seats);
        }

        static void Failures(Action<string, object, object> check)
        {
            var w = new World();
            w.Run(500, A, B);
            w.Players.Report(B, Pressed(2));
            Pad second = w.Pads[1];
            second.Refuses = true;
            w.Players.Report(B, null);
            w.Players.Retry();
            check("a refused report isn't delivered", ButtonB, second.Buttons);
            second.Refuses = false;
            w.Players.Retry();
            check("but it is once possible, so nothing stays pressed", 0, second.Buttons);
            int count = second.All.Count;
            w.Players.Retry();
            check("and only once", count, second.All.Count);

            second.Refuses = true;
            w.Run(Players.DeadMs - 200, A, B);
            check("a short hiccup is fine", true, w.Pads.Contains(second));
            w.Run(400 + Players.RetryMs, A, B);
            check("a controller that stays dead gets replaced", "False 3", w.Pads.Contains(second) + " " + w.Plugged);
            check("for the same phone, and the other one plays on", "1:aa 2:bb", w.Seats);
            w.Players.Report(A, Pressed(1));
            check("without noticing", ButtonA, w.At(1));

            w.Pads[1].Failure = new IOException("broken");
            w.Failure = new IOException("no more");
            w.Players.Report(B, Pressed(2));
            w.Run(Players.RetryMs + 500, A, B);
            check("a phone whose controller can't be replaced doesn't stop the others", "1:aa", w.Seats);
            check("nor does that count as full", Refusal.None, w.Players.RefusalOf(B));
            w.Failure = null;
            w.Run(Players.RetryMs + 500, A, B);
            check("it keeps trying", "1:aa 2:bb", w.Seats);

            w.HasNoPlace = true;
            w.Run(1000, A, B, C);
            check("one that Windows has no place for is unplugged again", 2, w.Pads.Count);
            check("and its phone refused", Refusal.Full, w.Players.RefusalOf(C));

            w = new World();
            w.Pads[0].Failure = new IOException("broken");
            w.Failure = new DriverMissingException();
            w.Players.Report(A, Pressed(1));
            string thrown = "nothing";
            try
            {
                w.Run(Players.RetryMs + 500, A);
            }
            catch (DriverMissingException)
            {
                thrown = "driver missing";
            }
            check("without any controller, the app has to know", "driver missing", thrown);
        }

        /// <summary>A phone that games see by itself, as a plain controller, needs none from here.</summary>
        static void Plain(Action<string, object, object> check)
        {
            var w = new World();
            w.KeepsNone = true;
            w.Run(500);
            check("next to a plain controller, there's none that nobody uses", 0, w.Pads.Count);
            w.Players.Report(Bluetooth, Pressed(1));
            w.Players.Tend();
            check("another phone still gets one, at once", "1:bl " + ButtonA, w.Seats + " " + w.At(1));
            w.Run(500, Bluetooth, A);
            w.Run(1000, Bluetooth, A);
            check("so does the next", "1:bl 2:aa", w.Seats);
            w.Players.Report(Bluetooth, null);
            w.Run(1000, A);
            check("dropping out still keeps the place", "1:- 2:aa", w.Seats);
            w.Players.Release(Bluetooth);
            w.Run(500, A);
            check("becoming a plain controller doesn't, and the other isn't disturbed", "2:aa", w.Seats);
            w.Players.Release(E);
            w.Players.Release(A);
            w.Run(500, A);
            check("one that's still sending can't lose its place by that", "2:aa", w.Seats);
            w.Players.Report(A, Pressed(1));
            check("a controller that's in use lights up", true, w.Players.IsUsed(2));
            w.Players.Report(A, Pressed(0));
            check("long enough to see a quick tap", true, w.Players.IsUsed(2));
            w.Run(500, A);
            check("and goes dark after", "False False", w.Players.IsUsed(2) + " " + w.Players.IsUsed(4));
            w.KeepsNone = false;
            w.Players.Report(A, null);
            w.Run(2 * Players.KeepMs);
            check("without a plain one, a controller stays as always", "2:-", w.Seats);
        }

        /// <summary>What the game wants each phone to do, as "large/small".</summary>
        static void Rumble(Action<string, object, object> check)
        {
            var world = new World();
            Func<string> felt = () => string.Join(" ", new[] { A, B }.Select(c => world.Players.MotorsOf(c)).Select(m => m.Large + "/" + m.Small));
            world.Run(2000, A);
            world.Run(2000, A, B);
            check("nobody feels anything at first", "0/0 0/0", felt());
            world.Pads.Single(p => p.Place == 1).Motors = new Motors(200, 50);
            check("only player 1 feels it", "200/50 0/0", felt());
            world.Pads.Single(p => p.Place == 2).Motors = new Motors(0, 99);
            check("two at once, each their own", "200/50 0/99", felt());
            world.Players.Move(1, 2);
            check("after changing places, it's the other way round", "0/99 200/50", felt());
            world.Players.Report(A, null);
            world.Run(1000, B);
            check("who leaves feels nothing", "0/0 200/50", felt());
            world.Cables["usb:1"] = B;
            world.Players.Report("usb:1", Pressed(0));
            world.Run(500, B, "usb:1");
            check("only on the connection that's used", "0/0 200/50", world.Players.MotorsOf(B).Large + "/" + world.Players.MotorsOf(B).Small + " " + world.Players.MotorsOf("usb:1").Large + "/" + world.Players.MotorsOf("usb:1").Small);
            world.Players.Dispose();
            check("nothing is left after closing", "0/0", world.Players.MotorsOf("usb:1").Large + "/" + world.Players.MotorsOf("usb:1").Small);
        }
    }
}
