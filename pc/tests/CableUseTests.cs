using System;

namespace Padoru
{
    static class CableUseTests
    {
        const ConnectionMode Automatic = ConnectionMode.Automatic, WinUsb = ConnectionMode.WinUsb;

        public static void Run(Action<string, object, object> check)
        {
            long now = 0;
            Func<CableUse> start = () => new CableUse(() => now);
            CableUse use = start();
            check("a phone that was just plugged in gets time to open the app", false, use.IsOver("a", Automatic, false, false));
            now += CableUse.WaitMs - 1;
            check("almost over", false, use.IsOver("a", Automatic, false, false));
            use.Reached("a");
            now += CableUse.WaitMs - 1;
            check("the app was there meanwhile", false, use.IsOver("a", Automatic, false, false));
            now += 1;
            check("its app is closed, so Windows gets the phone back", true, use.IsOver("a", Automatic, false, false));
            check("but not while its app is open and connected another way", false, use.IsOver("a", Automatic, false, true));
            check("nor if the user chose the cable", false, use.IsOver("a", WinUsb, false, false));

            use.Rest("a");
            check("then it's left alone", false, use.MayInvite("a", Automatic, false));
            check("if it's still taken, it goes back again", true, use.IsOver("a", Automatic, false, false));
            check("others aren't", true, use.MayInvite("b", Automatic, false));
            check("unless the user chooses the cable", true, use.MayInvite("a", WinUsb, false));
            use.Rest("a");
            check("or its app opens", true, use.MayInvite("a", Automatic, true));

            check("when automatic, MIDI is fine as it is", false, CableUse.MayTakeMidi(Automatic, false));
            check("but not for a phone that's being added for WinUSB", true, CableUse.MayTakeMidi(Automatic, true));
            check("a phone that's set to WinUSB doesn't stay in MIDI", true, CableUse.MayTakeMidi(ConnectionMode.WinUsb, false));
            check("one that's set to MIDI does, also while adding it", false, CableUse.MayTakeMidi(ConnectionMode.Midi, true));
            check("which lasts", true, use.MayInvite("a", Automatic, false));
            check("and it gets the full time again", false, use.IsOver("a", Automatic, false, false));

            use.Rest("a");
            use.Present(new[] { "a" });
            now += 1000;
            use.Present(new string[0]);
            now += CableUse.GoneMs - 1001;
            use.Present(new[] { "a" });
            check("letting go of it looks like a short replug, which doesn't count", false, use.MayInvite("a", Automatic, false));
            now += CableUse.GoneMs;
            use.Present(new string[0]);
            check("a real one does", true, use.MayInvite("a", Automatic, false));

            use.Rest("a");
            use.LookAgain();
            check("so does adding a phone here, as it can be one that stayed plugged in", true, use.MayInvite("a", Automatic, false));
            check("and it gets the full time", false, use.IsOver("a", Automatic, false, false));

            use = start();
            Func<string, bool> isUnknown = serial => serial != "known";
            use.Rest("a");
            use.Rest("known");
            use.Meet(new string[0], isUnknown);
            check("nobody came, so it's left alone", false, use.MayInvite("a", Automatic, false));
            use.Meet(new[] { "phone" }, isUnknown);
            check("a phone whose cable isn't known came, so it may be this one", true, use.MayInvite("a", Automatic, false));
            check("but not one that's known to be another", false, use.MayInvite("known", Automatic, false));
            use.Rest("a");
            use.Meet(new[] { "phone" }, isUnknown);
            check("it wasn't, and it's only tried once", false, use.MayInvite("a", Automatic, false));
            use.Meet(new[] { "phone", "other" }, isUnknown);
            check("the next one may be it", true, use.MayInvite("a", Automatic, false));
            use.Rest("a");
            use.Meet(new string[0], isUnknown);
            use.Meet(new[] { "phone" }, isUnknown);
            check("or the first one, once it comes back", true, use.MayInvite("a", Automatic, false));

            use = start();
            check("a phone that's wireless now goes back at once", true, use.IsOver("a", ConnectionMode.WiFi, false, true));
            check("with Bluetooth too", true, use.IsOver("a", ConnectionMode.Plain, false, false));
            check("but not while it still plays through it, until the new connection is steady", false, use.IsOver("a", ConnectionMode.WiFi, false, true, true));
            check("but only once it knows", false, use.IsOver("a", ConnectionMode.WiFi, true, true));
            check("MIDI and tethering are set up by the user", "False False", use.IsOver("a", ConnectionMode.Midi, false, false) + " " + use.IsOver("a", ConnectionMode.Tethering, false, false));
        }
    }
}
