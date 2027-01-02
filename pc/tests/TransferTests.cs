using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;

namespace Padoru
{
    /// <summary>The same examples are in the phone app's TransferTest.kt.</summary>
    static class TransferTests
    {
        static readonly byte[] Key = Count(32, 0, 1), Phone = Count(16, 100, 1), Pc = Count(16, 200, 1), Iv = Count(16, 0, 3);

        public static void Run(Action<string, object, object> check)
        {
            var fromPhone = new Transfer.Seal(Key, true, Phone, Pc);
            var fromPc = new Transfer.Seal(Key, false, Phone, Pc);
            byte[] said = Encoding.ASCII.GetBytes("Padoru");
            check("sealed like the phone does", "46aa774f83af502dcdfc76e01611546ff17f3d24b4c8a5cb90f0908a0d7bfa82000306090c0f1215181b1e2124272a2d0cc7106e025d63461e4cafa3a3f8c6d0", Hex.Text(fromPhone.Close(said, Iv)));
            check("and the answer", "74dc8db57436b5148a25c0401e2baf465d2598642fb56cc773d3840aaae739d2000306090c0f1215181b1e2124272a2d640d338143063ccf73f5f720ecaeeab8", Hex.Text(fromPc.Close(said, Iv)));
            byte[] whole = fromPhone.Close(said);
            check("opens again", "Padoru", Encoding.ASCII.GetString(fromPhone.Open(whole)));
            check("not in the other direction", null, fromPc.Open(whole));
            check("not for another time", null, new Transfer.Seal(Key, true, Phone, Phone).Open(whole));
            check("not if it's cut off", true, Enumerable.Range(0, whole.Length).All(i => fromPhone.Open(whole.Take(i).ToArray()) == null));
            check("not if anything changed", true, Enumerable.Range(0, whole.Length).All(i => fromPhone.Open(whole.Select((b, at) => at == i ? (byte)(b ^ 1) : b).ToArray()) == null));
            Pieces(check);
            string folder = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid());
            try
            {
                Keeps(check, folder);
            }
            finally
            {
                if (Directory.Exists(folder)) Directory.Delete(folder, true);
            }
        }

        static void Pieces(Action<string, object, object> check)
        {
            foreach (int size in new[] { 1, 471, 472, 5000 })
            {
                byte[] all = Count(size, 0, 7), joined = null;
                var parts = new Parts(all);
                var joiner = new Parts.Joiner(parts.Start);
                for (int i = 0; i < parts.Count; i++) joined = joiner.Add(parts.Part(i));
                check("pieces of " + size + " bytes", true, joined != null && joined.SequenceEqual(all));
            }
            var some = new Parts(Count(2000, 0, 1));
            var missing = new Parts.Joiner(some.Start);
            missing.Add(some.Part(0));
            check("a missing piece", true, Enumerable.Range(2, some.Count - 2).All(i => missing.Add(some.Part(i)) == null));
            check("too large", null, new Parts.Joiner(Transfer.Joined(BitConverter.GetBytes(int.MaxValue), new byte[32])).Add(some.Part(0)));

            string folder = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid());
            var sent = new List<byte[]>();
            byte[] header = { (byte)'P', (byte)'a', (byte)'d', 1, 15 };
            var question = new Parts(new byte[] { 1, 1, 2, 3, 4, 5, 6, 7, 8 });
            using (var carrier = new UsbPhones.Carrier(m => { lock (sent) sent.Add(m); return true; }, new Backups(folder), () => null))
            {
                check("presses aren't part of a backup", false, carrier.Takes(new byte[] { 1, 0, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 }));
                check("the start is", true, carrier.Takes(Transfer.Joined(header, question.Start)));
                check("ready at once", 16, (int)sent[0][4]);
                header[4] = 17;
                check("so are the pieces", true, carrier.Takes(Transfer.Joined(header, question.Part(0))));
                for (int i = 0; i < 200; i++) { System.Threading.Thread.Sleep(5); lock (sent) if (sent.Count > 2) break; }
                lock (sent) check("answers over the cable", "15 17 000000", sent[1][4] + " " + sent[2][4] + " " + Hex.Text(sent[2].Skip(9).ToArray()));
            }
        }

        static void Keeps(Action<string, object, object> check, string folder)
        {
            var backups = new Backups(folder);
            check("none at first", "000000", Hex.Text(backups.Answer(Ask(1))));
            check("saves one", "00", Hex.Text(backups.Answer(Ask(2, Count(5000, 0, 1), "a", "My\nlayout", "p1"), "0102030405060708")));
            check("the same one of another phone", "00", Hex.Text(backups.Answer(Ask(2, new byte[] { 9 }, "a", "Other", "p2"), "ffffffffffffffff")));
            check("keeps both", 2, backups.All.Length);
            Backup mine = new Backups(folder).All.Single(b => b.Phone == "0102030405060708");
            check("knows them after a restart", "a My layout p1 5000", mine.Layout + " " + mine.Name + " " + mine.Print + " " + mine.Size);
            check("gives it back", true, backups.Answer(Ask(3, null, mine.Id)).Skip(1).SequenceEqual(Count(5000, 0, 1)));
            check("a new one replaces it", "00 2", Hex.Text(backups.Answer(Ask(2, new byte[] { 7, 8 }, "a", "My layout", "p3"), "0102030405060708")) + " " + backups.All.Length);
            check("and that's what comes back", "000708", Hex.Text(backups.Answer(Ask(3, null, mine.Id))));
            check("nothing outside the folder", "01", Hex.Text(backups.Answer(Ask(3, null, "..\\" + mine.Id))));
            check("a newer question", "03", Hex.Text(backups.Answer(Ask(9))));
            check("half a question", "03", Hex.Text(backups.Answer(new byte[] { 2, 1, 1 })));
            string path = Path.Combine(folder, mine.Id + ".backup");
            byte[] bytes = File.ReadAllBytes(path);
            bytes[bytes.Length - 1]++;
            File.WriteAllBytes(path, bytes);
            check("a damaged one", "01", Hex.Text(backups.Answer(Ask(3, null, mine.Id))));
            File.WriteAllText(Path.Combine(folder, "x.backup"), "something else");
            check("something else in the folder", 2, new Backups(folder).All.Length);
            byte[] look = Encoding.UTF8.GetBytes("{\"kind\":\"x\",\"previewDark\":\"AQL/\",\"previewLight\":\"AwQ=\",\"pictures\":{}}");
            backups.Answer(Ask(2, look, "a", "My layout", "p4"), "0102030405060708");
            check("what it looks like", "0102ff", Hex.Text(backups.PreviewOf(mine.Id, false)));
            check("and in light", "0304", Hex.Text(backups.PreviewOf(mine.Id, true)));
            check("nothing for an older one", true, backups.PreviewOf(backups.All.Single(b => b.Id != mine.Id).Id, false) == null);
            check("deletes one", "True 1", backups.Delete(mine.Id) + " " + backups.All.Length);
            check("which is gone then", "01", Hex.Text(backups.Answer(Ask(3, null, mine.Id))));
            using (new FileStream(Path.Combine(folder, backups.All[0].Id + ".backup"), FileMode.Open, FileAccess.Read, FileShare.Read))
                check("says so if it can't save", "02", Hex.Text(backups.Answer(Ask(2, new byte[] { 1 }, "a", "Other", "p"), "ffffffffffffffff")));
            check("and keeps the old one", "0009", Hex.Text(backups.Answer(Ask(3, null, backups.All[0].Id))));
        }

        /// <summary>What a phone asks.</summary>
        static byte[] Ask(byte what, byte[] file = null, params string[] texts)
        {
            IEnumerable<byte> said = new[] { what }.Concat(Hex.Parse("0102030405060708"));
            foreach (string text in texts) said = said.Concat(BitConverter.GetBytes((ushort)Encoding.UTF8.GetByteCount(text))).Concat(Encoding.UTF8.GetBytes(text));
            return said.Concat(file ?? new byte[0]).ToArray();
        }

        static byte[] Count(int size, int from, int step) { return Enumerable.Range(0, size).Select(i => (byte)(from + i * step)).ToArray(); }
    }
}
