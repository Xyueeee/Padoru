using System;
using System.IO;
using System.Linq;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// What a phone is told about its virtual controller. Must match the phone app's Feedback.kt. Versions before 1.4 ignore it
    /// on the network and the cable, and must never get it over Bluetooth. See <see cref="ModeSync.HearsFeedback"/>.
    /// </summary>
    struct Feedback
    {
        const byte CableType = 12, PlayerBase = 0x50, LacksAdminBase = 0x58, LacksAdminBit = 0x80, RumbleBase = 0x80;
        const double LargeShare = 0.8, SmallShare = 0.33; // The phone app's Vibration.kt has the same numbers.

        /// <summary>The player number that games know the phone by, or 0 if it has none.</summary>
        public readonly byte Player;

        /// <summary>How strongly the game wants each motor to run.</summary>
        public readonly byte Large, Small;

        /// <summary>Whether this app has no administrator rights, which WinUSB needs.</summary>
        public readonly bool LacksAdmin;

        public Feedback(int player, byte large = 0, byte small = 0, bool lacksAdmin = false)
        {
            LacksAdmin = lacksAdmin;
            Player = (byte)(player < 0 || player > Players.Max ? 0 : player);
            Large = large;
            Small = small;
        }

        public byte[] Bytes { get { return new[] { (byte)(LacksAdmin ? Player | LacksAdminBit : Player), Large, Small }; } }

        /// <summary>The same for the cable. The network has its own, signed.</summary>
        public byte[] CableMessage { get { return new byte[] { (byte)'P', (byte)'a', (byte)'d', 1, CableType }.Concat(Bytes).ToArray(); } }

        /// <summary>The player number and the rights, as Bluetooth has room for one byte.</summary>
        public byte BluetoothPlayer { get { return (byte)((LacksAdmin ? LacksAdminBase : PlayerBase) + Player); } }

        /// <summary>Both motors as one, for the same reason. The phone takes it for the strength of each, so it mixes them to what they are here.</summary>
        public byte BluetoothRumble
        {
            get
            {
                double mixed = Math.Min(255, LargeShare * Large + SmallShare * Small) / (LargeShare + SmallShare);
                return (byte)(RumbleBase + (Large + Small == 0 ? 0 : Math.Max(1, (int)Math.Round(mixed / 2))));
            }
        }
    }

    /// <summary>Says when a phone has to hear its <see cref="Feedback"/>. Rumble is repeated while it goes on, as phones stop by themselves once it isn't.</summary>
    sealed class Teller
    {
        const int RepeatMs = 250; // Phones wait for 800.

        /// <summary>How often to look whether something is due, even if the phone says nothing meanwhile.</summary>
        public const int LookMs = 15;

        readonly int apartMs;
        Feedback told;
        long toldMs;

        /// <param name="apartMs">The shortest time between two changes, as games can make them for every picture.</param>
        public Teller(int apartMs = 15) { this.apartMs = apartMs; }

        public bool IsDue(Feedback now, long ms)
        {
            if (now.Player != told.Player || now.LacksAdmin != told.LacksAdmin) return true;
            bool isOn = now.Large + now.Small > 0;
            return ms - toldMs >= (now.Equals(told) ? isOn ? RepeatMs : long.MaxValue : apartMs);
        }

        public void Told(Feedback feedback, long ms)
        {
            told = feedback;
            toldMs = ms;
        }
    }

    /// <summary>Does something again and again on its own thread until it's disposed, which waits for the last one. An IOException ends it, as the phone is gone then.</summary>
    sealed class Repeater : IDisposable
    {
        readonly ManualResetEvent stop = new ManualResetEvent(false);
        readonly Thread thread;

        public Repeater(Action action, int everyMs)
        {
            thread = new Thread(() =>
            {
                try
                {
                    while (!stop.WaitOne(everyMs)) action();
                }
                catch (IOException) { }
            }) { IsBackground = true, Name = "Repeater" };
            thread.Start();
        }

        public void Dispose()
        {
            stop.Set();
            thread.Join();
            stop.Dispose();
        }
    }
}
