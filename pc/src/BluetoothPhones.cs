using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// Finds a phone that sends input over Bluetooth. Windows also connects to phones that once were a controller but no
    /// longer have the app. Those never say anything, so this only listens until one does.
    /// </summary>
    sealed class BluetoothPhones : IDisposable
    {
        /// <summary>Phones repeat themselves more often than this.</summary>
        const int RepeatMs = 150;

        const int StopMs = 10000;

        readonly Dictionary<string, PhonePad> quiet = new Dictionary<string, PhonePad>(); // By path.
        readonly Dictionary<string, Stopwatch> replaced = new Dictionary<string, Stopwatch>(); // Phones that should stop sending first.
        string inUse, previous; // The phone that was returned last, and the one that's still in use until Leave.

        /// <summary>The phone that was returned last isn't in use any more.</summary>
        /// <param name="isReplaced">Whether another one took over, though it may still be sending.</param>
        /// <param name="next">What <see cref="Next"/> returned meanwhile, if anything.</param>
        public void Leave(bool isReplaced, PhonePad next)
        {
            if (isReplaced) replaced[previous] = Stopwatch.StartNew();
            previous = next == null ? null : inUse;
            if (next == null) inUse = null;
        }

        /// <summary>Returns a phone that started sending, or null if none did. Call this regularly.</summary>
        public PhonePad Next()
        {
            List<string> paths = PhonePad.Paths().Where(p => Phone(p) != inUse).ToList();
            foreach (string gone in quiet.Keys.Except(paths).ToList()) Remove(gone);
            foreach (string path in paths.Where(p => !quiet.ContainsKey(p)))
            {
                PhonePad pad = PhonePad.Open(path);
                if (pad != null) quiet[path] = pad;
            }
            List<string> sending = quiet.Keys.ToList().Where(IsTalking).ToList();
            // Or enough time went by. It may have come back before this could notice that it was gone.
            foreach (string stopped in replaced.Keys.Where(r => replaced[r].ElapsedMilliseconds >= StopMs || !sending.Any(p => Phone(p) == r)).ToList()) replaced.Remove(stopped);
            string talking = sending.FirstOrDefault(p => !replaced.ContainsKey(Phone(p)));
            if (talking == null) return null;
            // It talks on the channel that games see until it's asked to use the private one.
            string best = quiet.Keys.FirstOrDefault(p => quiet[p].IsPrivate && Phone(p) == Phone(talking)) ?? talking;
            PhonePad found = quiet[best];
            quiet.Remove(best);
            Dispose();
            found.IsPicked = true;
            if (previous == null) previous = Phone(best);
            inUse = Phone(best);
            return found;
        }

        /// <summary>What the paths of a phone's channels have in common.</summary>
        public static string Phone(string path)
        {
            return Regex.Replace(path.ToLowerInvariant(), @"&col\d+(#.*)&\d+#", "$1#");
        }

        public void Dispose()
        {
            foreach (string path in quiet.Keys.ToList()) Remove(path);
        }

        bool IsTalking(string path)
        {
            try
            {
                return quiet[path].Read(quiet[path].IsListening ? 0 : RepeatMs) != null;
            }
            catch (IOException)
            {
                Remove(path);
                return false;
            }
        }

        void Remove(string path)
        {
            quiet[path].Dispose();
            quiet.Remove(path);
        }
    }
}
