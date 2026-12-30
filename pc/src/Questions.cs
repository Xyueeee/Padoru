using System.Collections.Generic;

namespace Padoru
{
    /// <summary>Phones that want to pair. The user is asked about one at a time, in the order they came. Only for one thread.</summary>
    sealed class Questions
    {
        public sealed class Question
        {
            public string Id, Name, Code;
        }

        readonly List<Question> waiting = new List<Question>();

        /// <summary>The one that the user sees, or null.</summary>
        public Question Open { get; private set; }

        public void Add(string id, string name, string code)
        {
            waiting.RemoveAll(q => q.Id == id); // Its code doesn't count any more.
            waiting.Add(new Question { Id = id, Name = name, Code = code });
        }

        /// <summary>Returns the question to ask now, or null if there's none or one is still open.</summary>
        public Question Next()
        {
            if (Open != null || waiting.Count == 0) return null;
            Open = waiting[0];
            waiting.RemoveAt(0);
            return Open;
        }

        /// <summary>The phone is gone or starts over. Returns whether the user is just being asked about it.</summary>
        public bool Remove(string id)
        {
            waiting.RemoveAll(q => q.Id == id);
            return Open != null && Open.Id == id;
        }

        public void Done()
        {
            Open = null;
        }
    }
}
