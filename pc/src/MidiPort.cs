using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;

namespace Padoru
{
    /// <summary>A phone in USB MIDI mode, through the MIDI driver that Windows has for all such devices.</summary>
    sealed class MidiPort : IDisposable
    {
        const string PhoneName = "MIDI function"; // Android calls every phone this.
        const int Buffers = 8, BufferSize = 256, CallEvent = 0x50000, Done = 1, AskPath = 0x80C, AskPathSize = 0x80D;

        /// <summary>One direction of a MIDI device, as Windows lists it.</summary>
        public sealed class End
        {
            public int Index;
            public string Name, Path; // The path can be null.
        }

        public sealed class Phone
        {
            public string Id;
            public string Path; // Null if Windows doesn't say.
            public int Input, Output;
        }

        static readonly int HeaderSize = Marshal.SizeOf(typeof(Header));
        static readonly int FlagsAt = (int)Marshal.OffsetOf(typeof(Header), "Flags"), SizeAt = (int)Marshal.OffsetOf(typeof(Header), "Size"),
            ReceivedAt = (int)Marshal.OffsetOf(typeof(Header), "Received");

        readonly AutoResetEvent arrived = new AutoResetEvent(false);
        readonly MidiFraming framing = new MidiFraming();
        readonly Queue<byte[]> messages = new Queue<byte[]>();
        readonly IntPtr[] filling = new IntPtr[Buffers]; // Windows fills them in turn.
        readonly IntPtr input, output;
        IntPtr sending;
        int next;

        /// <summary>Throws IOException if there's no phone, or something else is using it.</summary>
        public MidiPort(Phone phone)
        {
            Check(midiInOpen(out input, phone.Input, arrived.SafeWaitHandle.DangerousGetHandle(), IntPtr.Zero, CallEvent));
            try
            {
                Check(midiOutOpen(out output, phone.Output, IntPtr.Zero, IntPtr.Zero, 0));
                for (int i = 0; i < Buffers; i++)
                {
                    filling[i] = NewHeader();
                    Check(midiInPrepareHeader(input, filling[i], HeaderSize));
                    Check(midiInAddBuffer(input, filling[i], HeaderSize));
                }
                sending = NewHeader();
                Check(midiOutPrepareHeader(output, sending, HeaderSize));
                Marshal.WriteInt32(sending, FlagsAt, Marshal.ReadInt32(sending, FlagsAt) | Done);
                Check(midiInStart(input));
                // Windows numbers them anew whenever one comes or goes, so this may have opened another one.
                if (!Phones().Any(p => p.Id == phone.Id && p.Input == phone.Input && p.Output == phone.Output)) throw new IOException("The phones changed meanwhile.");
            }
            catch (IOException)
            {
                Dispose();
                throw;
            }
        }

        /// <summary>Returns the next message, or null if none came in time. Throws IOException once the phone is gone.</summary>
        public byte[] Read(int timeoutMs)
        {
            Collect();
            if (messages.Count == 0 && arrived.WaitOne(timeoutMs)) Collect();
            return messages.Count > 0 ? messages.Dequeue() : null;
        }

        /// <summary>Returns false if the last one is still on its way. Throws IOException once the phone is gone.</summary>
        public bool Write(byte[] message)
        {
            int flags = Marshal.ReadInt32(sending, FlagsAt);
            if ((flags & Done) == 0) return false;
            byte[] wrapped = MidiFraming.Wrap(message);
            Marshal.Copy(wrapped, 0, Marshal.ReadIntPtr(sending), wrapped.Length);
            Marshal.WriteInt32(sending, SizeAt, wrapped.Length);
            Marshal.WriteInt32(sending, FlagsAt, flags & ~Done);
            Check(midiOutLongMsg(output, sending, HeaderSize));
            return true;
        }

        public void Dispose()
        {
            if (output != IntPtr.Zero)
            {
                midiOutReset(output);
                Free(sending, h => midiOutUnprepareHeader(output, h, HeaderSize));
                midiOutClose(output);
            }
            midiInReset(input); // Hands every buffer back.
            foreach (IntPtr header in filling) Free(header, h => midiInUnprepareHeader(input, h, HeaderSize));
            midiInClose(input);
            arrived.Dispose();
        }

        void Collect()
        {
            while (true)
            {
                IntPtr header = filling[next];
                int flags = Marshal.ReadInt32(header, FlagsAt);
                if ((flags & Done) == 0) return;
                var data = new byte[Marshal.ReadInt32(header, ReceivedAt)];
                Marshal.Copy(Marshal.ReadIntPtr(header), data, 0, data.Length);
                foreach (byte[] message in framing.Read(data, data.Length)) messages.Enqueue(message);
                Marshal.WriteInt32(header, FlagsAt, flags & ~Done);
                Marshal.WriteInt32(header, ReceivedAt, 0);
                Check(midiInAddBuffer(input, header, HeaderSize));
                next = (next + 1) % Buffers;
            }
        }

        static IntPtr NewHeader()
        {
            IntPtr header = Marshal.AllocHGlobal(HeaderSize);
            var empty = new Header { Data = Marshal.AllocHGlobal(BufferSize), Size = BufferSize, Reserved2 = new IntPtr[8] };
            Marshal.StructureToPtr(empty, header, false);
            return header;
        }

        static void Free(IntPtr header, Func<IntPtr, int> unprepare)
        {
            if (header == IntPtr.Zero) return;
            if (unprepare(header) != 0) return; // Windows may still write to it, so rather lose the memory.
            Marshal.FreeHGlobal(Marshal.ReadIntPtr(header));
            Marshal.FreeHGlobal(header);
        }

        static void Check(int error)
        {
            if (error != 0) throw new IOException("The phone's MIDI connection failed (" + error + ").");
        }

        /// <summary>
        /// Puts the two directions of each phone together, as Windows lists them separately and in any order. A phone that
        /// Windows says nothing else about only counts if it's the only one, or two could get mixed up.
        /// </summary>
        public static List<Phone> Match(IEnumerable<End> inputs, IEnumerable<End> outputs)
        {
            List<End> from = inputs.Where(e => e.Name.Contains(PhoneName)).ToList(), to = outputs.Where(e => e.Name.Contains(PhoneName)).ToList();
            var phones = new List<Phone>();
            foreach (IGrouping<string, End> input in from.GroupBy(e => DeviceOf(e.Path)))
            {
                List<End> theirs = to.Where(e => DeviceOf(e.Path) == input.Key).ToList();
                if (theirs.Count == 0 || input.Key == "" && (theirs.Count > 1 || input.Count() > 1)) continue;
                phones.Add(new Phone
                {
                    Id = Wired.MidiPrefix + (input.Key == "" ? "phone" : input.Key.Replace(' ', '_')),
                    Path = input.Key == "" ? null : input.First().Path,
                    Input = input.First().Index,
                    Output = theirs[0].Index
                });
            }
            return phones;
        }

        /// <summary>The part of a path that says which device it is, or nothing if it isn't known.</summary>
        static string DeviceOf(string path)
        {
            return path == null ? "" : path.Split(new[] { "#{" }, StringSplitOptions.None)[0].ToLowerInvariant();
        }

        /// <summary>The phones that are in MIDI mode now.</summary>
        public static List<Phone> Phones()
        {
            var inputs = new List<End>();
            for (int i = midiInGetNumDevs() - 1; i >= 0; i--)
            {
                InputInfo info;
                if (midiInGetDevCaps((IntPtr)i, out info, Marshal.SizeOf(typeof(InputInfo))) == 0 && info.Name.Contains(PhoneName))
                    inputs.Add(new End { Index = i, Name = info.Name, Path = PathOf(i, midiInMessage) });
            }
            var outputs = new List<End>();
            for (int i = inputs.Count == 0 ? -1 : midiOutGetNumDevs() - 1; i >= 0; i--)
            {
                OutputInfo info;
                if (midiOutGetDevCaps((IntPtr)i, out info, Marshal.SizeOf(typeof(OutputInfo))) == 0 && info.Name.Contains(PhoneName))
                    outputs.Add(new End { Index = i, Name = info.Name, Path = PathOf(i, midiOutMessage) });
            }
            return Match(inputs, outputs);
        }

        /// <summary>Which of Windows' devices this is, or null if it doesn't say.</summary>
        static string PathOf(int index, Func<IntPtr, int, IntPtr, IntPtr, int> ask)
        {
            IntPtr answer = Marshal.AllocHGlobal(sizeof(int)), path = IntPtr.Zero;
            try
            {
                if (ask((IntPtr)index, AskPathSize, answer, IntPtr.Zero) != 0) return null;
                int size = Marshal.ReadInt32(answer);
                if (size <= sizeof(char)) return null;
                path = Marshal.AllocHGlobal(size);
                return ask((IntPtr)index, AskPath, path, (IntPtr)size) != 0 ? null : Marshal.PtrToStringUni(path, size / sizeof(char)).TrimEnd('\0');
            }
            finally
            {
                Marshal.FreeHGlobal(answer);
                Marshal.FreeHGlobal(path);
            }
        }

        [StructLayout(LayoutKind.Sequential)]
        struct Header
        {
            public IntPtr Data;
            public int Size, Received;
            public IntPtr User;
            public int Flags;
            public IntPtr Next, Reserved;
            public int Offset;
            [MarshalAs(UnmanagedType.ByValArray, SizeConst = 8)] public IntPtr[] Reserved2;
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct InputInfo
        {
            public short Maker, Product;
            public int Version;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string Name;
            public int Support;
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct OutputInfo
        {
            public short Maker, Product;
            public int Version;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string Name;
            public short Technology, Voices, Notes, Channels;
            public int Support;
        }

        [DllImport("winmm.dll")] static extern int midiInGetNumDevs();
        [DllImport("winmm.dll")] static extern int midiOutGetNumDevs();
        [DllImport("winmm.dll", CharSet = CharSet.Unicode)] static extern int midiInGetDevCaps(IntPtr index, out InputInfo info, int size);
        [DllImport("winmm.dll", CharSet = CharSet.Unicode)] static extern int midiOutGetDevCaps(IntPtr index, out OutputInfo info, int size);
        [DllImport("winmm.dll")] static extern int midiInMessage(IntPtr port, int message, IntPtr first, IntPtr second);
        [DllImport("winmm.dll")] static extern int midiOutMessage(IntPtr port, int message, IntPtr first, IntPtr second);
        [DllImport("winmm.dll")] static extern int midiInOpen(out IntPtr port, int index, IntPtr call, IntPtr context, int flags);
        [DllImport("winmm.dll")] static extern int midiOutOpen(out IntPtr port, int index, IntPtr call, IntPtr context, int flags);
        [DllImport("winmm.dll")] static extern int midiInPrepareHeader(IntPtr port, IntPtr header, int size);
        [DllImport("winmm.dll")] static extern int midiInUnprepareHeader(IntPtr port, IntPtr header, int size);
        [DllImport("winmm.dll")] static extern int midiInAddBuffer(IntPtr port, IntPtr header, int size);
        [DllImport("winmm.dll")] static extern int midiInStart(IntPtr port);
        [DllImport("winmm.dll")] static extern int midiInReset(IntPtr port);
        [DllImport("winmm.dll")] static extern int midiInClose(IntPtr port);
        [DllImport("winmm.dll")] static extern int midiOutPrepareHeader(IntPtr port, IntPtr header, int size);
        [DllImport("winmm.dll")] static extern int midiOutUnprepareHeader(IntPtr port, IntPtr header, int size);
        [DllImport("winmm.dll")] static extern int midiOutLongMsg(IntPtr port, IntPtr header, int size);
        [DllImport("winmm.dll")] static extern int midiOutReset(IntPtr port);
        [DllImport("winmm.dll")] static extern int midiOutClose(IntPtr port);
    }
}
