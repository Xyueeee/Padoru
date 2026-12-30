using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.RegularExpressions;

namespace Padoru
{
    enum PlaceKind { Free, Ready, Phone, Other }

    /// <summary>A controller that isn't from this app.</summary>
    sealed class Controller
    {
        public string Name;
        public int Place;
    }

    /// <summary>One of the 4 places that Windows has for controllers, for the window's list.</summary>
    sealed class Place
    {
        public int Number;
        public PlaceKind Kind;
        public string Name, Device, Connection;
        public bool CanMoveUp, CanMoveDown;
    }

    static class Places
    {
        /// <summary>Only phones can be moved, and only to places that have one of this app's controllers.</summary>
        /// <param name="deviceOf">Tells which phone a connection belongs to.</param>
        public static List<Place> List(IEnumerable<Player> players, IEnumerable<Controller> others, Func<string, string> deviceOf)
        {
            var all = Enumerable.Range(1, Players.Max).Select(n => new Place { Number = n }).ToList();
            // A new one has no number at first.
            foreach (Controller other in others)
                foreach (Place place in all.Where(p => p.Number == other.Place && p.Kind == PlaceKind.Free))
                {
                    place.Kind = PlaceKind.Other;
                    place.Name = other.Name;
                }
            foreach (Player player in players)
                foreach (Place place in all.Where(p => p.Number == player.Place))
                {
                    place.Kind = player.Connection == null ? PlaceKind.Ready : PlaceKind.Phone;
                    place.Name = null;
                    place.Connection = player.Connection;
                    place.Device = player.Connection == null ? null : deviceOf(player.Connection);
                }
            List<Place> own = all.Where(p => p.Kind == PlaceKind.Phone || p.Kind == PlaceKind.Ready).ToList();
            foreach (Place phone in own.Where(p => p.Kind == PlaceKind.Phone))
            {
                phone.CanMoveUp = phone != own.First();
                phone.CanMoveDown = phone != own.Last();
            }
            return all;
        }
    }

    /// <summary>Notices when phones connect, switch or leave, for the log.</summary>
    sealed class Visits
    {
        readonly SortedDictionary<string, string> known = new SortedDictionary<string, string>(StringComparer.Ordinal); // How each phone is connected.
        readonly Dictionary<string, string> devices = new Dictionary<string, string>(); // Which phone was on each connection.

        /// <summary>What happened since the last call, by phone.</summary>
        /// <param name="nameOf">Tells what a connection is called.</param>
        public List<KeyValuePair<string, string>> Changes(IEnumerable<Player> players, Func<string, string> deviceOf, Func<string, string> nameOf)
        {
            var changes = new SortedDictionary<string, string>(StringComparer.Ordinal);
            List<Player> active = players.Where(p => p.Connection != null).ToList();
            foreach (Player player in active)
            {
                string before, device = deviceOf(player.Connection); // A phone can say who it is only after it connected.
                if (devices.TryGetValue(player.Connection, out before) && before != device && known.ContainsKey(before) && !known.ContainsKey(device))
                {
                    known[device] = known[before];
                    known.Remove(before);
                }
            }
            devices.Clear();
            foreach (Player player in active) devices[player.Connection] = deviceOf(player.Connection);
            foreach (string gone in known.Keys.Except(active.Select(p => deviceOf(p.Connection))).ToList())
            {
                known.Remove(gone);
                changes[gone] = "Disconnected.";
            }
            foreach (Player player in active)
            {
                string device = deviceOf(player.Connection), name = nameOf(player.Connection), before;
                if (known.TryGetValue(device, out before) && before == name) continue;
                changes[device] = before == null ? "Connected as player " + player.Place + ": " + name + "." : "Changed to " + name + ".";
                known[device] = name;
            }
            return changes.ToList();
        }
    }

    /// <summary>Icons for how a phone is connected, from the font of Windows' own icons.</summary>
    static class ConnectionIcon
    {
        const string Link = "\uE71B", Cable = "\uECF0", WiFi = "\uE701", Bluetooth = "\uE702"; // Both Windows 10 and 11 have all of these.
        const string Cross = "\uE711", Gamepad = "\uE7FC", Note = "\uEC4F", Globe = "\uE774"; // Small ones, at the corner.

        /// <summary>The same for a way to connect that no phone needs to use now.</summary>
        public static string[] Of(ConnectionMode mode)
        {
            return Of(mode == ConnectionMode.WinUsb ? Wired.UsbPrefix : mode == ConnectionMode.Midi ? Wired.MidiPrefix : mode == ConnectionMode.Tethering ? Wired.TetherPrefix
                : mode == ConnectionMode.WiFi ? "" : Wired.BluetoothPrefix, mode);
        }

        /// <summary>Returns the icon and the small one at its corner, which can be "".</summary>
        /// <param name="connection">The connection's id, or null if there's none.</param>
        public static string[] Of(string connection, ConnectionMode mode)
        {
            if (connection == null) return mode == ConnectionMode.Plain ? new[] { Bluetooth, Gamepad } : new[] { Link, Cross };
            return connection.StartsWith(Wired.UsbPrefix) ? new[] { Cable, Gamepad } : connection.StartsWith(Wired.MidiPrefix) ? new[] { Cable, Note }
                : connection.StartsWith(Wired.TetherPrefix) ? new[] { Cable, Globe } : new[] { connection.StartsWith(Wired.BluetoothPrefix) ? Bluetooth : WiFi, "" };
        }
    }

    /// <summary>What the user can do about a phone, for its page in the window.</summary>
    static class Advice
    {
        /// <summary>Returns null if there's nothing to do.</summary>
        /// <param name="how">What its connection is called, or null while it has none.</param>
        /// <param name="isStuck">Whether its cable only works in one direction.</param>
        /// <param name="isNew">Whether the mode was chosen here, and the phone doesn't know yet.</param>
        /// <param name="needsSetup">Whether it was never set up for WinUSB.</param>
        public static string For(ConnectionMode mode, string how, bool isStuck, bool isNew, bool needsSetup)
        {
            if (isStuck) return "The phone doesn't receive anything through its cable. Unplug the cable and plug it back in.";
            if (how != null)
                return mode == ConnectionMode.Automatic && needsSetup && !how.StartsWith("Wired") ? "To use the cable instead, set up WinUSB with \"Add a phone\"." : null;
            if (isNew) return "It can't be reached now. It changes once it connects.";
            if (needsSetup && mode == ConnectionMode.WinUsb) return "Set up WinUSB for it with \"Add a phone\". You only do that once.";
            return string.Join(" ", ModeSync.Waiting(mode, true).Split('\n').Skip(1));
        }

        /// <summary>The status without the line that says how each player is connected, for next to a list that shows it.</summary>
        public static string WithoutPlayers(string status)
        {
            return string.Join("\n", status.Split('\n').Where(line => !Regex.IsMatch(line, "^P[1-4]: ")));
        }
    }
}
