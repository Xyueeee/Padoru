using System;
using System.IO;
using System.Security.Cryptography;

namespace Padoru
{
    static class DriverInstallerTests
    {
        public static void Run(Action<string, object, object> check)
        {
            string path;
            using (var installer = new DriverInstaller())
            {
                path = installer.Path;
                check("unpacked installer is the verified one", DriverInstaller.Sha256, File.Exists(path) ? Hash(path) : "missing");
                check("nothing can change it before it runs", true, IsLocked(path));
            }
            check("it's deleted afterwards", false, Directory.Exists(System.IO.Path.GetDirectoryName(path)));
            check("licence is included", true, DriverInstaller.Licence.Contains("Nefarius Software Solutions"));
        }

        static string Hash(string path)
        {
            using (var sha = SHA256.Create())
            using (var file = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read))
                return BitConverter.ToString(sha.ComputeHash(file)).Replace("-", "").ToLowerInvariant();
        }

        static bool IsLocked(string path)
        {
            try
            {
                using (new FileStream(path, FileMode.Open, FileAccess.Write, FileShare.ReadWrite)) return false;
            }
            catch (IOException)
            {
                try
                {
                    File.Delete(path);
                    return false;
                }
                catch (IOException)
                {
                    return true;
                }
            }
        }
    }
}
