using System;
using System.Globalization;
using System.Linq;
using System.Security.Cryptography;
using System.Text;

namespace Padoru
{
    /// <summary>
    /// What the phone and this app say to each other over the local network. The phone app's WifiProtocol.kt explains the
    /// order, and must match.
    /// </summary>
    sealed class WifiMessage
    {
        const byte BeaconType = 1, JoinType = 2, PcKeyType = 3, WelcomeType = 4, InputType = 5, RevealType = 6;
        const byte UnpairType = 7, ModeType = 9, FeedbackType = 12, QuestionType = 13, AnswerType = 14, MeetType = 15; // 8, 10 and 11 are only for the cable.
        const int HeaderSize = 5, IdSize = 8, CounterSize = 4, ReportSize = 13, SignatureSize = 8, StateSize = 3, MaxName = 40, CommitmentSize = 32, PublicKeySize = 64;
        const int BodyStart = HeaderSize + IdSize;
        const int NameStart = BodyStart + 1 + CommitmentSize;
        const int InputSize = BodyStart + IdSize + CounterSize + ReportSize + SignatureSize;
        const int UnpairSize = BodyStart + IdSize + CounterSize + SignatureSize;
        const int ModeSize = UnpairSize + StateSize;
        const int AnswerSize = UnpairSize + 3;
        const int MeetSize = UnpairSize + 2 + Transfer.NonceSize;
        const byte PhoneReportId = 1;

        byte[] packet;

        public string PhoneId { get; private set; }
        public bool IsInput { get { return Report != null; } }
        public bool IsUnpair { get; private set; }
        public bool IsReveal { get { return PublicKey != null; } }

        // Join only.
        public bool HasKey { get; private set; }
        public byte[] Commitment { get; private set; }
        public string Name { get; private set; }

        // Reveal only.
        public byte[] PublicKey { get; private set; }

        /// <summary>From mode messages only. See <see cref="ModeSync"/>.</summary>
        public byte[] State { get; private set; }

        /// <summary>From answers only, the question's number, and the 2 bytes for <see cref="Latency.Answered"/>.</summary>
        public byte[] Answer { get; private set; }

        /// <summary>From a phone that wants to be connected to, see <see cref="Transfer"/>. Null in all others.</summary>
        public byte[] Nonce { get; private set; }
        public int Port { get; private set; }

        /// <summary>Set once it turned out to be genuine, new and from a connected phone.</summary>
        public bool IsAccepted;

        // Input, mode, unpair and answers only.
        public byte[] Session { get; private set; }
        public uint Counter { get; private set; }

        // Input only.
        /// <summary>In the same form as the phone's Bluetooth reports.</summary>
        public byte[] Report { get; private set; }

        /// <summary>Returns null for anything that isn't a message from the phone app.</summary>
        public static WifiMessage Read(byte[] packet)
        {
            if (packet.Length <= BodyStart || !packet.Take(HeaderSize - 1).SequenceEqual(Header(0).Take(HeaderSize - 1))) return null;
            var message = new WifiMessage { packet = packet, PhoneId = Hex.Text(Part(packet, HeaderSize, IdSize)) };
            switch (packet[HeaderSize - 1])
            {
                case JoinType:
                    if (packet.Length < NameStart) return null;
                    message.HasKey = packet[BodyStart] == 1;
                    message.Commitment = Part(packet, BodyStart + 1, CommitmentSize);
                    string name = Encoding.UTF8.GetString(packet, NameStart, packet.Length - NameStart);
                    message.Name = new string(name.Select(c => IsMisleading(c) ? ' ' : c).Take(MaxName).ToArray());
                    return message;
                case InputType:
                    if (packet.Length != InputSize) return null;
                    message.Session = Part(packet, BodyStart, IdSize);
                    message.Counter = BitConverter.ToUInt32(packet, BodyStart + IdSize);
                    message.Report = Join(new[] { PhoneReportId }, Part(packet, BodyStart + IdSize + CounterSize, ReportSize));
                    return message;
                case UnpairType:
                    if (packet.Length != UnpairSize) return null;
                    message.IsUnpair = true;
                    message.Session = Part(packet, BodyStart, IdSize);
                    message.Counter = BitConverter.ToUInt32(packet, BodyStart + IdSize);
                    return message;
                case ModeType:
                    if (packet.Length != ModeSize) return null;
                    message.Session = Part(packet, BodyStart, IdSize);
                    message.Counter = BitConverter.ToUInt32(packet, BodyStart + IdSize);
                    message.State = Part(packet, BodyStart + IdSize + CounterSize, StateSize);
                    return message;
                case AnswerType:
                    if (packet.Length != AnswerSize) return null;
                    message.Session = Part(packet, BodyStart, IdSize);
                    message.Counter = BitConverter.ToUInt32(packet, BodyStart + IdSize);
                    message.Answer = Part(packet, BodyStart + IdSize + CounterSize, 3);
                    return message;
                case MeetType:
                    if (packet.Length != MeetSize) return null;
                    message.Session = Part(packet, BodyStart, IdSize);
                    message.Counter = BitConverter.ToUInt32(packet, BodyStart + IdSize);
                    message.Port = BitConverter.ToUInt16(packet, BodyStart + IdSize + CounterSize);
                    message.Nonce = Part(packet, BodyStart + IdSize + CounterSize + 2, Transfer.NonceSize);
                    return message;
                case RevealType:
                    if (packet.Length != BodyStart + PublicKeySize) return null;
                    message.PublicKey = Part(packet, BodyStart, PublicKeySize);
                    return message;
                default:
                    return null;
            }
        }

        public bool IsSignedWith(byte[] key)
        {
            int end = packet.Length - SignatureSize;
            byte[] expected = Signature(Part(packet, 0, end), key);
            int wrong = 0; // Always looks at all of it, so the time it takes doesn't tell how much was right.
            for (int i = 0; i < SignatureSize; i++) wrong |= expected[i] ^ packet[end + i];
            return wrong == 0;
        }

        public static byte[] Beacon(string pcId, string name)
        {
            return Join(Header(BeaconType), Hex.Parse(pcId), Encoding.UTF8.GetBytes(name));
        }

        public static byte[] PcKey(string pcId, byte[] publicKey)
        {
            return Join(Header(PcKeyType), Hex.Parse(pcId), publicKey);
        }

        /// <param name="commitment">From the join this answers. Signed but not sent, as the phone knows it.</param>
        public static byte[] Welcome(string pcId, byte[] session, byte[] commitment, byte[] key)
        {
            byte[] packet = Join(Header(WelcomeType), Hex.Parse(pcId), session);
            return Join(packet, Signature(Join(packet, commitment), key));
        }

        /// <summary>Both sides send this. The counter only has to go up, so that old ones can't be played back.</summary>
        public static byte[] Mode(string senderId, byte[] session, uint counter, byte[] state, byte[] key)
        {
            return Signed(Join(Header(ModeType), Hex.Parse(senderId), session, BitConverter.GetBytes(counter), state), key);
        }

        /// <summary>Only for phones. Counts together with <see cref="Mode"/>.</summary>
        public static byte[] Feedback(string pcId, byte[] session, uint counter, Feedback feedback, byte[] key)
        {
            return Signed(Join(Header(FeedbackType), Hex.Parse(pcId), session, BitConverter.GetBytes(counter), feedback.Bytes), key);
        }

        /// <summary>The same. The phone answers at once, with the same number.</summary>
        public static byte[] Question(string pcId, byte[] session, uint counter, byte number, byte[] key)
        {
            return Signed(Join(Header(QuestionType), Hex.Parse(pcId), session, BitConverter.GetBytes(counter), new[] { number }), key);
        }

        // What the phone sends, for the tests.

        public static byte[] AnswerTo(string phoneId, byte[] session, uint counter, byte[] answer, byte[] key)
        {
            return Signed(Join(Header(AnswerType), Hex.Parse(phoneId), session, BitConverter.GetBytes(counter), answer), key);
        }

        public static byte[] Join(string phoneId, bool hasKey, byte[] commitment, string name)
        {
            return Join(Header(JoinType), Hex.Parse(phoneId), new[] { (byte)(hasKey ? 1 : 0) }, commitment, Encoding.UTF8.GetBytes(name));
        }

        public static byte[] Reveal(string phoneId, byte[] publicKey)
        {
            return Join(Header(RevealType), Hex.Parse(phoneId), publicKey);
        }

        public static byte[] Input(string phoneId, byte[] session, uint counter, byte[] report, byte[] key)
        {
            return Signed(Join(Header(InputType), Hex.Parse(phoneId), session, BitConverter.GetBytes(counter), report), key);
        }

        public static byte[] Unpair(string phoneId, byte[] session, uint counter, byte[] key)
        {
            return Signed(Join(Header(UnpairType), Hex.Parse(phoneId), session, BitConverter.GetBytes(counter)), key);
        }

        /// <summary>The name ends up in a question to the user, so it mustn't be able to rearrange the text around it.</summary>
        static bool IsMisleading(char c)
        {
            return c == '"' || char.IsControl(c) || char.GetUnicodeCategory(c) == UnicodeCategory.Format;
        }

        static byte[] Header(byte type)
        {
            return new[] { (byte)'P', (byte)'a', (byte)'d', (byte)1, type };
        }

        static byte[] Signed(byte[] packet, byte[] key)
        {
            return Join(packet, Signature(packet, key));
        }

        static byte[] Signature(byte[] packet, byte[] key)
        {
            using (var hmac = new HMACSHA256(key)) return Part(hmac.ComputeHash(packet), 0, SignatureSize);
        }

        static byte[] Part(byte[] source, int start, int length)
        {
            var part = new byte[length];
            Buffer.BlockCopy(source, start, part, 0, length);
            return part;
        }

        static byte[] Join(params byte[][] parts)
        {
            return parts.SelectMany(p => p).ToArray();
        }
    }

    static class Hex
    {
        public static string Text(byte[] bytes)
        {
            return BitConverter.ToString(bytes).Replace("-", "").ToLowerInvariant();
        }

        public static byte[] Parse(string text)
        {
            return Enumerable.Range(0, text.Length / 2).Select(i => Convert.ToByte(text.Substring(2 * i, 2), 16)).ToArray();
        }
    }
}
