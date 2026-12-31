using System.Linq;

namespace Padoru
{
    /// <summary>
    /// What a phone is told about its virtual controller. Must match the phone app's Feedback.kt. Versions before 1.4 ignore it
    /// on the network and the cable, and must never get it over Bluetooth. See <see cref="ModeSync.HearsFeedback"/>.
    /// </summary>
    struct Feedback
    {
        const byte CableType = 12, PlayerBase = 0x50, LacksAdminBase = 0x58, LacksAdminBit = 0x80;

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
    }
}
