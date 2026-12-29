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
            string file = System.IO.Path.GetTempFileName();
            var saved = new Pairings(file);
            foreach (string phone in new[] { "0000000000000001 Galaxy", "0000000000000002 OPPO", "0000000000000003 Galaxy" })
                saved.Names[phone.Substring(0, 16)] = phone.Substring(17);
            check("a phone that may be paired twice", "0000000000000001", string.Join(",", saved.SameName("0000000000000003")));
            check("a phone that isn't", "", string.Join(",", saved.SameName("0000000000000002")));
            System.IO.File.Delete(file);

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
            KnownPhone(check);
            Modes(check);
            Unpairing(check);
        }

        static void Modes(Action<string, object, object> check)
        {
            var keys = new Dictionary<string, byte[]> { { PhoneId, Key } };
            var heard = new List<string>();
            var host = new WifiHost(PcId, keys, delegate { }, () => 0) { OnMode = (id, state) => heard.Add(Hex.Text(state)) };
            byte[] session = SessionIn(Send(host, Hex.Parse(Join))[0]), state1 = { 4, 1, 0 };
            check("wifi no mode before it's connected", true, host.Mode(PhoneId, state1) == null);
            Send(host, WifiMessage.Mode(PhoneId, session, 1, state1, new byte[32]));
            check("wifi mode needs the right key", 0, heard.Count);
            byte[] genuine = WifiMessage.Mode(PhoneId, session, 1, state1, Key);
            Send(host, genuine);
            Send(host, genuine);
            check("wifi mode can't be played back", "040100", string.Join(",", heard));
            check("wifi mode alone connects", true, host.Welcome(PhoneId) != null);
            check("wifi mode to the phone is numbered", false, host.Mode(PhoneId, state1).SequenceEqual(host.Mode(PhoneId, state1)));
        }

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
                now += 60000;
                byte[] stranger = WifiMessage.Join("0909090909090909", false, PairingKey.Commitment(other.Public), "Stranger");
                check("wifi asks about one phone at a time", 0, Send(host, stranger).Count);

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
                check("wifi waits after a no", 0, Send(host, stranger).Count);
                now += 60000;
                check("wifi then lets others ask", 1, Send(host, stranger).Count);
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
