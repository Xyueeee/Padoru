using System.Reflection;
using System.Runtime.InteropServices;
using System.Runtime.Versioning;

[assembly: AssemblyTitle("Padoru")]
[assembly: AssemblyProduct("Padoru")]
[assembly: AssemblyVersion("1.3.0.0")]
[assembly: AssemblyFileVersion("1.3.0.0")]
[assembly: AssemblyInformationalVersion("1.3")]

// Without this, Windows treats it like an old app, and it would be blurry on a second screen with another scaling.
[assembly: TargetFramework(".NETFramework,Version=v4.8")]

// Otherwise it would look for them next to this app first, which runs as administrator, often from a folder like Downloads.
[assembly: DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
