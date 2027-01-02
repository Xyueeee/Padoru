using System;
using System.Collections.Generic;
using System.Linq;
using System.Security.Cryptography;

namespace Padoru
{
    /// <summary>
    /// Decides which phones on the network may connect, and checks that input really comes from them. Does no networking
    /// itself. Safe to call from any thread.
    /// </summary>
    sealed class WifiHost
    {
        /// <summary>How often a phone that was just unpaired is told, as one can get lost.</summary>
        const int LastWordTimes = 3;

        /// <summary>
        /// Between attempts, no matter which phone. Someone in the middle has a one in a million chance per attempt of both
        /// codes matching, so don't let them make many.
        /// </summary>
        const int PairingIntervalMs = 2000;

        /// <summary>After the user says no. Doubles each time in a row, so nobody can bury them in questions.</summary>
        const int RefusedIntervalMs = 5000, MaxRefusals = 7;

        const int MaxPairings = 20;

        /// <summary>Connected phones repeat themselves much more often.</summary>
        public const int HereMs = 3000;

        /// <summary>Open questions at once. More phones than this can't play anyway.</summary>
        const int MaxQuestions = 4;

        /// <summary>Phones that want to pair repeat themselves much more often. One that doesn't is gone, and so is its question.</summary>
        const int GoneMs = 15000;

        sealed class Session
        {
            public readonly byte[] Id = Random(8);
            public byte[] Commitment;
            public uint LastCounter, SentCounter;
            public long Heard;
        }

        sealed class Pairing
        {
            public PairingKey Mine;
            public byte[] Commitment, Shared;
            public string Name, Code;
            public bool Allowed;
            public long LastSeen;
            public bool IsAsking { get { return Shared != null && !Allowed; } }
        }

        readonly string pcId;
        readonly IDictionary<string, byte[]> keys;
        readonly Action<string, string, string> ask;
        readonly Func<long> clock;
        readonly Dictionary<string, Session> sessions = new Dictionary<string, Session>();

        /// <summary>
        /// Welcomed, but no input yet. Separate, because anyone can send a join, and that mustn't disturb a connected phone.
        /// </summary>
        readonly Dictionary<string, Session> joining = new Dictionary<string, Session>();
        readonly Dictionary<string, Pairing> pairings = new Dictionary<string, Pairing>();
        readonly Dictionary<string, byte[]> refused = new Dictionary<string, byte[]>(); // Commitments, by phone id.
        readonly Queue<KeyValuePair<string, byte[]>> lastWords = new Queue<KeyValuePair<string, byte[]>>();
        int refusals;
        long nextPairing;

        /// <summary>Called with the id of a phone that unpaired itself.</summary>
        public Action<string> OnUnpaired = delegate { };

        /// <summary>Called with what a connected phone says about its mode.</summary>
        public Action<string, byte[]> OnMode = delegate { };

        /// <summary>Called with a phone's id if it starts over or goes away while its user is being asked, which makes the question moot.</summary>
        public Action<string> OnStartedOver = delegate { };

        /// <param name="keys">Phones already allowed, by id. New ones are added to it.</param>
        /// <param name="ask">Called with a new phone's id, name and code. Reply with <see cref="Answer"/>.</param>
        /// <param name="clock">Milliseconds since any fixed point.</param>
        public WifiHost(string pcId, IDictionary<string, byte[]> keys, Action<string, string, string> ask, Func<long> clock)
        {
            this.pcId = pcId;
            this.keys = keys;
            this.ask = ask;
            this.clock = clock;
        }

        /// <param name="code">The one that was asked about. The phone may have started over since, with another.</param>
        public void Answer(string phoneId, string code, bool allowed)
        {
            lock (keys)
            {
                Pairing pairing;
                if (!pairings.TryGetValue(phoneId, out pairing) || !pairing.IsAsking || pairing.Code != code) return;
                if (allowed)
                {
                    keys[phoneId] = pairing.Shared;
                    pairing.Allowed = true;
                    refusals = 0;
                    sessions.Remove(phoneId); // It used the old key.
                    joining.Remove(phoneId);
                }
                else
                {
                    Drop(phoneId);
                    nextPairing = clock() + (RefusedIntervalMs << refusals);
                    refusals = Math.Min(refusals + 1, MaxRefusals);
                    refused[phoneId] = pairing.Commitment; // The phone only gets another chance if its user tries again.
                }
            }
        }

        /// <summary>Forgets the questions of phones that went away. Call this now and then.</summary>
        public void Expire()
        {
            lock (keys)
                foreach (string id in pairings.Where(p => p.Value.IsAsking && clock() - p.Value.LastSeen >= GoneMs).Select(p => p.Key).ToList())
                {
                    pairings[id].Shared = null; // The key stays, as the phone keeps to it if it comes back.
                    OnStartedOver(id);
                }
        }

        /// <summary>The phone has to pair again before it can connect.</summary>
        /// <param name="lastState">What to tell it about that, see <see cref="LastWords"/>. Null for nothing.</param>
        public void Unpair(string phoneId, byte[] lastState = null)
        {
            lock (keys)
            {
                if (lastState != null)
                    for (int i = 0; i < LastWordTimes; i++)
                    {
                        byte[] word = Mode(phoneId, lastState);
                        if (word != null) lastWords.Enqueue(new KeyValuePair<string, byte[]>(phoneId, word));
                    }
                keys.Remove(phoneId);
                sessions.Remove(phoneId);
                joining.Remove(phoneId);
                Drop(phoneId);
            }
        }

        /// <summary>What to send now to phones that were just unpaired, by phone id. Signed with the key that's gone here. Call this now and then.</summary>
        public List<KeyValuePair<string, byte[]>> LastWords()
        {
            lock (keys)
            {
                // One of each phone at a time, as what makes one get lost can last a moment.
                List<KeyValuePair<string, byte[]>> now = lastWords.GroupBy(w => w.Key).Select(g => g.First()).ToList(), later = lastWords.Except(now).ToList();
                lastWords.Clear();
                foreach (KeyValuePair<string, byte[]> word in later) lastWords.Enqueue(word);
                return now;
            }
        }

        /// <summary>Returns the phone's report if this is valid input, or null. Adds any answers to send back.</summary>
        public byte[] Handle(WifiMessage message, List<byte[]> replies)
        {
            lock (keys)
            {
                if (message.IsInput) return Accept(message) ? message.Report : null;
                if (message.State != null)
                {
                    if (Accept(message)) OnMode(message.PhoneId, message.State);
                }
                else if (message.Answer != null || message.Nonce != null) Accept(message);
                else if (message.IsUnpair)
                {
                    if (!Accept(message)) return null;
                    Unpair(message.PhoneId);
                    OnUnpaired(message.PhoneId);
                }
                else if (message.IsReveal) Reveal(message);
                else Admit(message, replies);
                return null;
            }
        }

        /// <summary>What was agreed on when it was paired, or null.</summary>
        public byte[] KeyOf(string phoneId)
        {
            lock (keys)
            {
                byte[] key;
                return keys.TryGetValue(phoneId, out key) ? key : null;
            }
        }

        /// <summary>Repeated to a connected phone, so it knows this PC is still there. Null if it isn't connected.</summary>
        public byte[] Welcome(string phoneId)
        {
            lock (keys)
            {
                Session session;
                return sessions.TryGetValue(phoneId, out session) ? Welcome(phoneId, session) : null;
            }
        }

        /// <summary>Tells a connected phone this PC's mode. Null if it isn't connected.</summary>
        public byte[] Mode(string phoneId, byte[] state)
        {
            lock (keys)
            {
                Session session;
                return sessions.TryGetValue(phoneId, out session) ? WifiMessage.Mode(pcId, session.Id, ++session.SentCounter, state, keys[phoneId]) : null;
            }
        }

        /// <summary>Tells a connected phone about its virtual controller. Null if it isn't connected.</summary>
        public byte[] Feedback(string phoneId, Feedback feedback)
        {
            lock (keys)
            {
                Session session;
                return sessions.TryGetValue(phoneId, out session) ? WifiMessage.Feedback(pcId, session.Id, ++session.SentCounter, feedback, keys[phoneId]) : null;
            }
        }

        /// <summary>Asks a connected phone to answer. Null if it isn't connected.</summary>
        public byte[] Question(string phoneId, byte number)
        {
            lock (keys)
            {
                Session session;
                return sessions.TryGetValue(phoneId, out session) ? WifiMessage.Question(pcId, session.Id, ++session.SentCounter, number, keys[phoneId]) : null;
            }
        }

        byte[] Welcome(string phoneId, Session session)
        {
            return WifiMessage.Welcome(pcId, session.Id, session.Commitment, keys[phoneId]);
        }

        void Admit(WifiMessage join, List<byte[]> replies)
        {
            string id = join.PhoneId;
            Pairing pairing;
            pairings.TryGetValue(id, out pairing);
            // Until it hears back, a phone that was just allowed doesn't know that its new key counts.
            bool justAllowed = pairing != null && pairing.Allowed && pairing.Commitment.SequenceEqual(join.Commitment);
            if (keys.ContainsKey(id) && (join.HasKey || justAllowed))
            {
                Session session;
                if (!joining.TryGetValue(id, out session) || !session.Commitment.SequenceEqual(join.Commitment))
                    joining[id] = session = new Session { Commitment = join.Commitment };
                replies.Add(Welcome(id, session));
                return;
            }
            // Either side may have forgotten the other, for example after reinstalling.
            pairing = Pair(id, join, pairing);
            if (pairing != null) replies.Add(WifiMessage.PcKey(pcId, pairing.Mine.Public));
        }

        /// <summary>Returns the pairing this join belongs to, starting one if possible, or null.</summary>
        Pairing Pair(string id, WifiMessage join, Pairing current)
        {
            if (current != null && current.Commitment.SequenceEqual(join.Commitment))
            {
                current.LastSeen = clock();
                return current;
            }
            byte[] no;
            if (refused.TryGetValue(id, out no) && no.SequenceEqual(join.Commitment)) return null;
            if (clock() < nextPairing || pairings.Count(p => p.Value.IsAsking && p.Key != id) >= MaxQuestions) return null;
            if (current != null && current.IsAsking) OnStartedOver(id);
            if (pairings.Count >= MaxPairings) // Someone is making up phones.
                foreach (string other in pairings.Where(p => !p.Value.Allowed && !p.Value.IsAsking && p.Key != id).Select(p => p.Key).ToList())
                    Drop(other);
            nextPairing = clock() + PairingIntervalMs;
            Drop(id);
            return pairings[id] = new Pairing { Mine = new PairingKey(), Commitment = join.Commitment, Name = join.Name, LastSeen = clock() };
        }

        void Drop(string id)
        {
            Pairing pairing;
            if (!pairings.TryGetValue(id, out pairing)) return;
            pairing.Mine.Dispose();
            pairings.Remove(id);
        }

        void Reveal(WifiMessage reveal)
        {
            Pairing pairing;
            if (!pairings.TryGetValue(reveal.PhoneId, out pairing) || pairing.Shared != null) return;
            if (!PairingKey.Commitment(reveal.PublicKey).SequenceEqual(pairing.Commitment)) return;
            if (pairing.Mine.Agree(reveal.PublicKey, pcId, reveal.PhoneId, out pairing.Shared, out pairing.Code))
                ask(reveal.PhoneId, pairing.Name, pairing.Code);
        }

        /// <summary>Whether a signed message is genuine, new and from a connected phone.</summary>
        bool Accept(WifiMessage input)
        {
            string id = input.PhoneId;
            byte[] key;
            Session session;
            if (!keys.TryGetValue(id, out key)) return false;
            bool isNew = joining.TryGetValue(id, out session) && input.Session.SequenceEqual(session.Id);
            if (!isNew && (!sessions.TryGetValue(id, out session) || !input.Session.SequenceEqual(session.Id))) return false;
            if (input.Counter <= session.LastCounter || !input.IsSignedWith(key)) return false;
            session.LastCounter = input.Counter;
            session.Heard = clock();
            if (isNew)
            {
                sessions[id] = session;
                joining.Remove(id);
                Drop(id);
            }
            return input.IsAccepted = true;
        }

        /// <summary>Phones that said something a moment ago, also if that's only which mode they're in.</summary>
        public List<string> Present()
        {
            lock (keys) return sessions.Where(s => clock() - s.Value.Heard < HereMs).Select(s => s.Key).ToList();
        }

        public static byte[] Random(int size)
        {
            var bytes = new byte[size];
            using (var random = RandomNumberGenerator.Create()) random.GetBytes(bytes);
            return bytes;
        }
    }
}
