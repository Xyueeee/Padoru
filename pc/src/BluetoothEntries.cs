using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using System.Threading;

namespace Padoru
{
    /// <summary>What Windows lists as a Bluetooth controller. Hides phones that are away, see <see cref="Hiding"/>. Needs administrator rights.</summary>
    sealed class BluetoothEntries : IDisposable
    {
        const int LookMs = 250;
        const int MaxTries = 40; // Windows can take a while to load a new controller, but most entries are something else.

        readonly Hiding hiding;
        readonly Stopwatch clock = Stopwatch.StartNew(); // Windows' own count starts over after 25 days.
        readonly Func<string, bool> worksAlone, hasLeft;
        readonly Thread keeper;
        readonly Dictionary<string, uint> nodes = new Dictionary<string, uint>(); // By address, like the next two.
        readonly Dictionary<string, int> tries = new Dictionary<string, int>();
        readonly HashSet<string> phones = new HashSet<string>();
        volatile bool closing;
        string problem;

        /// <param name="isTalking">Whether the phone with this address sends input over Bluetooth.</param>
        /// <param name="worksAlone">See <see cref="Hiding.Close"/>.</param>
        /// <param name="hasLeft">The same.</param>
        public BluetoothEntries(Func<string, bool> isTalking, Func<string, bool> worksAlone, Func<string, bool> hasLeft)
        {
            this.worksAlone = worksAlone;
            this.hasLeft = hasLeft;
            string path = Pairings.PathOf("hidden");
            hiding = new Hiding(Load(path), hidden => SafeFile.TryWrite(path, hidden, "which phones are hidden"), PhonePad.IsConnected, phones.Contains, isTalking, Turn);
            keeper = new Thread(Keep) { IsBackground = true };
            keeper.Start();
        }

        /// <summary>Do this once nothing uses the phones any more, as Windows doesn't switch off what's open.</summary>
        public void Dispose()
        {
            closing = true;
            keeper.Join();
        }

        static IEnumerable<string> Load(string path)
        {
            try { return File.Exists(path) ? File.ReadAllLines(path).Where(PhonePad.IsAddress).ToArray() : new string[0]; }
            catch (IOException e) { Log.Write("Couldn't read which phones are hidden: " + e.Message); }
            catch (UnauthorizedAccessException e) { Log.Write("Couldn't read which phones are hidden: " + e.Message); }
            return new string[0];
        }

        void Keep()
        {
            while (!closing)
            {
                try
                {
                    Dictionary<string, bool> all = All();
                    FindPhones(all);
                    hiding.Look(all, clock.ElapsedMilliseconds);
                }
                catch (Exception e) // Windows' device list can change at any time. The next look may work.
                {
                    if (problem != e.Message) Log.Write("Hiding phones: " + e.Message);
                    problem = e.Message;
                }
                Thread.Sleep(LookMs);
            }
            try { hiding.Close(All(), worksAlone, hasLeft); }
            catch (Exception e) { Log.Write("Hiding phones: " + e.Message); }
        }

        /// <summary>Every Bluetooth device for input, by address, and whether it's on.</summary>
        Dictionary<string, bool> All()
        {
            nodes.Clear();
            var all = new Dictionary<string, bool>();
            int size;
            if (CM_Get_Device_ID_List_SizeW(out size, "BTHENUM", PresentOnes) != 0 || size < 2) return all;
            var text = new char[size];
            if (CM_Get_Device_ID_ListW("BTHENUM", text, size, PresentOnes) != 0) return all;
            foreach (string id in new string(text).Split(new[] { '\0' }, StringSplitOptions.RemoveEmptyEntries))
            {
                Match found = Regex.Match(id, @"^BTHENUM\\\{00001124-.*&([0-9a-f]{12})_C\d+$", RegexOptions.IgnoreCase);
                uint node;
                int status, trouble;
                if (!found.Success || CM_Locate_DevNodeW(out node, id, 0) != 0 || CM_Get_DevNode_Status(out status, out trouble, node, 0) != 0) continue;
                string address = found.Groups[1].Value.ToLowerInvariant();
                nodes[address] = node;
                all[address] = (status & HasProblem) == 0 || trouble != Disabled;
            }
            return all;
        }

        void FindPhones(Dictionary<string, bool> all)
        {
            foreach (string gone in tries.Keys.Except(all.Keys).ToList()) tries.Remove(gone);
            phones.IntersectWith(all.Keys);
            List<string> unknown = all.Where(e => e.Value && !phones.Contains(e.Key) && Tries(e.Key) < MaxTries).Select(e => e.Key).ToList();
            if (unknown.Count == 0) return;
            foreach (string address in unknown) tries[address] = Tries(address) + 1;
            foreach (string path in PhonePad.Paths())
            {
                string address = PhonePad.AddressOf(path);
                if (address != null) phones.Add(address);
            }
        }

        int Tries(string address)
        {
            int count;
            return tries.TryGetValue(address, out count) ? count : 0;
        }

        bool Turn(string address, bool isOn)
        {
            int result = isOn ? CM_Enable_DevNode(nodes[address], 0) : CM_Disable_DevNode(nodes[address], NoQuestions | AfterRestartToo);
            Log.Write("Bluetooth: " + (PhonePad.NameOf(address) ?? "phone") + (isOn ? " is calling, so it's a controller again" : " is away, so it's hidden from games")
                + (result == 0 ? "." : ", but Windows refused (" + result + ")."));
            return result == 0;
        }

        const int PresentOnes = 0x101, HasProblem = 0x400, Disabled = 22, NoQuestions = 4, AfterRestartToo = 8;

        [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode)] static extern int CM_Get_Device_ID_List_SizeW(out int size, string filter, int flags);
        [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode)] static extern int CM_Get_Device_ID_ListW(string filter, [Out] char[] text, int size, int flags);
        [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode)] static extern int CM_Locate_DevNodeW(out uint node, string id, int flags);
        [DllImport("cfgmgr32.dll")] static extern int CM_Get_DevNode_Status(out int status, out int problem, uint node, int flags);
        [DllImport("cfgmgr32.dll")] static extern int CM_Enable_DevNode(uint node, int flags);
        [DllImport("cfgmgr32.dll")] static extern int CM_Disable_DevNode(uint node, int flags);
    }
}
