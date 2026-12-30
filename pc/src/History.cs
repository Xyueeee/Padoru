using System;
using System.Collections.Generic;

namespace Padoru
{
    /// <summary>The pages that the user went through, to go back and forward like in a browser.</summary>
    sealed class History<T> where T : class
    {
        const int Max = 50;

        readonly List<T> all = new List<T>();
        readonly Func<T, T, bool> isSame;
        int now = -1;

        public History(Func<T, T, bool> isSame)
        {
            this.isSame = isSame;
        }

        /// <summary>The user opened this one. What was ahead is gone then.</summary>
        public void Visit(T page)
        {
            if (now >= 0 && isSame(all[now], page)) return;
            all.RemoveRange(now + 1, all.Count - now - 1);
            all.Add(page);
            if (all.Count > Max) all.RemoveAt(0);
            now = all.Count - 1;
        }

        /// <summary>Returns the page to show, or null if there's none in that direction.</summary>
        /// <param name="by">-1 for back, 1 for forward.</param>
        /// <param name="isThere">Whether a page still exists. Others are skipped.</param>
        public T Move(int by, Func<T, bool> isThere)
        {
            for (int next = now + by; next >= 0 && next < all.Count; next += by)
            {
                if (!isThere(all[next]) || isSame(all[next], all[now])) continue;
                now = next;
                return all[now];
            }
            return null;
        }
    }
}
