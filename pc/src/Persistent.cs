using System;

namespace Padoru
{
    /// <summary>Keeps something going that can fail, so that its problem stays its own.</summary>
    static class Persistent
    {
        const int FirstMs = 1000, MaxMs = 30000, WellMs = 60000, StepMs = 100;

        /// <summary>Runs this again whenever it fails, waiting longer each time. Returns once it ends by itself, or on closing.</summary>
        /// <param name="onFail">Called with the wait before the next try.</param>
        /// <param name="clock">Milliseconds since any fixed point.</param>
        public static void Run(Action work, Func<bool> isStopping, Action<Exception, int> onFail, Func<long> clock, Action<int> sleep)
        {
            int wait = FirstMs;
            while (!isStopping())
            {
                long started = clock();
                try
                {
                    work();
                    return;
                }
                catch (Exception e)
                {
                    if (isStopping()) return;
                    if (clock() - started >= WellMs) wait = FirstMs;
                    onFail(e, wait);
                }
                for (int waited = 0; waited < wait && !isStopping(); waited += StepMs) sleep(StepMs);
                wait = Math.Min(2 * wait, MaxMs);
            }
        }
    }
}
