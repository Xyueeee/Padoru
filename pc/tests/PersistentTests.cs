using System;
using System.Collections.Generic;

namespace Padoru
{
    static class PersistentTests
    {
        public static void Run(Action<string, object, object> check)
        {
            long now = 0;
            int runs = 0;
            var waits = new List<int>();
            Persistent.Run(() =>
            {
                if (++runs <= 7) throw new InvalidOperationException("broken");
            }, () => false, (e, ms) => waits.Add(ms), () => now, ms => now += ms);
            check("what fails runs again until it ends by itself", 8, runs);
            check("waiting longer each time, up to a limit", "1000 2000 4000 8000 16000 30000 30000", string.Join(" ", waits));

            runs = 0;
            waits.Clear();
            Persistent.Run(() =>
            {
                now += ++runs == 3 ? 60000 : 0;
                if (runs <= 4) throw new InvalidOperationException("broken");
            }, () => false, (e, ms) => waits.Add(ms), () => now, ms => now += ms);
            check("after running well for a while, it starts with a short wait again", "1000 2000 1000 2000", string.Join(" ", waits));

            bool isStopping = false;
            runs = 0;
            long before = now;
            Persistent.Run(() =>
            {
                runs++;
                throw new InvalidOperationException("broken");
            }, () => isStopping, delegate { }, () => now, ms =>
            {
                now += ms;
                isStopping = now - before >= 300;
            });
            check("closing doesn't wait for the next try", "1 True", runs + " " + (now - before <= 400));

            string failed = "";
            isStopping = false;
            Persistent.Run(() =>
            {
                isStopping = true;
                throw new InvalidOperationException("broken");
            }, () => isStopping, (e, ms) => failed = e.Message, () => now, delegate { });
            check("what breaks by closing isn't a failure", "", failed);
        }
    }
}
