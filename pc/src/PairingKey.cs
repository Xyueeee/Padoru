using System;
using System.Linq;
using System.Security.Cryptography;
using System.Text;

namespace Padoru
{
    /// <summary>
    /// This PC's half of one pairing (ECDH on P-256). The phone app's PairingKey.kt explains why it's safe, and must match.
    /// Use each one only once.
    /// </summary>
    sealed class PairingKey : IDisposable
    {
        const int Size = 32;
        static readonly byte[] PublicHeader = Encoding.ASCII.GetBytes("ECK1").Concat(BitConverter.GetBytes(Size)).ToArray();

        readonly CngKey key;

        /// <summary>X then Y, 32 bytes each.</summary>
        public byte[] Public { get; private set; }

        public PairingKey() : this(CngKey.Create(CngAlgorithm.ECDiffieHellmanP256)) { }

        public PairingKey(CngKey key)
        {
            this.key = key;
            Public = key.Export(CngKeyBlobFormat.EccPublicBlob).Skip(PublicHeader.Length).ToArray();
        }

        /// <summary>Works out the shared key and the code to show. Returns false if the phone's key isn't valid.</summary>
        public bool Agree(byte[] phonePublic, string pcId, string phoneId, out byte[] shared, out string code)
        {
            shared = null;
            code = null;
            byte[] master;
            try
            {
                using (CngKey phone = CngKey.Import(PublicHeader.Concat(phonePublic).ToArray(), CngKeyBlobFormat.EccPublicBlob))
                using (var ecdh = new ECDiffieHellmanCng(key) { HashAlgorithm = CngAlgorithm.Sha256 })
                    master = ecdh.DeriveKeyMaterial(phone);
            }
            catch (CryptographicException)
            {
                return false;
            }
            byte[] both = Hex.Parse(pcId).Concat(Hex.Parse(phoneId)).Concat(Public).Concat(phonePublic).ToArray();
            shared = Hmac(master, "key", both);
            uint number = BitConverter.ToUInt32(Hmac(master, "code", both).Take(4).Reverse().ToArray(), 0);
            code = (number % 1000000).ToString("D6");
            return true;
        }

        public static byte[] Commitment(byte[] publicKey)
        {
            using (var sha = SHA256.Create()) return sha.ComputeHash(publicKey);
        }

        public void Dispose()
        {
            key.Dispose();
        }

        static byte[] Hmac(byte[] master, string purpose, byte[] data)
        {
            using (var hmac = new HMACSHA256(master)) return hmac.ComputeHash(Encoding.ASCII.GetBytes(purpose).Concat(data).ToArray());
        }
    }
}
