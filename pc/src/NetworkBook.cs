using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;

namespace Padoru
{
    /// <summary>Whether to use a network. Only on <see cref="Own"/> and <see cref="Yes"/> ones does this PC send anything.</summary>
    enum Trust
    {
        /// <summary>A phone's cable, or a network that only this PC is on or makes itself.</summary>
        Own,

        /// <summary>What the user said.</summary>
        Yes, No,

        /// <summary>The user has to be asked.</summary>
        New,

        /// <summary>Not known yet, or never used, as VPNs.</summary>
        Unsure
    }

    /// <summary>What Windows says about one network adapter.</summary>
    sealed class NetworkFacts
    {
        public string Adapter;

        /// <summary>Stands for the network, and stays the same. Null if Windows didn't recognise it yet.</summary>
        public string Id;

        /// <summary>Its name in Windows, or null.</summary>
        public string Name;

        public bool IsCable, IsVpn, HasGateway, HasAddress;

        /// <summary>This PC's own addresses there, each with its mask.</summary>
        public Tuple<IPAddress, IPAddress>[] Addresses = new Tuple<IPAddress, IPAddress>[0];

        public bool Has(IPAddress address) { return Addresses.Any(a => Tethering.IsSameNetwork(a.Item1, a.Item2, address)); }
    }

    /// <summary>A network that the user said something about.</summary>
    sealed class KnownNetwork
    {
        public string Id;

        /// <summary>As it was last called in Windows, or null.</summary>
        public string Name;

        public bool IsAllowed;
    }

    /// <summary>Remembers on which networks this PC may show up. Can be used from any thread.</summary>
    sealed class NetworkBook
    {
        public const int Max = 50;

        readonly string path;
        readonly object gate = new object();
        readonly List<KnownNetwork> answers = new List<KnownNetwork>(); // The oldest one first. One is replaced, never changed, as others may be reading it.
        volatile int changes;

        /// <param name="path">Null to only remember them until the app closes.</param>
        public NetworkBook(string path = null)
        {
            this.path = path;
            try
            {
                if (path == null || !File.Exists(path)) return;
                foreach (string[] line in File.ReadAllLines(path).Select(l => l.Split(new[] { ' ' }, 3)))
                    if (line.Length >= 2 && line[1] != "" && (line[0] == "yes" || line[0] == "no"))
                        answers.Add(new KnownNetwork { Id = line[1], IsAllowed = line[0] == "yes", Name = line.Length == 3 ? line[2] : null });
            }
            catch (IOException e) { Log.Write("Couldn't read the networks: " + e.Message); }
            catch (UnauthorizedAccessException e) { Log.Write("Couldn't read the networks: " + e.Message); }
        }

        public static string DefaultPath { get { return Pairings.PathOf("networks"); } }

        /// <summary>Another number after every answer.</summary>
        public int Changes { get { return changes; } }

        /// <summary>The newest answer first.</summary>
        public KnownNetwork[] Known { get { lock (gate) return Enumerable.Reverse(answers).ToArray(); } }

        public static bool MayTalk(Trust trust) { return trust == Trust.Own || trust == Trust.Yes; }

        public Trust TrustOf(NetworkFacts network)
        {
            if (!network.HasAddress) return Trust.Unsure;
            if (network.IsCable) return Trust.Own;
            if (network.IsVpn) return Trust.Unsure;
            if (!network.HasGateway) return Trust.Own;
            if (network.Id == null) return Trust.Unsure;
            lock (gate)
            {
                int i = answers.FindLastIndex(a => a.Id == network.Id);
                return i < 0 ? Trust.New : answers[i].IsAllowed ? Trust.Yes : Trust.No;
            }
        }

        /// <summary>Whether to send to this address, or listen to it.</summary>
        public bool MayTalk(NetworkFacts[] networks, IPAddress address)
        {
            return networks.Any(n => MayTalk(TrustOf(n)) && n.Has(address));
        }

        /// <summary>The one that the user has to say something about, or null.</summary>
        /// <param name="wantsWifi">Whether they want it now, so that a network they refused matters again.</param>
        public NetworkFacts ToAsk(NetworkFacts[] networks, bool wantsWifi)
        {
            NetworkFacts unasked = networks.FirstOrDefault(n => TrustOf(n) == Trust.New);
            if (unasked != null || !wantsWifi || networks.Any(n => TrustOf(n) == Trust.Yes)) return unasked;
            return networks.FirstOrDefault(n => TrustOf(n) == Trust.No);
        }

        public void Answer(NetworkFacts network, bool isOwn) { Answer(network.Id, network.Name, isOwn); }

        public void Answer(string id, string name, bool isOwn)
        {
            lock (gate)
            {
                answers.RemoveAll(a => a.Id == id);
                answers.Add(new KnownNetwork { Id = id, Name = Clean(name), IsAllowed = isOwn });
                if (answers.Count > Max) answers.RemoveAt(0);
                changes++;
                Save();
            }
        }

        /// <summary>The user is asked again when this PC is on it.</summary>
        public void Forget(string id)
        {
            lock (gate)
            {
                if (answers.RemoveAll(a => a.Id == id) == 0) return;
                changes++;
                Save();
            }
        }

        /// <summary>Takes over names that changed in Windows, or that weren't saved.</summary>
        public void Seen(NetworkFacts[] networks)
        {
            lock (gate)
            {
                bool isNew = false;
                foreach (NetworkFacts network in networks)
                {
                    int i = answers.FindIndex(a => a.Id == network.Id);
                    string name = Clean(network.Name);
                    if (i < 0 || name == null || answers[i].Name == name) continue;
                    answers[i] = new KnownNetwork { Id = network.Id, Name = name, IsAllowed = answers[i].IsAllowed };
                    isNew = true;
                }
                if (isNew) Save();
            }
        }

        /// <summary>Each network is one line in the file.</summary>
        static string Clean(string name)
        {
            name = name == null ? "" : new string(name.Select(c => char.IsControl(c) ? ' ' : c).ToArray()).Trim();
            return name == "" ? null : name;
        }

        void Save()
        {
            if (path != null) SafeFile.TryWrite(path, answers.Select(a => (a.IsAllowed ? "yes " : "no ") + a.Id + (a.Name == null ? "" : " " + a.Name)), "the networks");
        }
    }
}
