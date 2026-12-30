using System;
using System.Collections.Generic;
using System.Linq;

namespace Padoru
{
    static class MidiPortTests
    {
        const string S24 = @"\\?\usb#vid_04e8&pid_686c&mi_01#7&1&0&0001#{6994ad04-93ef-11d0-a3cc-00a0c9223196}\global";
        const string Oppo = @"\\?\usb#vid_18d1&pid_4ee8&mi_00#7&2&0&0000#{6994ad04-93ef-11d0-a3cc-00a0c9223196}\global";

        static MidiPort.End At(int index, string name, string path) { return new MidiPort.End { Index = index, Name = name, Path = path }; }

        static string Phones(MidiPort.End[] inputs, MidiPort.End[] outputs)
        {
            return string.Join(", ", MidiPort.Match(inputs, outputs).Select(p => p.Input + ">" + p.Output));
        }

        public static void Run(Action<string, object, object> check)
        {
            check("one phone, next to other things", "1>2", Phones(
                new[] { At(0, "Piano", "x"), At(1, "MIDI function", S24) },
                new[] { At(0, "Microsoft GS Wavetable Synth", ""), At(1, "Piano", "x"), At(2, "MIDI function", S24) }));
            check("two phones, listed in another order", "0>2, 1>1", Phones(
                new[] { At(0, "MIDI function", S24), At(1, "2 - MIDI function", Oppo) },
                new[] { At(1, "2 - MIDI function", Oppo), At(2, "MIDI function", S24) }));
            check("one that's only half there waits", "1>1", Phones(
                new[] { At(0, "MIDI function", S24), At(1, "MIDI function", Oppo) }, new[] { At(1, "MIDI function", Oppo) }));
            check("a single one works even if Windows doesn't say which it is", "0>1", Phones(
                new[] { At(0, "MIDI function", null) }, new[] { At(1, "MIDI function", null) }));
            check("but two of those would get mixed up", "", Phones(
                new[] { At(0, "MIDI function", null), At(1, "MIDI function", null) }, new[] { At(0, "MIDI function", null), At(1, "MIDI function", null) }));
            check("no phone", "", Phones(new MidiPort.End[0], new MidiPort.End[0]));
            List<MidiPort.Phone> both = MidiPort.Match(new[] { At(0, "MIDI function", S24), At(1, "MIDI function", Oppo) }, new[] { At(0, "MIDI function", S24), At(1, "MIDI function", Oppo) });
            check("each has its own id", 2, both.Select(p => p.Id).Distinct().Count());
            check("which says that it's MIDI", true, both.All(p => p.Id.StartsWith(Wired.MidiPrefix) && ModeSync.Allows(ConnectionMode.Midi, p.Id)));
            check("and has no spaces, as it may be saved", false, both.Any(p => p.Id.Contains(" ")));
        }
    }
}
