using System;
using System.ComponentModel;
using System.Diagnostics;
using System.Security.Principal;

namespace Padoru
{
    /// <summary>Administrator rights. Only setting up and turning off USB needs them.</summary>
    static class Admin
    {
        const int UserSaidNo = 1223;

        public static bool IsAdmin
        {
            get
            {
                using (WindowsIdentity user = WindowsIdentity.GetCurrent())
                    return new WindowsPrincipal(user).IsInRole(WindowsBuiltInRole.Administrator);
            }
        }

        /// <summary>Starts this app again as administrator. Returns null if the user turned down the prompt, or Windows doesn't allow it.</summary>
        public static Process Start(string arguments)
        {
            try
            {
                return Process.Start(new ProcessStartInfo(typeof(Admin).Assembly.Location, arguments) { UseShellExecute = true, Verb = "runas" });
            }
            catch (Win32Exception e)
            {
                if (e.NativeErrorCode != UserSaidNo) Log.Write("Couldn't get administrator rights: " + e.Message);
                return null;
            }
        }
    }
}
