using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;

namespace Padoru
{
    /// <summary>
    /// Takes one question from a phone and brings it the answer, such as a layout to keep. The phone app's Transfer.kt explains how,
    /// and must match.
    /// </summary>
    static class Transfer
    {
        public const int NonceSize = 16, Most = 40 * 1024 * 1024 + 4096;
        const int SilentMs = 10000, ConnectMs = 5000, IvSize = 16, MacSize = 32;

        /// <summary>One direction. What was said in one can't be played back in the other.</summary>
        public sealed class Seal
        {
            readonly byte[] crypt, check;

            public Seal(byte[] key, bool isFromPhone, byte[] phoneNonce, byte[] pcNonce)
            {
                string side = isFromPhone ? "phone" : "pc";
                crypt = Hmac(key, Encoding.ASCII.GetBytes("Padoru lock " + side), phoneNonce, pcNonce);
                check = Hmac(key, Encoding.ASCII.GetBytes("Padoru check " + side), phoneNonce, pcNonce);
            }

            public byte[] Close(byte[] plain, byte[] iv = null)
            {
                iv = iv ?? WifiHost.Random(IvSize);
                using (Aes aes = Aes.Create())
                using (ICryptoTransform cipher = aes.CreateEncryptor(crypt, iv)) // CBC with PKCS7 is what it starts with.
                {
                    byte[] body = cipher.TransformFinalBlock(plain, 0, plain.Length);
                    return Joined(Hmac(check, iv, body), iv, body);
                }
            }

            /// <summary>Null if it isn't exactly what the other side sent.</summary>
            public byte[] Open(byte[] whole)
            {
                if (whole.Length < MacSize + IvSize) return null;
                int wrong = 0; // Always looks at all of it, so the time it takes doesn't tell how much was right.
                using (var hmac = new HMACSHA256(check))
                {
                    byte[] expected = hmac.ComputeHash(whole, MacSize, whole.Length - MacSize);
                    for (int i = 0; i < MacSize; i++) wrong |= expected[i] ^ whole[i];
                }
                if (wrong != 0) return null;
                try
                {
                    using (Aes aes = Aes.Create())
                    using (ICryptoTransform cipher = aes.CreateDecryptor(crypt, whole.Skip(MacSize).Take(IvSize).ToArray()))
                        return cipher.TransformFinalBlock(whole, MacSize + IvSize, whole.Length - MacSize - IvSize);
                }
                catch (CryptographicException)
                {
                    return null;
                }
            }
        }

        /// <summary>Connects to a phone that waits for it. Throws IOException or SocketException if that ends early.</summary>
        /// <param name="answer">Gets the question, and returns the answer.</param>
        public static void Serve(IPEndPoint phone, byte[] phoneNonce, byte[] key, Func<byte[], byte[]> answer)
        {
            using (var client = new TcpClient(AddressFamily.InterNetwork) { ReceiveTimeout = SilentMs, SendTimeout = SilentMs })
            {
                IAsyncResult connecting = client.BeginConnect(phone.Address, phone.Port, null, null);
                if (!connecting.AsyncWaitHandle.WaitOne(ConnectMs)) throw new IOException("The phone can't be reached.");
                client.EndConnect(connecting);
                using (NetworkStream stream = client.GetStream())
                {
                    byte[] mine = WifiHost.Random(NonceSize);
                    stream.Write(mine, 0, mine.Length);
                    byte[] question = new Seal(key, true, phoneNonce, mine).Open(Read(stream));
                    if (question == null) throw new IOException("What arrived isn't what the phone sent.");
                    byte[] reply = new Seal(key, false, phoneNonce, mine).Close(answer(question));
                    stream.Write(BitConverter.GetBytes(reply.Length), 0, 4);
                    stream.Write(reply, 0, reply.Length);
                    stream.ReadByte(); // Until the phone closes it, or the last of it could get lost.
                }
            }
        }

        static byte[] Read(Stream from)
        {
            int size = BitConverter.ToInt32(Read(from, 4), 0);
            if (size < 0 || size > Most + 1024) throw new IOException("The phone sent too much.");
            return Read(from, size);
        }

        static byte[] Read(Stream from, int size)
        {
            var all = new byte[size];
            for (int done = 0, length; done < size; done += length)
                if ((length = from.Read(all, done, size - done)) == 0) throw new IOException("The phone went away.");
            return all;
        }

        static byte[] Hmac(byte[] key, params byte[][] parts)
        {
            using (var hmac = new HMACSHA256(key)) return hmac.ComputeHash(Joined(parts));
        }

        public static byte[] Joined(params byte[][] parts)
        {
            var all = new byte[parts.Sum(p => p.Length)];
            int at = 0;
            foreach (byte[] part in parts)
            {
                Buffer.BlockCopy(part, 0, all, at, part.Length);
                at += part.Length;
            }
            return all;
        }

        public static byte[] Sha256(byte[] of)
        {
            using (SHA256 sum = SHA256.Create()) return sum.ComputeHash(of);
        }
    }

    /// <summary>Something large in pieces that fit on the cable.</summary>
    sealed class Parts
    {
        public const int Size = 471, StartSize = 36; // With what's in front of it, a piece has 480 bytes.
        readonly byte[] all;

        public Parts(byte[] all)
        {
            this.all = all;
        }

        public int Count { get { return (all.Length + Size - 1) / Size; } }

        public byte[] Start { get { return Transfer.Joined(BitConverter.GetBytes(all.Length), Transfer.Sha256(all)); } }

        public byte[] Part(int at)
        {
            var part = new byte[4 + Math.Min(Size, all.Length - at * Size)];
            BitConverter.GetBytes(at).CopyTo(part, 0);
            Buffer.BlockCopy(all, at * Size, part, 4, part.Length - 4);
            return part;
        }

        /// <summary>Puts them together again.</summary>
        public sealed class Joiner
        {
            readonly byte[] all, sum;
            readonly int count;
            int next;
            bool isBroken;

            public Joiner(byte[] start)
            {
                int size = BitConverter.ToInt32(start, 0);
                isBroken = size < 1 || size > Transfer.Most;
                all = new byte[isBroken ? 0 : size];
                sum = start.Skip(4).ToArray();
                count = (all.Length + Size - 1) / Size;
            }

            /// <summary>Returns all of it once this was the last one. Never, if one is missing or something changed.</summary>
            public byte[] Add(byte[] piece)
            {
                if (isBroken || piece.Length < 4) return null;
                int at = BitConverter.ToInt32(piece, 0);
                if (at < next) return null; // Sent twice.
                if (at != next || piece.Length - 4 != Math.Min(Size, all.Length - at * Size))
                {
                    isBroken = true;
                    return null;
                }
                Buffer.BlockCopy(piece, 4, all, at * Size, piece.Length - 4);
                if (++next < count) return null;
                isBroken = !Transfer.Sha256(all).SequenceEqual(sum);
                return isBroken ? null : all;
            }
        }
    }
}
