using System;

namespace Padoru
{
    static class LinkLogTests
    {
        public static void Run(Action<string, object, object> check)
        {
            long now = 0;
            string said = "";
            var log = new LinkLog(() => now, (text, phone) => said += phone + " " + text + "|");
            log.Heard("a", "S24+", true, true);
            check("says when input starts", "S24+ Wi-Fi: input arrives.|", said);
            said = "";
            for (int i = 0; i < 10; i++)
            {
                now += i == 5 ? 90 : 10;
                log.Heard("a", "S24+", true, true);
            }
            check("nothing while it goes on", "", said);
            log.Heard("a", "S24+", true, false);
            check("says once that another one took over", "S24+ Wi-Fi: not used any more, as the chosen connection works.|", said);
            log.Heard("a", "S24+", true, false);
            log.Heard("a", "S24+", true, true);
            said = "";
            now += 125000;
            log.Heard("a", "S24+", false, false);
            check("sums it up at the end", "S24+ Wi-Fi: ended after 2 min 5 s. 14 reports, longest gap 90 ms.|", said);
            said = "";
            log.Heard("a", "S24+", false, false);
            check("only once", "", said);
            log.Heard("usb:1", null, true, false);
            check("one that isn't wanted", " Cable (WinUSB): input arrives, but another connection is chosen.|", said);
            said = "";
            for (int i = 0; i < 5; i++) // A phone that's a controller by itself only says something now and then.
            {
                log.Heard("usb:1", null, false, false);
                log.Heard("usb:1", null, true, false);
            }
            check("said once, however often it comes and goes", "", said);
            log.Heard("usb:1", null, true, true);
            check("until it's wanted", " Cable (WinUSB): used again.|", said);
            said = "";
            log.Heard("usb:1", null, false, false);
            log.Heard("usb:1", null, true, false);
            check("then it's news again", " Cable (WinUSB): ended after 0 s. 2 reports, longest gap 0 ms.| Cable (WinUSB): input arrives, but another connection is chosen.|", said);
        }
    }
}
