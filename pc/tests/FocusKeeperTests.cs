using System;

namespace Padoru
{
    static class FocusKeeperTests
    {
        static readonly IntPtr Game = new IntPtr(1), Other = new IntPtr(2), Hidden = new IntPtr(3), Nothing = IntPtr.Zero;

        public static void Run(Action<string, object, object> check)
        {
            long now = 100000;
            Func<FocusKeeper> inGame = () =>
            {
                var keeper = new FocusKeeper(() => now);
                keeper.Front(Game, "UnityWndClass", false);
                return keeper;
            };

            FocusKeeper focus = inGame();
            focus.Plugged();
            now += 400;
            focus.Front(Hidden, FocusKeeper.Taker, false);
            check("a phone that takes the focus gives it back", Game, focus.Due());
            check("only once", Nothing, focus.Due());
            focus.Front(Game, "UnityWndClass", false);
            focus.Front(Hidden, FocusKeeper.Taker, false);
            check("and without fighting over it", Nothing, focus.Due());
            focus.Plugged();
            check("but again for the next phone", Game, focus.Due());

            focus = inGame();
            focus.Front(Hidden, FocusKeeper.Taker, false);
            check("not without a phone", Nothing, focus.Due());
            now += FocusKeeper.BeforeMs;
            focus.Plugged();
            check("unless it's only noticed a bit later", Game, focus.Due());

            focus = inGame();
            focus.Front(Hidden, FocusKeeper.Taker, false);
            now += FocusKeeper.BeforeMs + 1;
            focus.Plugged();
            check("not if it was in front long before", Nothing, focus.Due());

            focus = inGame();
            focus.Plugged();
            now += FocusKeeper.AfterMs + 1;
            focus.Front(Hidden, FocusKeeper.Taker, false);
            check("nor long after", Nothing, focus.Due());

            focus = inGame();
            focus.Plugged();
            focus.Front(Other, "CabinetWClass", false);
            check("other windows may take it", Nothing, focus.Due());
            focus.Front(Hidden, FocusKeeper.Taker, false);
            check("and then get it back", Other, focus.Due());

            focus = inGame();
            focus.Plugged();
            focus.Front(Hidden, FocusKeeper.Taker, true);
            check("not if the user is switching windows", Nothing, focus.Due());

            focus = inGame();
            focus.Front(Hidden, FocusKeeper.Taker, false);
            focus.Front(Other, "Notepad", false);
            focus.Plugged();
            check("not if the user moved on", Nothing, focus.Due());

            focus = new FocusKeeper(() => now);
            focus.Plugged();
            focus.Front(Hidden, FocusKeeper.Taker, false);
            check("not if there was nothing before", Nothing, focus.Due());

            check("nothing plugged in is no phone", false, UsbSetup.IsPhone(null));
            check("nor is an unknown device", false, UsbSetup.IsPhone(@"\\?\USB#VID_0000&PID_0000#none#{a5dcbf10-6530-11d2-901f-00c04fb951ed}"));
        }
    }
}
