using System;

namespace Padoru
{
    static class AdoptionsTests
    {
        public static void Run(Action<string, object, object> check)
        {
            long now = 0;
            var changes = new Adoptions(() => now);
            Func<string> take = () =>
            {
                string id;
                ConnectionMode before;
                return changes.Take(out id, out before) ? id + " " + before : "none";
            };
            check("nothing to follow", "none", take());
            changes.Add("a", ConnectionMode.WiFi);
            check("waits, as another change may follow", "none", take());
            now += Adoptions.SettleMs - 1;
            changes.Add("a", ConnectionMode.Midi);
            now += Adoptions.SettleMs - 1;
            check("which starts the wait over", "none", take());
            now += 1;
            check("then knows what it was before all of them", "a WiFi", take());
            check("once", "none", take());

            changes.Add("a", ConnectionMode.WiFi);
            now += Adoptions.SettleMs / 2;
            changes.Add("b", ConnectionMode.Midi);
            now += Adoptions.SettleMs / 2;
            check("phones don't wait for each other", "a WiFi", take());
            now += Adoptions.SettleMs;
            check("nor get lost", "b Midi", take());

            changes.Add("a", ConnectionMode.WiFi);
            changes.Add("b", ConnectionMode.WiFi);
            changes.Drop("a");
            now += Adoptions.SettleMs;
            check("a choice made here replaces what the phone changed", "b WiFi", take() + (take() == "none" ? "" : " and more"));
        }
    }
}
