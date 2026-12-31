using System;
using System.IO;
using System.Linq;
using System.Net;

namespace Padoru
{
    static class NetworkBookTests
    {
        public static void Run(Action<string, object, object> check)
        {
            NetworkFacts home = Of("Home", "11"), cafe = Of("Cafe", "22");
            string path = Path.Combine(Path.GetTempPath(), "Padoru-" + Guid.NewGuid() + ".dat");
            try
            {
                var book = new NetworkBook(path);
                check("a new network is asked about", Trust.New, book.TrustOf(home));
                book.Answer(home, true);
                book.Answer(cafe, false);
                check("the user's own", Trust.Yes, book.TrustOf(home));
                check("a refused one", Trust.No, book.TrustOf(cafe));
                check("a third one at the same time", Trust.New, book.TrustOf(Of("Other", "33")));
                book = new NetworkBook(path);
                check("answers are kept", "Yes No", book.TrustOf(home) + " " + book.TrustOf(cafe));
                int changes = book.Changes;
                book.Answer(cafe, true);
                check("an answer can be changed", Trust.Yes, book.TrustOf(cafe));
                check("which is noticed", true, book.Changes != changes);

                check("the list for the settings, newest first", "Cafe:True Home:True", Listed(book));
                book.Forget("22");
                check("a removed one is asked about again", Trust.New, book.TrustOf(cafe));
                check("and is no longer in the list", "Home:True", Listed(new NetworkBook(path)));
                changes = book.Changes;
                book.Forget("22");
                check("removing it twice changes nothing", changes, book.Changes);
                book.Answer(cafe, false);
                cafe.Name = "New name";
                book.Seen(new[] { home, cafe });
                check("a new name in Windows is taken over", "New name:False Home:True", Listed(new NetworkBook(path)));
                cafe.Name = null;
                changes = book.Changes;
                book.Seen(new[] { home, cafe, Of("Other", "33") });
                check("no name doesn't delete it, and others aren't added", "New name:False Home:True", Listed(book));
                check("which isn't a new answer", changes, book.Changes);
                cafe.Name = "Cafe";

                check("the phone's own network over the cable", Trust.Own, book.TrustOf(new NetworkFacts { IsCable = true, HasGateway = true, HasAddress = true, Id = "99" }));
                check("a refusal doesn't matter there", Trust.Own, new Func<Trust>(() => { book.Answer(Of("Cable", "99"), false); return book.TrustOf(new NetworkFacts { IsCable = true, Id = "99", HasAddress = true }); })());
                check("one that this PC makes itself, or that leads nowhere", Trust.Own, book.TrustOf(new NetworkFacts { HasAddress = true }));
                check("a VPN", Trust.Unsure, book.TrustOf(new NetworkFacts { IsVpn = true, HasGateway = true, HasAddress = true, Id = "11" }));
                check("still getting an address", Trust.Unsure, book.TrustOf(new NetworkFacts { Id = "11" }));
                check("Windows doesn't know it yet", Trust.Unsure, book.TrustOf(new NetworkFacts { HasAddress = true, HasGateway = true }));
                check("only these may be used", "Own Yes", string.Join(" ", Enum.GetValues(typeof(Trust)).Cast<Trust>().Where(NetworkBook.MayTalk)));

                File.WriteAllLines(path, new[] { "yes", "", "maybe 11", "no 22" });
                book = new NetworkBook(path);
                check("damaged answers count as not given", "New No", book.TrustOf(home) + " " + book.TrustOf(cafe));
                for (int i = 0; i < NetworkBook.Max; i++) book.Answer(Of("Net\n" + i, "n" + i), true);
                check("a name can't break the file", NetworkBook.Max, new NetworkBook(path).Known.Length);
                check("the oldest is forgotten", Trust.New, book.TrustOf(cafe));
                check("it doesn't grow forever", NetworkBook.Max, File.ReadAllLines(path).Length);
            }
            finally
            {
                File.Delete(path);
            }

            home.Adapter = "a";
            home.Addresses = new[] { Tuple.Create(IPAddress.Parse("192.168.0.5"), IPAddress.Parse("255.255.255.0")) };
            cafe.Adapter = "b";
            cafe.Addresses = new[] { Tuple.Create(IPAddress.Parse("10.1.2.3"), IPAddress.Parse("255.255.0.0")) };
            var known = new NetworkBook();
            known.Answer(home, true);
            var both = new[] { home, cafe };
            check("a phone on an allowed network", true, known.MayTalk(both, IPAddress.Parse("192.168.0.77")));
            check("its broadcast", true, known.MayTalk(both, IPAddress.Parse("192.168.0.255")));
            check("a phone on a new one", false, known.MayTalk(both, IPAddress.Parse("10.1.9.9")));
            check("an address from nowhere", false, known.MayTalk(both, IPAddress.Parse("172.16.0.1")));
            known = new NetworkBook();
            check("asks about a new network", home, known.ToAsk(both, false));
            known.Answer(home, false);
            check("then about the next", cafe, known.ToAsk(both, false));
            known.Answer(cafe, false);
            check("only once", null, known.ToAsk(both, false));
            check("unless the user wants Wi-Fi", home, known.ToAsk(both, true));
            known.Answer(cafe, true);
            check("and no other network has it", null, known.ToAsk(both, true));
            check("the cable needs no question", null, known.ToAsk(new[] { new NetworkFacts { IsCable = true, HasAddress = true, Id = "44" } }, true));
            check("no networks at all", false, known.MayTalk(new NetworkFacts[0], IPAddress.Parse("192.168.0.77")));
        }

        static string Listed(NetworkBook book) { return string.Join(" ", book.Known.Select(n => n.Name + ":" + n.IsAllowed)); }

        static NetworkFacts Of(string name, string id) { return new NetworkFacts { Name = name, Id = id, HasAddress = true, HasGateway = true }; }
    }
}
