using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Security.Cryptography;

namespace Padoru
{
    /// <summary>
    /// The official ViGEmBus installer, bundled inside this app. It's unpacked to a temporary folder and kept locked, so
    /// nothing can swap it before it runs as administrator.
    /// </summary>
    sealed class DriverInstaller : IDisposable
    {
        /// <summary>Of ViGEmBus 1.22.0, the final release. The build checks this before bundling it.</summary>
        public const string Sha256 = "89220a7865076b342892f98865f3499fb7c4cfd673159e89d352c360fd014c6a";

        const int UserSaidNo = 1223;

        readonly string folder = System.IO.Path.Combine(System.IO.Path.GetTempPath(), "Padoru-" + Guid.NewGuid());
        readonly FileStream fileLock;

        public string Path { get; private set; }

        public static string Licence
        {
            get
            {
                using (var reader = new StreamReader(Bundled("ViGEmBus.txt"))) return reader.ReadToEnd();
            }
        }

        public DriverInstaller()
        {
            Directory.CreateDirectory(folder);
            Path = System.IO.Path.Combine(folder, "ViGEmBus Setup.exe");
            using (Stream bundled = Bundled("ViGEmBus.exe"))
            using (var file = new FileStream(Path, FileMode.CreateNew))
                bundled.CopyTo(file);

            // Others can read it from here on, but not write or delete. Checked after locking, in case it was swapped before.
            fileLock = new FileStream(Path, FileMode.Open, FileAccess.Read, FileShare.Read);
            using (var sha = SHA256.Create())
            {
                string actual = BitConverter.ToString(sha.ComputeHash(fileLock)).Replace("-", "").ToLowerInvariant();
                if (actual == Sha256) return;
            }
            Dispose();
            throw new InvalidDataException("The driver installer was changed by something else, so it wasn't run.");
        }

        /// <summary>Shows the installer and waits for it. Returns false if the user turned down the admin prompt.</summary>
        public bool Run()
        {
            try
            {
                using (Process setup = Process.Start(new ProcessStartInfo(Path) { UseShellExecute = true, Verb = "runas" }))
                    if (setup != null) setup.WaitForExit();
                return true;
            }
            catch (Win32Exception e)
            {
                if (e.NativeErrorCode == UserSaidNo) return false;
                throw;
            }
        }

        public void Dispose()
        {
            fileLock.Dispose();
            try
            {
                Directory.Delete(folder, true);
            }
            catch (IOException) { } // Only a leftover temporary file.
            catch (UnauthorizedAccessException) { }
        }

        static Stream Bundled(string name)
        {
            return typeof(DriverInstaller).Assembly.GetManifestResourceStream(name);
        }
    }

    sealed class DriverMissingException : Exception
    {
        public DriverMissingException() : base("The ViGEmBus driver isn't installed on this PC.") { }
    }
}
