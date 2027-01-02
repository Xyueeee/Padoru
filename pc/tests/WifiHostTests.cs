using System;
using System.Collections.Generic;
using System.Linq;
using System.Security.Cryptography;
using System.Text;

namespace Padoru
{
    /// <summary>The hex strings are also in the phone app's WifiProtocolTest.kt. If they change here, change them there.</summary>
    static class WifiHostTests
    {
        const string PhoneId = "0102030405060708", PcId = "1112131415161718";
        const string Join = "506164010201020304050607080161a4666d8b3c149cb5bdaf96ceb7e90b34d8a744f49982da4aee1e200428e4e358c3bf";
        const string Input = "50616401050102030405060708212223242526272802010000010008ff7f018000000000ff801dea44ed29f2fded";
        const string PhonePublic = "0217e617f0b6443928278f96999e69a23a4f2c152bdf6d6cdf66e5b80282d4ed194a7debcb97712d2dda3ca85aa8765a56f45fc758599652f2897c65306e5794";
        const string PcPublic = "d65a93977caa3d1b081852ff57a79e465f1660577304baead505dd3a48589cf350185e895372df6221ea3a137557e473fddb6755f05bd507c3c533fce9c91285";
        static readonly byte[] Key = Enumerable.Range(0, 32).Select(i => (byte)i).ToArray();
        static readonly byte[] Session = Hex.Parse("2122232425262728");

        public static void Run(Action<string, object, object> check)
        {
            check("wifi beacon", "5061640101111213141516171842c3bc726f", Hex.Text(WifiMessage.Beacon(PcId, "B\u00fcro")));
            check("wifi PC key", "50616401031112131415161718d65a93977caa3d1b081852ff57a79e465f1660577304baead505dd3a48589cf350185e895372df6221ea3a137557e473fddb6755f05bd507c3c533fce9c91285", Hex.Text(WifiMessage.PcKey(PcId, From('2', PcPublic).Public)));
            check("wifi welcome", "506164010411121314151617182122232425262728af31d05088ce68b5", Hex.Text(WifiMessage.Welcome(PcId, Session, PairingKey.Commitment(Hex.Parse(PhonePublic)), Key)));

            WifiMessage join = WifiMessage.Read(Hex.Parse(Join));
            check("wifi join id", PhoneId, join.PhoneId);
            check("wifi join has key", true, join.HasKey);
            check("wifi join commitment", Hex.Text(PairingKey.Commitment(Hex.Parse(PhonePublic))), Hex.Text(join.Commitment));
            check("wifi join name", "X\u00ff", join.Name);

            WifiMessage input = WifiMessage.Read(Hex.Parse(Input));
            check("wifi input id", PhoneId, input.PhoneId);
            check("wifi input session", Hex.Text(Session), Hex.Text(input.Session));
            check("wifi input counter", 258u, input.Counter);
            check("wifi input report", "01010008ff7f018000000000ff80", Hex.Text(input.Report));
            check("wifi input signature", true, input.IsSignedWith(Key));
            check("wifi input wrong key", false, input.IsSignedWith(new byte[32]));
            byte[] tampered = Hex.Parse(Input);
            tampered[25] ^= 1;
            check("wifi input tampered", false, WifiMessage.Read(tampered).IsSignedWith(Key));
            for (int length = 0; length < tampered.Length; length++)
                check("wifi input cut to " + length, true, WifiMessage.Read(tampered.Take(length).ToArray()) == null);

            byte[] unpair = Hex.Parse("50616401070102030405060708212223242526272802010000c82706e7f1f373ae");
            check("wifi unpair", Hex.Text(unpair), Hex.Text(WifiMessage.Unpair(PhoneId, Session, 258, Key)));
            check("wifi unpair is read", true, WifiMessage.Read(unpair).IsUnpair);
            check("wifi unpair cut", true, WifiMessage.Read(unpair.Take(unpair.Length - 1).ToArray()) == null);

            byte[] mode = Hex.Parse("506164010901020304050607082122232425262728020100000201008343f009331adeca");
            check("wifi mode is read", "020100", Hex.Text(WifiMessage.Read(mode).State));
            check("wifi mode signature", true, WifiMessage.Read(mode).IsSignedWith(Key));
            check("wifi mode cut", true, WifiMessage.Read(mode.Take(mode.Length - 1).ToArray()) == null);
            check("wifi mode to the phone", "506164010911121314151617182122232425262728020100000201026f1a1f29966a83c4",
                Hex.Text(WifiMessage.Mode(PcId, Session, 258, new byte[] { 2, 1, 2 }, Key)));

            check("wifi question of the latency test", "506164010d11121314151617182122232425262728020100002aaf4baf6282b94e59", Hex.Text(WifiMessage.Question(PcId, Session, 258, 42, Key)));
            byte[] answer = WifiMessage.AnswerTo(PhoneId, Session, 258, Hex.Parse("2a3412"), Key);
            check("wifi answer to it", "506164010e01020304050607082122232425262728020100002a3412e5c7d4768a4b292b", Hex.Text(answer));
            check("wifi reads the answer", "2a3412 True False", Hex.Text(WifiMessage.Read(answer).Answer) + " " + WifiMessage.Read(answer).IsSignedWith(Key) + " " + WifiMessage.Read(answer).IsInput);
            check("wifi player number to the phone", "506164010c11121314151617182122232425262728020100000280ffa1b8fa654416eaab",
                Hex.Text(WifiMessage.Feedback(PcId, Session, 258, new Feedback(2, 128, 255), Key)));

            byte[] shared;
            string code;
            using (PairingKey pc = From('2', PcPublic))
            {
                check("wifi agrees on a key", true, pc.Agree(Hex.Parse(PhonePublic), PcId, PhoneId, out shared, out code));
                check("wifi shared key", "710fff1d3dce33244ec0bec3ecc32d1bff3a2be9ad49eff1c7ac2d4f361350e1", Hex.Text(shared));
                check("wifi code", "836856", code);
                check("wifi invalid public key", false, pc.Agree(new byte[64], PcId, PhoneId, out shared, out code));
            }
            check("wifi reveal", PhonePublic, Hex.Text(WifiMessage.Read(Hex.Parse("506164010601020304050607080217e617f0b6443928278f96999e69a23a4f2c152bdf6d6cdf66e5b80282d4ed194a7debcb97712d2dda3ca85aa8765a56f45fc758599652f2897c65306e5794")).PublicKey));

            NewPhone(check);
            SeveralPhones(check);
            KnownPhone(check);
            Modes(check);
            Unpairing(check);
        }

        static void Modes(Action<string, object, object> check)
        {
            var keys = new Dictionary<string, byte[]> { { PhoneId, Key } };
            var heard = new List<string>();
            long now = 100000;
            var host = new WifiHost(PcId, keys, delegate { }, () => now) { OnMode = (id, state) => heard.Add(Hex.Text(state)) };
            byte[] session = SessionIn(Send(host, Hex.Parse(Join))[0]), state1 = { 4, 1, 0 };
            check("wifi no mode before it's connected", true, host.Mode(PhoneId, state1) == null);
            check("wifi nor a question", true, host.Question(PhoneId, 1) == null);
            check("wifi nor a player number", true, host.Feedback(PhoneId, new Feedback(1)) == null);
            check("wifi nobody is there yet", 0, host.Present().Count);
            Send(host, WifiMessage.Mode(PhoneId, session, 1, state1, new byte[32]));
            check("wifi mode needs the right key", 0, heard.Count);
            byte[] genuine = WifiMessage.Mode(PhoneId, session, 1, state1, Key);
            Send(host, genuine);
            Send(host, genuine);
            check("wifi mode can't be played back", "040100", string.Join(",", heard));
            check("wifi mode alone connects", true, host.Welcome(PhoneId) != null);
            check("wifi so it's there, without input", PhoneId, string.Join(",", host.Present()));
            now += WifiHost.HereMs;
            check("wifi until it goes quiet", 0, host.Present().Count);
            check("wifi mode to the phone is numbered", false, host.Mode(PhoneId, state1).SequenceEqual(host.Mode(PhoneId, state1)));
            // The phone ignores what isn't newer than the last one, whichever of the two that was.
            uint last = CounterIn(host.Mode(PhoneId, state1));
            check("wifi so is the player number, together with it", (last + 1) + " " + (last + 2), CounterIn(host.Feedback(PhoneId, new Feedback(1))) + " " + CounterIn(host.Mode(PhoneId, state1)));
        }

        static uint CounterIn(byte[] packet) { return packet == null || packet.Length < 25 ? 0 : BitConverter.ToUInt32(packet, 21); }

        static void NewPhone(Action<string, object, object> check)
        {
            long now = 0;
            var keys = new Dictionary<string, byte[]>();
            var asked = new List<string>();
            var codes = new List<string>();
            var startedOver = new List<string>();
            Func<WifiHost> start = () => new WifiHost(PcId, keys, (id, name, c) => { asked.Add(name); codes.Add(c); }, () => now) { OnStartedOver = startedOver.Add };
            WifiHost host = start();
            using (var phone = new PairingKey())
            using (var other = new PairingKey())
            {
                byte[] join = WifiMessage.Join(PhoneId, false, PairingKey.Commitment(phone.Public), "Phone");
                byte[] reveal = WifiMessage.Reveal(PhoneId, phone.Public);
                byte[] otherJoin = WifiMessage.Join(PhoneId, false, PairingKey.Commitment(other.Public), "Other");

                List<byte[]> replies = Send(host, join);
                check("wifi new phone gets the PC's key", 1, replies.Count);
                check("wifi repeated join gets the same one", Hex.Text(replies[0]), Hex.Text(Send(host, join)[0]));
                check("wifi doesn't ask before the reveal", 0, asked.Count);
                check("wifi another attempt has to wait", 0, Send(host, otherJoin).Count);
                Send(host, WifiMessage.Reveal(PhoneId, other.Public));
                check("wifi reveal must match the commitment", 0, asked.Count);

                Send(host, reveal);
                Send(host, reveal);
                check("wifi asks once", 1, asked.Count);
                now += 3000;
                byte[] stranger = WifiMessage.Join("0909090909090909", false, PairingKey.Commitment(other.Public), "Stranger");
                check("wifi another phone can ask meanwhile", 1, Send(host, stranger).Count);

                now += 3000;
                check("wifi phone can start over", 1, Send(host, otherJoin).Count);
                check("wifi drops the old question", PhoneId, string.Join(",", startedOver));
                host.Answer(PhoneId, codes[0], true);
                check("wifi answer to the old question is ignored", 0, keys.Count);
                Send(host, WifiMessage.Reveal(PhoneId, other.Public));
                check("wifi asks again", 2, asked.Count);
                host.Answer(PhoneId, codes[0], true);
                check("wifi old code doesn't allow the new attempt", 0, keys.Count);

                host.Answer(PhoneId, codes[1], false);
                now += 4000;
                byte[] newcomer = WifiMessage.Join("0808080808080808", false, PairingKey.Commitment(other.Public), "Newcomer");
                check("wifi waits after a no", 0, Send(host, newcomer).Count);
                now += 60000;
                check("wifi then lets others ask", 1, Send(host, newcomer).Count);
                check("wifi refused phone gets nothing", 0, Send(host, otherJoin).Count);
                check("wifi refused phone isn't saved", 0, keys.Count);
                host.Answer(PhoneId, codes[1], true);
                check("wifi late answer is ignored", 0, keys.Count);
                now += 60000;
                check("wifi refused phone can try again", 1, Send(host, join).Count);

                host = start();
                byte[] fresh = Send(host, join)[0];
                check("wifi every pairing uses a new key", false, fresh.SequenceEqual(replies[0]));
                Send(host, reveal);
                host.Answer(PhoneId, codes.Last(), true);
                now += 60000;
                List<byte[]> welcome = Send(host, join);
                check("wifi allowed phone gets a welcome", Hex.Text(WifiMessage.Welcome(PcId, SessionIn(welcome[0]), PairingKey.Commitment(phone.Public), keys[PhoneId])), Hex.Text(welcome[0]));
                check("wifi its input is accepted", true, Report(host, SessionIn(welcome[0]), 1, keys[PhoneId]) != null);
                check("wifi its id alone isn't enough", false, IsWelcome(Send(host, join)[0]));
            }
        }

        static void SeveralPhones(Action<string, object, object> check)
        {
            long now = 0;
            var keys = new Dictionary<string, byte[]>();
            var codes = new Dictionary<string, string>();
            var gone = new List<string>();
            var host = new WifiHost(PcId, keys, (id, name, c) => codes[id] = c, () => now) { OnStartedOver = gone.Add };
            Func<int, string> phoneId = i => new string((char)('1' + i), 16);
            var phones = Enumerable.Range(0, 6).Select(i => new PairingKey()).ToList();
            Func<int, byte[]> join = i => WifiMessage.Join(phoneId(i), false, PairingKey.Commitment(phones[i].Public), "Phone " + i);
            Func<int, int> tryPairing = i =>
            {
                now += 3000;
                for (int j = 0; j < i; j++) Send(host, join(j)); // The others are still there.
                int answers = Send(host, join(i)).Count;
                Send(host, WifiMessage.Reveal(phoneId(i), phones[i].Public));
                return answers;
            };
            check("wifi as many phones can ask as can play", "1 1 1 1 0", string.Join(" ", Enumerable.Range(0, 5).Select(tryPairing)));
            check("wifi each has its own code", 4, codes.Values.Distinct().Count());
            host.Answer(phoneId(2), codes[phoneId(2)], true);
            check("wifi they can be answered in any order", phoneId(2), string.Join(",", keys.Keys));
            host.Answer(phoneId(0), codes[phoneId(1)], true);
            check("wifi one phone's code doesn't allow another", 1, keys.Count);

            for (int i = 0; i < 10; i++)
            {
                now += 3000;
                Send(host, join(1));
                host.Expire();
            }
            check("wifi a question goes once its phone does", phoneId(0) + "," + phoneId(3), string.Join(",", gone.OrderBy(g => g)));
            host.Answer(phoneId(0), codes[phoneId(0)], true);
            check("wifi and can't be answered any more", 1, keys.Count);
            host.Answer(phoneId(1), codes[phoneId(1)], true);
            check("wifi the one that waited still can", 2, keys.Count);
            now += 3000;
            check("wifi which makes place for the next", 1, Send(host, join(4)).Count);
            string before = codes[phoneId(3)];
            codes.Remove(phoneId(3));
            now += 3000;
            Send(host, join(3));
            Send(host, WifiMessage.Reveal(phoneId(3), phones[3].Public));
            check("wifi one that comes back is asked about again, with the code it still shows", before, codes.ContainsKey(phoneId(3)) ? codes[phoneId(3)] : "not asked");

            keys.Clear();
            host = new WifiHost(PcId, keys, (id, name, c) => codes[id] = c, () => now);
            tryPairing(0);
            for (int i = 0; i < 30; i++)
            {
                now += 3000;
                Send(host, WifiMessage.Join("00000000000000" + i.ToString("x2"), false, new byte[32], "Made up"));
            }
            host.Answer(phoneId(0), codes[phoneId(0)], true);
            check("wifi made-up phones can't take away a real one's question", phoneId(0), string.Join(",", keys.Keys));
            foreach (PairingKey phone in phones) phone.Dispose();

            // What the window shows, one at a time.
            var questions = new Questions();
            check("nothing to ask", true, questions.Next() == null);
            questions.Add("a", "Phone A", "1");
            questions.Add("b", "Phone B", "2");
            questions.Add("c", "Phone C", "3");
            check("the first to ask goes first", "Phone A 1", questions.Next().Name + " " + questions.Open.Code);
            check("the others wait", true, questions.Next() == null);
            check("one that waits can go quietly", false, questions.Remove("b"));
            check("the open one has to be closed", true, questions.Remove("a"));
            questions.Done();
            check("then it's the next one's turn", "Phone C", questions.Next().Name);
            questions.Add("c", "Phone C", "4");
            check("a phone that starts over has a new code", "3", questions.Open.Code);
            questions.Done();
            check("which is asked about after that", "4", questions.Next().Code);
        }

        static void KnownPhone(Action<string, object, object> check)
        {
            var keys = new Dictionary<string, byte[]> { { PhoneId, Key } };
            var host = new WifiHost(PcId, keys, (id, name, code) => { throw new Exception("asked"); }, () => 0);
            byte[] join = Hex.Parse(Join);

            List<byte[]> replies = Send(host, join);
            check("wifi known phone gets a welcome", 1, replies.Count);
            byte[] session = SessionIn(replies[0]);
            check("wifi repeated join keeps the session", Hex.Text(session), Hex.Text(SessionIn(Send(host, join)[0])));

            check("wifi input accepted", 14, Report(host, session, 5, Key).Length);
            check("wifi replay ignored", true, Report(host, session, 5, Key) == null);
            check("wifi late input ignored", true, Report(host, session, 4, Key) == null);
            check("wifi forged input ignored", true, Report(host, session, 6, new byte[32]) == null);
            check("wifi next input accepted", true, Report(host, session, 6, Key) != null);

            byte[] next = SessionIn(Send(host, join)[0]);
            check("wifi rejoining starts a new session", false, next.SequenceEqual(session));
            check("wifi a join alone doesn't disturb the old one", true, Report(host, session, 7, Key) != null);
            check("wifi new session works", true, Report(host, next, 1, Key) != null);
            check("wifi old session then ends", true, Report(host, session, 8, Key) == null);
            check("wifi welcome is for the new one", Hex.Text(next), Hex.Text(SessionIn(host.Welcome(PhoneId))));
            check("wifi no welcome for strangers", true, host.Welcome("0909090909090909") == null);

            string trick = WifiMessage.Read(WifiMessage.Join(PhoneId, false, new byte[32], "a\"b\u202ec\nd")).Name;
            check("wifi names can't rearrange the question", "a b c d", trick);
            var random = new Random(1);
            for (int i = 0; i < 20000; i++)
            {
                var junk = new byte[random.Next(257)];
                random.NextBytes(junk);
                if (junk.Length > 5) new[] { (byte)'P', (byte)'a', (byte)'d', (byte)1, (byte)random.Next(8) }.CopyTo(junk, 0);
                WifiMessage message = WifiMessage.Read(junk);
                if (message != null) check("wifi junk accepted", true, host.Handle(message, new List<byte[]>()) == null);
            }
        }

        static void Unpairing(Action<string, object, object> check)
        {
            var keys = new Dictionary<string, byte[]> { { PhoneId, Key } };
            var unpaired = new List<string>();
            var host = new WifiHost(PcId, keys, (id, name, code) => { }, () => 0) { OnUnpaired = unpaired.Add };
            byte[] join = Hex.Parse(Join);
            byte[] session = SessionIn(Send(host, join)[0]);
            Report(host, session, 1, Key);

            Send(host, WifiMessage.Unpair(PhoneId, session, 2, new byte[32]));
            Send(host, WifiMessage.Unpair(PhoneId, session, 1, Key));
            Send(host, WifiMessage.Unpair(PhoneId, new byte[8], 2, Key));
            check("wifi forged or old unpair ignored", 1, keys.Count);
            Send(host, WifiMessage.Unpair(PhoneId, session, 2, Key));
            Send(host, WifiMessage.Unpair(PhoneId, session, 3, Key));
            check("wifi phone can unpair itself", 0, keys.Count);
            check("wifi reports it once", PhoneId, string.Join(",", unpaired));

            keys[PhoneId] = Key;
            session = SessionIn(Send(host, join)[0]);
            Report(host, session, 1, Key);
            host.Unpair(PhoneId);
            check("wifi unpaired phone's input ignored", true, Report(host, session, 2, Key) == null);
            check("wifi unpaired phone gets no welcome", true, host.Welcome(PhoneId) == null);
            check("wifi unpaired phone has to pair", false, IsWelcome(Send(host, join)[0]));
            check("wifi unpaired without a last word", 0, host.LastWords().Count);

            // A removed phone has to know why it's gone, or its user couldn't ask to be back on another connection.
            keys[PhoneId] = Key;
            session = SessionIn(Send(host, join)[0]);
            Report(host, session, 1, Key);
            uint before = CounterIn(host.Mode(PhoneId, ModeSync.RemovedState));
            host.Unpair(PhoneId, ModeSync.RemovedState);
            check("wifi removed phone's input ignored at once", true, Report(host, session, 2, Key) == null);
            var words = new List<string>();
            for (int i = 0; i < 5; i++)
                foreach (KeyValuePair<string, byte[]> word in host.LastWords())
                    words.Add(word.Key + " " + (CounterIn(word.Value) - before) + " " + word.Value.SequenceEqual(WifiMessage.Mode(PcId, session, CounterIn(word.Value), ModeSync.RemovedState, Key)));
            check("wifi removed phone is told so, more than once, as each can get lost", string.Join(",", Enumerable.Range(1, 3).Select(i => PhoneId + " " + i + " True")), string.Join(",", words));
            host.Unpair("0000000000000000", ModeSync.RemovedState);
            check("wifi nobody to tell", 0, host.LastWords().Count);
        }

        /// <summary>A key with a known private part, made of one repeated digit.</summary>
        static PairingKey From(char digit, string publicKey)
        {
            byte[] blob = Encoding.ASCII.GetBytes("ECK2").Concat(BitConverter.GetBytes(32)).Concat(Hex.Parse(publicKey))
                .Concat(Hex.Parse(new string(digit, 64))).ToArray();
            return new PairingKey(CngKey.Import(blob, CngKeyBlobFormat.EccPrivateBlob));
        }

        static List<byte[]> Send(WifiHost host, byte[] packet)
        {
            var replies = new List<byte[]>();
            host.Handle(WifiMessage.Read(packet), replies);
            return replies;
        }

        static byte[] Report(WifiHost host, byte[] session, uint counter, byte[] key)
        {
            byte[] packet = WifiMessage.Input(PhoneId, session, counter, new byte[13], key);
            return host.Handle(WifiMessage.Read(packet), new List<byte[]>());
        }

        static bool IsWelcome(byte[] packet) { return packet[4] == 4; }
        static byte[] SessionIn(byte[] welcome) { return welcome.Skip(13).Take(8).ToArray(); }
    }
}
