using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    /// <summary>How strongly a game wants each motor of a controller to run.</summary>
    struct Motors
    {
        public readonly byte Large, Small;

        public Motors(byte large, byte small)
        {
            Large = large;
            Small = small;
        }
    }

    /// <summary>A virtual controller that games see. It's plugged in until it's disposed.</summary>
    interface IPad : IDisposable
    {
        /// <summary>The player number that Windows gave it, from 1. 0 if there was none left, or null if Windows doesn't say.</summary>
        int? Place { get; }

        /// <summary>Returns false if it can't take the Xbox report yet.</summary>
        bool Send(byte[] report);

        /// <summary>What the game wants right now. Never waits for Windows.</summary>
        Motors Motors { get; }
    }

    /// <summary>Why a phone has no place: they were all taken, or it had to make room for a real controller.</summary>
    enum Refusal { None, Full, GaveUp }

    /// <summary>One of Padoru's virtual controllers, and who uses it.</summary>
    sealed class Player
    {
        public int Place;
        public string Connection; // Null while nobody does.
        public byte[] State; // The Xbox report that games see.
    }

    /// <summary>
    /// Gives every phone a virtual controller of its own. Most games use XInput, which has only 4 places, real controllers included, so
    /// this never plugs in more than fit. Safe to call from any thread.
    ///
    /// A phone that drops out finds its place again for a while. Controllers never move, as games would lose track of them.
    /// </summary>
    sealed class Players : IDisposable
    {
        public const int Max = 4;

        /// <summary>How long a controller stays after its phone left.</summary>
        public const int KeepMs = 60000;

        /// <summary>How long a virtual controller can refuse reports before it needs replacing, and until the next try.</summary>
        public const int DeadMs = 3000, RetryMs = 3000;

        /// <summary>How long it can take to see whether a connection is another phone, or one that just moved to it.</summary>
        public const int DecideMs = 1000;

        /// <summary>How long to say on this PC that a phone was refused, as phones leave once they're told.</summary>
        public const int NoticeMs = 10000;

        /// <summary>Phones that join within this time get the order that the user chose before, instead of who was faster.</summary>
        public const int TogetherMs = 10000;

        /// <summary>How long a quick tap can still be seen.</summary>
        const int UsedMs = 150;

        const int QuietMs = 400; // Phones repeat themselves much more often, but some connections notice only later that one left.

        sealed class Link
        {
            public string Connection, Device;
            public byte[] State;
            public bool IsAllowed;
            public long Order, Started, Heard;
        }

        sealed class Slot
        {
            public IPad Pad;
            public string Device; // Whose place it is, also while it's gone. Null if it never was anyone's.
            public string Connection; // The one in use, or null.
            public long EmptySince, Heard, RefusedSince;
            public byte[] State = XboxReport.Neutral, Undelivered;
            public bool IsDead;
            public long? Joined; // When its phone got it, or null if the order was chosen since.
            public int[] Presses = new int[Padoru.Presses.Count]; // See Look.
            public long? Used; // When something was pressed or moved last.
            public int Place { get { return Pad.Place ?? 0; } }
        }

        /// <summary>A controller as the window sees it.</summary>
        sealed class Seat
        {
            public Slot Slot; // Also the lock for its State, Presses and Used, which is never held for long.
            public int Place;
            public string Connection;
        }

        readonly Func<IPad> plugIn;
        readonly Func<int> others;
        readonly Func<string, string> deviceOf;
        readonly Action onChange;
        readonly Func<long> clock;
        readonly Func<bool> keepsOne;
        readonly Func<string, int> rankOf;
        readonly object gate = new object(); // Can be held while Windows takes a report, so the window must never need it.
        volatile Seat[] seats = new Seat[0]; // By place. Replaced, never changed.
        readonly Dictionary<string, Link> links = new Dictionary<string, Link>(); // Everything that sends, by connection.
        readonly List<Slot> slots = new List<Slot>();
        readonly Dictionary<string, Refusal> refused = new Dictionary<string, Refusal>(); // By phone.
        Refusal notice;
        Slot moving; // To the free place Target, as soon as there is a controller.
        volatile int target;
        long noticeMs, nextTryMs = long.MinValue, count;

        /// <param name="plugIn">Makes a virtual controller. This can take long.</param>
        /// <param name="others">Counts the controllers that aren't from here.</param>
        /// <param name="deviceOf">Tells which phone a connection belongs to.</param>
        /// <param name="onChange">Called when someone joins, leaves, moves or is refused.</param>
        /// <param name="clock">Milliseconds since any fixed point.</param>
        /// <param name="rankOf">Where a phone comes in the user's order, from 0. Negative if it isn't in it.</param>
        /// <param name="keepsOne">Whether to have a controller that nobody uses, as many games look for one only when they start.</param>
        public Players(Func<IPad> plugIn, Func<int> others, Func<string, string> deviceOf, Action onChange, Func<long> clock, Func<bool> keepsOne,
            Func<string, int> rankOf)
        {
            this.plugIn = plugIn;
            this.others = others;
            this.deviceOf = deviceOf;
            this.onChange = onChange;
            this.clock = clock;
            this.keepsOne = keepsOne;
            this.rankOf = rankOf;
        }

        /// <summary>Called when a phone was moved from one place to another, as the user chose.</summary>
        public event Action<int, int> Moved;

        /// <summary>The free place that a phone is about to move to, or 0. Never waits for Windows.</summary>
        public int Target { get { return target; } }

        /// <summary>Why a phone was refused, now or a moment ago.</summary>
        public Refusal Notice
        {
            get { lock (gate) return refused.Count > 0 || clock() - noticeMs < NoticeMs ? notice : Refusal.None; }
        }

        public Refusal RefusalOf(string connection)
        {
            lock (gate)
            {
                Link link;
                Refusal why;
                return links.TryGetValue(connection, out link) && refused.TryGetValue(link.Device, out why) ? why : Refusal.None;
            }
        }

        /// <summary>
        /// The player number of the phone on this connection, or 0 if it has none. It's the same on all of a phone's connections, so
        /// it doesn't change while the phone moves to another one. Never waits for Windows.
        /// </summary>
        public int PlaceOf(string connection)
        {
            string device = deviceOf(connection);
            Seat seat = seats.FirstOrDefault(s => s.Connection != null && deviceOf(s.Connection) == device);
            return seat == null ? 0 : seat.Place;
        }

        /// <summary>What the game wants the phone on this connection to feel. Nothing on those that it doesn't use. Never waits for Windows.</summary>
        public Motors MotorsOf(string connection)
        {
            Seat seat = seats.FirstOrDefault(s => s.Connection == connection);
            return seat == null ? new Motors() : seat.Slot.Pad.Motors;
        }

        /// <summary>All virtual controllers, by place.</summary>
        public List<Player> Now()
        {
            return seats.Select(s => new Player { Place = s.Place, Connection = s.Connection, State = s.Slot.State }).ToList();
        }

        /// <summary>Never waits for Windows. A phone that needs another controller gets it from <see cref="Tend"/>.</summary>
        /// <param name="report">The phone's report, or null if it went quiet.</param>
        /// <param name="isAllowed">False if the user chose another connection. It then lets go like a quiet one.</param>
        public void Report(string connection, byte[] report, bool isAllowed = true)
        {
            byte[] state = report == null ? null : XboxReport.FromPhone(report);
            if (report != null && state == null) return;
            lock (gate)
            {
                Link link;
                links.TryGetValue(connection, out link);
                if (state == null)
                {
                    if (link == null) return;
                    links.Remove(connection);
                }
                else
                {
                    if (link == null) links[connection] = link = new Link { Connection = connection, Order = ++count };
                    if (isAllowed && !link.IsAllowed) link.Started = clock();
                    link.IsAllowed = isAllowed;
                    link.State = state;
                    link.Heard = clock();
                    Identify(link, deviceOf(connection));
                }
                Settle(link);
            }
        }

        /// <summary>
        /// Call this often. Sends again what was refused, or a lost release would leave a button pressed.
        /// </summary>
        public void Retry()
        {
            lock (gate)
                foreach (Slot slot in slots.Where(s => s.Undelivered != null && !s.IsDead))
                {
                    Deliver(slot, slot.Undelivered);
                    if (slot.Undelivered != null && clock() - slot.RefusedSince >= DeadMs) slot.IsDead = true;
                }
        }

        /// <summary>This phone won't be back soon, so its place isn't kept. Does nothing while it's sending.</summary>
        public void Release(string device)
        {
            lock (gate)
                foreach (Slot slot in slots.Where(s => s.Device == device && s.Connection == null))
                {
                    slot.Device = null;
                    slot.EmptySince = clock() - KeepMs;
                }
        }

        /// <summary>
        /// Plugs controllers in and out. Call this regularly, always from the same thread, as Windows can take long. Throws
        /// if there's no controller at all and none can be made.
        /// </summary>
        public void Tend()
        {
            if (target != 0) TakeFree();
            int real = others();
            bool mayBeIdle = keepsOne();
            var gone = new List<Slot>();
            bool isNeeded, isSorted;
            lock (gate)
            {
                foreach (Slot dead in slots.Where(s => s.IsDead).ToList())
                {
                    Log.Write("Virtual controller " + dead.Place + " stopped responding.");
                    Remove(dead, gone);
                    nextTryMs = clock() + RetryMs;
                }
                foreach (Slot old in slots.Where(s => s.Connection == null && (clock() - s.EmptySince >= KeepMs || !mayBeIdle && s.Device == null))
                    .OrderByDescending(s => s.Place).ToList())
                {
                    // One before a phone stays, or that phone couldn't become an earlier player any more.
                    if (!mayBeIdle || slots.Count > 1 && slots.All(s => s.Place <= old.Place)) Remove(old, gone);
                    else old.Device = null;
                }
                while (slots.Count > 0 && slots.Count + real > Max)
                {
                    Slot last = slots.OrderBy(s => s.Connection == null).ThenBy(s => s.Place).Last();
                    if (last.Connection != null) Refuse(last.Device, Refusal.GaveUp);
                    Remove(last, gone);
                }
                Settle(null);
                isSorted = Sort();
                Publish();
                isNeeded = MakeRoom(real, mayBeIdle) && clock() >= nextTryMs;
            }
            foreach (Slot slot in gone) slot.Pad.Dispose();
            if (gone.Count > 0 || isSorted) onChange();
            if (isNeeded) Add();
        }

        /// <summary>
        /// Moves a player to another place. If that's in use too, those in between close the gap. If it has no controller yet,
        /// only this player moves, with the next <see cref="Tend"/>. Returns false if it can't be done.
        /// </summary>
        public bool Move(int from, int to)
        {
            lock (gate)
            {
                moving = null;
                target = 0;
                List<Slot> own = slots.OrderBy(s => s.Place).ToList();
                int at = own.FindIndex(s => s.Place == from), end = own.FindIndex(s => s.Place == to);
                if (at < 0 || at == end) return false;
                if (end < 0)
                {
                    if (to < 1 || to > Max || own[at].Connection == null) return false;
                    moving = own[at];
                    target = to;
                    return true;
                }
                for (int step = Math.Sign(end - at); at != end; at += step) Exchange(own[at], own[at + step]);
                KeepOrder();
                Publish();
            }
            onChange();
            if (Moved != null) Moved(from, to);
            return true;
        }

        /// <summary>
        /// Windows gives every new controller the lowest free place. So this adds some until one has the right place, and keeps
        /// only that one. The phone plays on where it is until then.
        /// </summary>
        void TakeFree()
        {
            Slot old;
            int to, from = 0;
            lock (gate)
            {
                old = moving;
                to = target;
            }
            if (old == null) return;
            var extra = new List<IPad>();
            try
            {
                while (extra.Count < Max && (extra.Count == 0 || extra.Last().Place > 0 && extra.Last().Place < to)) extra.Add(plugIn());
            }
            catch (Exception e)
            {
                Log.Write("Couldn't add a virtual controller: " + e.Message);
            }
            lock (gate)
            {
                IPad right = extra.FirstOrDefault(p => p.Place == to);
                if (right != null && moving == old && target == to && slots.Contains(old) && old.Connection != null)
                {
                    from = old.Place;
                    extra.Remove(right);
                    extra.Add(old.Pad);
                    var added = new Slot { Pad = right, EmptySince = clock() };
                    slots.Add(added);
                    Exchange(old, added);
                    slots.Remove(old);
                    KeepOrder();
                    Publish();
                }
                else if (right == null) Log.Write("Place " + to + " couldn't be taken.");
                if (moving == old && target == to)
                {
                    moving = null;
                    target = 0;
                }
            }
            foreach (IPad pad in extra) pad.Dispose();
            onChange();
            if (from != 0 && Moved != null) Moved(from, to);
        }

        /// <summary>What games see at this place, or null if it has none of Padoru's controllers.</summary>
        /// <param name="presses">How often each button was pressed since the last call, as a quick tap can be over by then. See <see cref="Presses"/>.</param>
        public byte[] Look(int place, out int[] presses)
        {
            presses = null;
            Seat seat = seats.FirstOrDefault(s => s.Place == place);
            if (seat == null) return null;
            lock (seat.Slot)
            {
                presses = seat.Slot.Presses;
                seat.Slot.Presses = new int[Presses.Count];
                return seat.Slot.State;
            }
        }

        /// <summary>Whether someone presses or moves something at this place, or did a moment ago.</summary>
        public bool IsUsed(int place)
        {
            Seat seat = seats.FirstOrDefault(s => s.Place == place);
            if (seat == null) return false;
            lock (seat.Slot) return XboxReport.IsUsed(seat.Slot.State) || clock() - seat.Slot.Used < UsedMs;
        }

        public void Dispose()
        {
            List<Slot> all;
            lock (gate)
            {
                all = slots.ToList();
                slots.Clear();
                Publish();
            }
            foreach (Slot slot in all) slot.Pad.Dispose();
        }

        /// <summary>
        /// Returns whether another controller is needed and fits. If it doesn't fit, the phone gets the place of one that
        /// left, or is refused.
        /// </summary>
        bool MakeRoom(int real, bool mayBeIdle)
        {
            if (slots.Count + real < Max) return slots.Count == 0 && mayBeIdle || Waiting().Any(IsSure);
            foreach (Link link in Waiting().Where(IsSure).ToList())
            {
                Slot free = slots.Where(s => s.Connection == null).OrderBy(s => s.EmptySince).FirstOrDefault();
                if (free == null) Refuse(link.Device, Refusal.Full);
                else
                {
                    Give(free, link.Device);
                    Settle(null);
                }
            }
            return false;
        }

        void Add()
        {
            IPad pad;
            try
            {
                pad = plugIn();
            }
            catch (Exception e)
            {
                lock (gate)
                {
                    nextTryMs = clock() + RetryMs;
                    if (slots.Count == 0) throw;
                }
                Log.Write("Couldn't add a virtual controller: " + e.Message);
                return;
            }
            if (pad.Place == 0)
            {
                pad.Dispose();
                lock (gate)
                {
                    nextTryMs = clock() + RetryMs;
                    foreach (Link link in Waiting().Where(IsSure).ToList()) Refuse(link.Device, Refusal.Full);
                }
                return;
            }
            lock (gate)
            {
                Link first = Waiting().FirstOrDefault(IsSure);
                var added = new Slot { Pad = pad, EmptySince = clock() };
                if (first != null) Give(added, first.Device);
                slots.Add(added);
                Settle(null);
            }
        }

        void Remove(Slot slot, List<Slot> gone)
        {
            slots.Remove(slot);
            gone.Add(slot);
        }

        void Refuse(string device, Refusal why)
        {
            if (refused.ContainsKey(device)) return;
            refused[device] = notice = why;
            Log.Write(why == Refusal.GaveUp ? "The last phone gave up its place, as another controller joined." : "A phone was refused, as all " + Max + " places are taken.", device);
            onChange();
        }

        /// <summary>A phone on the cable only says who it is after a moment. It keeps its place then.</summary>
        void Identify(Link link, string device)
        {
            string before = link.Device;
            link.Device = device;
            if (before == null || before == device || links.Values.Any(l => l.Device == before)) return;
            Slot slot = slots.FirstOrDefault(s => s.Device == before);
            if (slot != null) slot.Device = slots.Any(s => s.Device == device) ? null : device;
            refused.Remove(before);
        }

        /// <summary>The connection that counts: what the phone started last, as it knows best which one works.</summary>
        Link Best(string device)
        {
            return links.Values.Where(l => l.Device == device && l.IsAllowed).OrderBy(l => l.Order).LastOrDefault();
        }

        /// <summary>Phones without a place, the first one first.</summary>
        IEnumerable<Link> Waiting()
        {
            return links.Values.Where(l => l.IsAllowed && clock() - l.Heard < QuietMs && slots.All(s => s.Device != l.Device)).OrderBy(l => l.Order);
        }

        static bool IsKnown(string device) { return DeviceBook.IsId(device); }

        /// <summary>Whether this must be another phone than those that have a place.</summary>
        bool IsSure(Link link)
        {
            return slots.Count == 0 || clock() - link.Started >= DecideMs || IsKnown(link.Device) && slots.All(s => s.Connection == null || IsKnown(s.Device));
        }

        /// <summary>A place that this phone can have at once, or null.</summary>
        Slot FreeFor(Link link)
        {
            // It may well be the phone that just left, if one of them can't say who it is.
            return slots.Where(s => s.Device != null && clock() - s.Heard >= (s.Connection == null ? 0 : QuietMs) && !(IsKnown(s.Device) && IsKnown(link.Device)))
                    .OrderBy(s => s.Heard).LastOrDefault()
                ?? slots.Where(s => s.Device == null).OrderBy(s => s.Place).FirstOrDefault();
        }

        /// <summary>Gives out the places that are free, and lets each controller follow its phone.</summary>
        /// <param name="heard">Who just said something, if anyone.</param>
        void Settle(Link heard)
        {
            bool isChanged = false;
            foreach (Link link in Waiting().ToList())
            {
                Slot free = slots.Any(s => s.Device == link.Device) ? null : FreeFor(link);
                if (free != null) Give(free, link.Device);
            }
            foreach (Slot slot in slots)
            {
                Link best = slot.Device == null ? null : Best(slot.Device);
                string connection = best == null ? null : best.Connection;
                bool isMoved = slot.Connection != connection;
                if (best != null) slot.Heard = best.Heard;
                if (isMoved && best == null) slot.EmptySince = clock();
                slot.Connection = connection;
                isChanged |= isMoved;
                if (isMoved || best != null && best == heard) Deliver(slot, best == null ? XboxReport.Neutral : best.State);
                if (best != null && refused.Remove(slot.Device)) notice = Refusal.None;
            }
            foreach (string gone in refused.Keys.Where(d => links.Values.All(l => l.Device != d)).ToList())
            {
                refused.Remove(gone);
                noticeMs = clock();
                isChanged = true;
            }
            Publish();
            if (isChanged) onChange();
        }

        /// <summary>For the window, which looks without waiting.</summary>
        void Publish()
        {
            seats = slots.Select(s => new Seat { Slot = s, Place = s.Place, Connection = s.Connection }).OrderBy(s => s.Place).ToArray();
        }

        void Give(Slot slot, string device)
        {
            slot.Device = device;
            slot.Joined = clock();
        }

        /// <summary>The controllers stay, as games know them by their place. Only their phones change.</summary>
        void Exchange(Slot a, Slot b)
        {
            string device = a.Device, connection = a.Connection;
            long emptySince = a.EmptySince, heard = a.Heard;
            long? joined = a.Joined;
            a.Device = b.Device;
            a.Connection = b.Connection;
            a.EmptySince = b.EmptySince;
            a.Heard = b.Heard;
            a.Joined = b.Joined;
            b.Device = device;
            b.Connection = connection;
            b.EmptySince = emptySince;
            b.Heard = heard;
            b.Joined = joined;
            // Or what one held would stay pressed for the other. They go on with their next report.
            foreach (Slot slot in new[] { a, b })
            {
                Deliver(slot, XboxReport.Neutral);
                lock (slot)
                {
                    slot.Presses = new int[Presses.Count];
                    slot.Used = null;
                }
            }
        }

        /// <summary>The user just chose this order, so nothing may change it.</summary>
        void KeepOrder()
        {
            foreach (Slot slot in slots) slot.Joined = null;
        }

        /// <summary>
        /// Puts phones that joined together in the order that was chosen before. Someone who plays already is never moved.
        /// Returns whether anything changed.
        /// </summary>
        bool Sort()
        {
            List<Slot> together = slots.Where(s => s.Connection != null && s.Joined != null && clock() - s.Joined < TogetherMs).OrderBy(s => s.Place).ToList();
            bool isChanged = false;
            for (int i = 0; i < together.Count; i++)
            {
                Slot first = together.Skip(i).OrderBy(s => (uint)rankOf(s.Device)).First(); // Unknown ones are negative, so they come last.
                for (int at = together.IndexOf(first); at > i; at--)
                {
                    Exchange(together[at], together[at - 1]);
                    isChanged = true;
                }
            }
            return isChanged;
        }

        void Deliver(Slot slot, byte[] state)
        {
            lock (slot)
            {
                Presses.Add(slot.Presses, slot.State, state);
                slot.State = state;
                if (XboxReport.IsUsed(state)) slot.Used = clock();
            }
            try
            {
                if (slot.Pad.Send(state)) slot.Undelivered = null;
                else
                {
                    if (slot.Undelivered == null) slot.RefusedSince = clock();
                    slot.Undelivered = state;
                }
            }
            catch (Exception e) // Only this one is broken. Tend replaces it.
            {
                if (!slot.IsDead) Log.Write("Virtual controller " + slot.Place + ": " + e.Message);
                slot.IsDead = true;
            }
        }
    }
}
