using System.Collections.Generic;

namespace Padoru
{
    /// <summary>
    /// Fits messages into MIDI, which only allows 7 bits in each byte. Must match the phone app's MidiFraming.kt: every 7
    /// bytes get another one before them, with their top bits.
    /// </summary>
    sealed class MidiFraming
    {
        const byte Start = 0xF0, Experimental = 0x7D, End = 0xF7, FirstRealtime = 0xF8, TopBit = 0x80;
        const int Group = 7, MaxSize = 256;

        readonly List<byte> received = new List<byte>();
        bool isInside;

        public static byte[] Wrap(byte[] message)
        {
            var wrapped = new List<byte> { Start, Experimental };
            for (int start = 0; start < message.Length; start += Group)
            {
                int top = wrapped.Count;
                wrapped.Add(0);
                for (int i = start; i < message.Length && i < start + Group; i++)
                {
                    if ((message[i] & TopBit) != 0) wrapped[top] |= (byte)(1 << (i - start));
                    wrapped.Add((byte)(message[i] & ~TopBit));
                }
            }
            wrapped.Add(End);
            return wrapped.ToArray();
        }

        /// <summary>Returns the messages that this completes. They can arrive in pieces.</summary>
        public List<byte[]> Read(byte[] data, int size)
        {
            var messages = new List<byte[]>();
            for (int i = 0; i < size; i++)
            {
                byte part = data[i];
                if (part >= FirstRealtime) continue; // Allowed anywhere, and means nothing here.
                if (part == Start)
                {
                    received.Clear();
                    isInside = true;
                }
                else if (part == End && isInside)
                {
                    isInside = false;
                    if (received.Count > 0 && received[0] == Experimental) messages.Add(Unwrap());
                }
                else if (part >= TopBit || received.Count == MaxSize) isInside = false;
                else if (isInside) received.Add(part);
            }
            return messages;
        }

        byte[] Unwrap()
        {
            var message = new List<byte>();
            for (int top = 1; top < received.Count; top += Group + 1)
                for (int i = 0; i < Group && top + 1 + i < received.Count; i++)
                    message.Add((byte)(received[top + 1 + i] | ((received[top] >> i & 1) != 0 ? TopBit : 0)));
            return message.ToArray();
        }
    }
}
