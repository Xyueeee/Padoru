using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using Microsoft.Win32;
using Microsoft.Win32.SafeHandles;

namespace Padoru
{
    /// <summary>
    /// Lets this app talk to a phone over USB. Windows gives phones to its file transfer driver, so this switches one phone
    /// to WinUSB, which is also part of Windows. Nothing gets installed, but the phone's files can't be opened on this PC
    /// until it's switched back.
    ///
    /// Windows remembers the choice for each phone. It needs an administrator, so without those rights this starts the app
    /// again to ask for them. With them it never does: other programs can change the file it would start.
    /// </summary>
    static class UsbSetup
    {
        public enum Result { Done, Failed, NotSupported, Refused }

        public sealed class Phone
        {
            public string Id, Name;

            /// <summary>Its serial number, or empty if it has none.</summary>
            public string Serial;

            public bool IsMidi;
        }

        static readonly object gate = new object(); // Changing two phones at once could mix them up.

        /// <summary>Marks the devices that this app switched, and finds them.</summary>
        public static readonly Guid Interface = new Guid("6D1E3B52-7C0A-4E43-9B57-2B8A6C1F4D10");

        /// <summary>How Android's debugging connection introduces itself to Windows.</summary>
        static readonly Guid Debugging = new Guid("F72FE0D4-CBCB-407D-8814-9ED673D0DD6B");

        const string OnCommand = "usb-on", OffCommand = "usb-off", LeaveCommand = "usb-leave", InterfaceValue = "DeviceInterfaceGUIDs";
        const int AppearMs = 15000, SettleMs = 60000, OpenMs = 5000, LeaveMs = 1500, MaxTries = 9, StepMs = 250, DetailsMs = 30000;

        static readonly Stopwatch clock = Stopwatch.StartNew();
        static readonly ConcurrentDictionary<string, Device> details = new ConcurrentDictionary<string, Device>(); // By id, see All.
        static readonly ConcurrentDictionary<string, string> serials = new ConcurrentDictionary<string, string>(); // By id. They never change.

        static readonly Guid UsbClass = new Guid("88BAE032-5A81-49F0-BC3D-A4FF138216D6");
        static readonly Guid MediaClass = new Guid("4D36E96C-E325-11CE-BFC1-08002BE10318"); // MIDI, among others.
        static readonly Guid NetworkClass = new Guid("4D36E972-E325-11CE-BFC1-08002BE10318");
        static readonly Guid PortableClass = new Guid("EEC5AD98-8080-425F-922A-DABF3DE3F69A");

        /// <summary>Connected phones that could be switched.</summary>
        public static List<Phone> Phones()
        {
            return All(true).Where(d => CanSwitch(d.Class, d.Name, d.Id, d.CompatibleIds) && !IsOurs(d.Id))
                .Select(Describe).ToList();
        }

        static Phone Describe(Device d)
        {
            bool isMidi = IsMidi(d.Class, d.Name);
            return new Phone { Id = d.Id, Serial = Serial(d.Id) ?? "", IsMidi = isMidi, Name = d.Name };
        }

        /// <summary>
        /// Serial numbers of the phones that share their network now. Many then show nothing else, so they can't be switched to
        /// WinUSB: Windows doesn't let go of a network card's driver without a restart.
        /// </summary>
        public static HashSet<string> TetheringPhones()
        {
            List<Device> networks = All(true).Where(d => d.Class == NetworkClass).ToList();
            if (networks.Count == 0) return new HashSet<string>();
            var phones = new HashSet<string>(All(false).Where(d => d.Class == PortableClass || UsbPhones.IsAccessory(d.Id))
                .Select(d => Serial(d.Id)).Where(s => s != null));
            return new HashSet<string>(networks.Where(d => IsTetheringPhone(d.Class, d.Name, Serial(d.Id), phones)).Select(d => Serial(d.Id)));
        }

        /// <summary>Whether this is a phone in a mode that can be switched to WinUSB, whether it is already or not.</summary>
        public static bool CanSwitch(Guid deviceClass, string name, string id, string[] compatibleIds)
        {
            // Accessory mode is another device with USB debugging off than with it on, and then has no driver at first.
            return deviceClass == PortableClass || IsMidi(deviceClass, name) || IsAccessoryData(id, compatibleIds);
        }

        /// <summary>Whether this is an Android phone in MIDI mode. Other sound devices have names of their own.</summary>
        public static bool IsMidi(Guid deviceClass, string name)
        {
            return deviceClass == MediaClass && name.EndsWith("MIDI function"); // Windows numbers them if there are more.
        }

        /// <summary>
        /// Whether this is a phone sharing its network. Other things do that too, so only if it was seen as a phone before.
        /// </summary>
        /// <param name="phones">Serial numbers of phones that were ever connected.</param>
        public static bool IsTetheringPhone(Guid deviceClass, string name, string serial, ICollection<string> phones)
        {
            return deviceClass == NetworkClass && Tethering.IsAdapter(name) && serial != null && phones.Contains(serial);
        }

        /// <summary>Connected phones that were switched before, but are now in another USB mode that wasn't.</summary>
        public static List<Phone> OtherModes()
        {
            List<Phone> found = Phones();
            if (found.Count == 0) return found;
            HashSet<string> known = Known();
            return found.Where(p => known.Contains(p.Serial)).ToList();
        }

        /// <summary>The serial numbers of the phones that the user switched, connected or not.</summary>
        static HashSet<string> Known()
        {
            return new HashSet<string>(All(false).Where(d => IsSwitched(d.Id)).Select(d => Serial(d.Id)).Where(s => s != null));
        }

        /// <summary>
        /// Whether this is a phone the user switched before, that now shows nothing but its debugging. Android does that when
        /// it only charges, and the phone can be asked to switch through it.
        /// </summary>
        /// <param name="connected">The serial numbers of everything that's connected, once for each part of a phone.</param>
        public static bool IsOnlyDebugging(string serial, ICollection<string> known, IEnumerable<string> connected)
        {
            return serial != null && known.Contains(serial) && connected.Count(s => s == serial) == 1;
        }

        /// <summary>Paths of the phones that <see cref="IsOnlyDebugging"/> is about.</summary>
        public static List<string> DebuggingOnly()
        {
            List<string> paths = Devices.Paths(Debugging).Where(p => !UsbPhones.IsAccessory(p)).ToList();
            if (paths.Count == 0) return paths;
            HashSet<string> known = Known();
            List<string> connected = All(true).Select(d => Serial(d.Id)).ToList();
            return paths.Where(p => IsOnlyDebugging(Serial(IdOf(p)), known, connected)).ToList();
        }

        /// <summary>Whether this is the path of a phone that was ever connected in file transfer mode or switched.</summary>
        public static bool IsPhone(string path)
        {
            if (path == null) return false;
            string serial = Serial(IdOf(path));
            return serial != null && All(false).Any(d => (d.Class == PortableClass || IsSwitched(d.Id)) && Serial(d.Id) == serial);
        }

        /// <summary>The serial number of the phone with this path, or empty if it has none.</summary>
        public static string SerialOf(string path)
        {
            return Serial(IdOf(path)) ?? "";
        }

        static readonly ConcurrentDictionary<string, string> names = new ConcurrentDictionary<string, string>(); // By serial number.

        /// <summary>
        /// What Windows calls the phone with this serial number, or null. It only knows while the phone shows its files, so not while
        /// WinUSB is used. This remembers it for then.
        /// </summary>
        public static string NameOf(string serial)
        {
            string name = All(false, true).Where(d => d.Class == PortableClass && d.Name != "" && Serial(d.Id) == serial).Select(d => d.Name).FirstOrDefault();
            if (name != null) names[serial] = name;
            else if (!names.TryGetValue(serial, out name)) name = All(false).Where(d => IsWhole(d.Id, serial)).Select(d => NameFrom(ProductOf(d.Id))).FirstOrDefault(n => n != null);
            return name;
        }

        /// <summary>What to call a phone in a question. In MIDI mode, all phones' drivers have the same name.</summary>
        /// <param name="saved">Its name in this app, or null.</param>
        /// <param name="windows">What <see cref="NameOf"/> says, or null.</param>
        public static string NameToShow(string saved, string windows, string driver, bool isMidi)
        {
            return saved != null && saved != DeviceBook.Unnamed ? saved : windows ?? (isMidi ? "Android phone" : driver);
        }

        /// <summary>Whether this is the phone itself, in any of its modes, and not a part of it.</summary>
        static bool IsWhole(string id, string serial)
        {
            return id.EndsWith("\\" + serial, StringComparison.OrdinalIgnoreCase);
        }

        /// <summary>A name to show from what a phone calls itself over USB, or null if that says nothing.</summary>
        public static string NameFrom(string product)
        {
            string name = product.Replace('_', ' ').Trim();
            return name == "" || new[] { "Android", "MTP", "ADB Interface", "MIDI" }.Contains(name, StringComparer.OrdinalIgnoreCase) ? null : name;
        }

        /// <summary>What a device calls itself over USB, whatever its driver is called. Empty if Windows doesn't know.</summary>
        static string ProductOf(string id)
        {
            IntPtr devices;
            DeviceInfo device;
            try
            {
                Open(id, out devices, out device);
            }
            catch (Win32Exception) { return ""; } // Just removed.
            try
            {
                PropertyKey key = Product;
                var buffer = new byte[512];
                int type, size;
                return SetupDiGetDeviceProperty(devices, ref device, ref key, out type, buffer, buffer.Length, out size, 0)
                    ? Encoding.Unicode.GetString(buffer, 0, size).TrimEnd('\0') : "";
            }
            finally { SetupDiDestroyDeviceInfoList(devices); }
        }

        /// <summary>Whether the user switched the phone with this serial number, connected or not.</summary>
        public static bool IsSetUp(string serial)
        {
            return Known().Contains(serial);
        }

        /// <summary>Whether any phone is switched, connected or not.</summary>
        public static bool IsOn { get { return All(false).Any(d => IsSwitched(d.Id)); } }

        /// <summary>Shows an admin prompt if needed, then waits. The user has to allow a phone's first connection on it.</summary>
        public static Result TurnOn(string id)
        {
            return RunAsAdmin(OnCommand, id);
        }

        /// <summary>Gives every phone back to Windows. Shows an admin prompt if needed, then waits.</summary>
        public static Result TurnOff()
        {
            return RunAsAdmin(OffCommand);
        }

        /// <summary>
        /// Makes way for MIDI and tethering: gets these phones out of accessory mode, and gives their MIDI mode back to
        /// Windows. Their other modes stay set up. Shows an admin prompt if needed, then waits.
        /// </summary>
        /// <param name="serials">Some of <see cref="MustLeave"/>.</param>
        public static Result Leave(ICollection<string> serials)
        {
            return RunAsAdmin(new[] { LeaveCommand }.Concat(serials).ToArray());
        }

        /// <summary>The serial numbers of the phones that <see cref="Leave"/> has something to do for. Empty for one that has none.</summary>
        public static List<string> MustLeave()
        {
            return SwitchedMidi().Concat(All(true).Select(d => d.Id).Where(UsbPhones.IsAccessory)).Select(id => Serial(id) ?? "").Distinct().ToList();
        }

        static List<string> SwitchedMidi()
        {
            return All(false).Where(d => IsMidiMode(d.CompatibleIds) && IsSwitched(d.Id)).Select(d => d.Id).ToList();
        }

        /// <summary>Whether this is a phone's MIDI mode, whichever driver it has now. Windows sees it as a sound device.</summary>
        public static bool IsMidiMode(string[] compatibleIds)
        {
            return compatibleIds.Any(c => c.StartsWith(@"USB\Class_01", StringComparison.OrdinalIgnoreCase));
        }

        /// <summary>Does the work if this app was started for it. Returns null if it wasn't.</summary>
        public static Result? Handle(string[] arguments)
        {
            if (arguments.Length == 0) return null;
            lock (gate)
            {
                if (arguments.Length == 2 && arguments[0] == OnCommand) return Switch(arguments[1]);
                if (arguments.Length == 1 && arguments[0] == OffCommand) return Restore(All(false).Select(d => d.Id).Where(IsSwitched).ToList(), null);
                if (arguments.Length > 1 && arguments[0] == LeaveCommand)
                {
                    var serials = new HashSet<string>(arguments.Skip(1));
                    return Restore(SwitchedMidi().Where(id => serials.Contains(Serial(id) ?? "")).ToList(), serials);
                }
            }
            return null;
        }

        /// <summary>
        /// The part of a phone in accessory mode that carries the data, rather than the phone as a whole or its debugging.
        /// </summary>
        public static bool IsAccessoryData(string id, string[] compatibleIds)
        {
            return UsbPhones.IsAccessory(id) && !compatibleIds.Any(c => c == @"USB\COMPOSITE" || c.Contains("SubClass_42"));
        }

        /// <summary>
        /// Has the same effect as replugging a phone, which also gets it out of accessory mode. Returns false if this app
        /// isn't administrator.
        /// </summary>
        public static bool Restart(string path)
        {
            return Replug(IdOf(path));
        }

        /// <summary>
        /// Gives the phones in accessory mode back to Windows, so that their files can be opened. Only those that this app
        /// switched. Does nothing if it isn't administrator, as then only replugging helps.
        /// </summary>
        /// <returns>Whether there was nothing left to do.</returns>
        public static bool LetGo()
        {
            if (!Admin.IsAdmin) return true;
            List<Device> phones = Taken();
            foreach (Device phone in phones) Replug(phone.Id);
            return phones.Count == 0;
        }

        /// <summary>Whether <see cref="LetGo"/> has something to do.</summary>
        public static bool IsAnyTaken() { return Taken().Count > 0; }

        static List<Device> Taken() { return All(true).Where(d => IsAccessoryData(d.Id, d.CompatibleIds) && IsOurs(d.Id)).ToList(); }

        /// <summary>
        /// Has Windows choose its own driver again the next time each phone is plugged in. Earlier versions didn't, so that
        /// their files stayed out of reach even without this app.
        /// </summary>
        public static void HandBackLater()
        {
            if (!Admin.IsAdmin) return;
            foreach (Device phone in All(false).Where(d => !UsbPhones.IsAccessory(d.Id) && IsOurs(d.Id)).ToList()) HandBackLater(phone.Id);
        }

        static void HandBackLater(string id)
        {
            IntPtr devices;
            DeviceInfo device;
            Open(id, out devices, out device);
            try
            {
                int flags = Value(DeviceKey(id), "ConfigFlags") as int? ?? 0;
                Check(SetupDiSetDeviceRegistryProperty(devices, ref device, FlagsProperty, BitConverter.GetBytes(flags | Reinstall), sizeof(int)));
            }
            finally
            {
                SetupDiDestroyDeviceInfoList(devices);
            }
        }

        /// <summary>The serial numbers of everything on USB now, in any mode.</summary>
        public static HashSet<string> Connected()
        {
            return new HashSet<string>(All(true).Select(d => Serial(d.Id)).Where(s => s != null));
        }

        /// <summary>
        /// Turns the phone's USB port off and on, which works even while something else is using the phone. For 10 seconds
        /// after it went into accessory mode, Android stays in that anyway.
        /// </summary>
        static bool Replug(string id)
        {
            uint device, parent;
            if (CM_Locate_DevNode(out device, id, 0) != 0) return false; // Not connected.
            var text = new StringBuilder(200);
            Func<uint, string> idOf = d => CM_Get_Device_ID(d, text, text.Capacity, 0) == 0 ? text.ToString() : "";
            // With debugging on, or in some modes, this is only a part of the phone.
            if (id.Split('\\')[1].Split('&').Length > 2 && CM_Get_Parent(out device, device, 0) != 0) return false;
            if (CM_Get_Parent(out parent, device, 0) != 0) return false;
            var port = new[] { Value(DeviceKey(idOf(device)), "Address") as int? ?? 0, 0 };
            int done;
            using (var hub = Devices.Open(@"\\?\" + idOf(parent).Replace('\\', '#') + "#" + Hub.ToString("B"), Devices.Write, 0))
                if (!hub.IsInvalid && DeviceIoControl(hub, CyclePort, port, 8, port, 8, out done, IntPtr.Zero) && port[1] == 0) return true;
            Log.Write("USB: restarting the port failed (" + Marshal.GetLastWin32Error() + ", " + port[1] + ").");
            return false;
        }

        static string IdOf(string path)
        {
            return @"USB\" + path.Split('#')[1] + "\\" + path.Split('#')[2];
        }

        static Result RunAsAdmin(params string[] arguments)
        {
            if (Admin.IsAdmin) return Handle(arguments).Value;
            using (Process helper = Admin.Start(string.Join(" ", arguments.Select(a => "\"" + a + "\""))))
            {
                if (helper == null) return Result.Refused;
                helper.WaitForExit();
                return Enum.IsDefined(typeof(Result), helper.ExitCode) ? (Result)helper.ExitCode : Result.Failed;
            }
        }

        static Result Switch(string id)
        {
            var switched = new List<string>();
            Result result = Result.Failed;
            bool isKnown = false;
            try
            {
                isKnown = OtherModes().Any(p => p.Id == id);
                // Runs as administrator, so don't take anyone's word for what to switch.
                if (!isKnown && Phones().All(p => p.Id != id)) return result;
                switched.Add(id);
                CMP_WaitNoPendingInstallEvents(SettleMs); // Windows may still be giving it a driver.
                UseWinUsb(id);
                if (!UsbPhones.IsAccessory(id)) HandBackLater(id); // This only lasts until the phone switches or is unplugged.
                if (!UsbPhones.IsAccessory(id))
                {
                    SkipQuestion(id);
                    List<string> others = Accessories();
                    if (!Invite(id)) return result = Result.NotSupported;
                    string accessory = WaitForAccessory(others, Serial(id));
                    if (accessory == null) return result;
                    if (!IsOurs(accessory))
                    {
                        switched.Add(accessory);
                        UseWinUsb(accessory);
                    }
                }
                return result = Result.Done;
            }
            catch (Exception e) // Whatever it is, a new phone has to go back to normal.
            {
                Log.Write("USB setup: " + e.Message);
                return result;
            }
            finally
            {
                // The user chose a known phone before, so unplugging it at a bad moment mustn't undo that.
                if (result != Result.Done && !isKnown) Restore(switched, new HashSet<string> { Serial(id) ?? "" });
                else if (result != Result.Done) Replug(id);
            }
        }

        /// <summary>
        /// Phones tell Windows that they do file transfer, even in accessory mode. The driver it then starts gets stuck, and
        /// replacing that takes a minute. So this has Windows not ask, for this phone's accessory mode only.
        /// </summary>
        static void SkipQuestion(string id)
        {
            Device phone = All(true).FirstOrDefault(d => d.Id == id);
            string version = phone == null ? null : Version(phone.HardwareIds);
            if (version == null) return;
            foreach (string mode in new[] { "18D12D00", "18D12D01" })
                using (RegistryKey key = Registry.LocalMachine.CreateSubKey(@"SYSTEM\CurrentControlSet\Control\UsbFlags\" + mode + version))
                    key.SetValue("osvc", new byte[2], RegistryValueKind.Binary);
        }

        /// <summary>The four digits that a phone gives as its version, which are the same in every mode, or null.</summary>
        public static string Version(string[] hardwareIds)
        {
            return hardwareIds.Select(i => Regex.Match(i, "&REV_([0-9A-F]{4})", RegexOptions.IgnoreCase)).Where(m => m.Success)
                .Select(m => m.Groups[1].Value.ToUpperInvariant()).FirstOrDefault();
        }

        static bool Invite(string id)
        {
            string path = @"\\?\" + id.Replace('\\', '#') + "#" + Interface.ToString("B");
            for (int waited = 0; ; waited += StepMs)
            {
                try
                {
                    using (var phone = new WinUsb(path, StepMs)) return UsbPhones.Invite(phone);
                }
                catch (IOException)
                {
                    if (waited >= OpenMs) throw;
                }
                Thread.Sleep(StepMs);
            }
        }

        static List<string> Accessories()
        {
            return All(true).Where(d => IsAccessoryData(d.Id, d.CompatibleIds)).Select(d => d.Id).ToList();
        }

        /// <param name="others">Phones that were in accessory mode before, so they aren't the one that just switched.</param>
        /// <param name="serial">Null if the phone has none.</param>
        static string WaitForAccessory(List<string> others, string serial)
        {
            for (int waited = 0; waited < AppearMs; waited += StepMs)
            {
                Thread.Sleep(StepMs);
                string found = Accessories().Except(others).FirstOrDefault(a => serial == null || Serial(a) == null || Serial(a) == serial);
                if (found == null) continue;
                // Windows may still be giving it a driver.
                CMP_WaitNoPendingInstallEvents(SettleMs);
                return found;
            }
            return null;
        }

        /// <summary>Puts Windows' own choice of driver back, and gets phones out of accessory mode.</summary>
        /// <param name="serials">Only these leave accessory mode. Null for all.</param>
        static Result Restore(List<string> ids, ICollection<string> serials)
        {
            bool failed = false;
            Func<string, bool> mustGo = id => UsbPhones.IsAccessory(id) && (serials == null || serials.Contains(Serial(id) ?? ""));
            // Otherwise the phone would stay in accessory mode, without its files, until it's replugged. Some come back in it at first, see Replug.
            for (int tries = 0; tries < MaxTries; tries++)
            {
                List<string> phones = All(true).Where(d => mustGo(d.Id) && IsAccessoryData(d.Id, d.CompatibleIds)).Select(d => d.Id).ToList();
                if (phones.Count == 0) break;
                foreach (string phone in phones) Replug(phone);
                Thread.Sleep(LeaveMs);
            }
            foreach (string id in ids)
            {
                bool isUsed = IsOurs(id);
                try
                {
                    using (RegistryKey key = Registry.LocalMachine.OpenSubKey(ParametersKey(id), true))
                        if (key != null) key.DeleteValue(InterfaceValue, false);
                    HandBackLater(id);
                }
                catch (Win32Exception e)
                {
                    Log.Write("USB setup: " + e.Message);
                    failed = true;
                }
                if (isUsed) Replug(id); // Does nothing if it isn't connected.
            }
            uint root;
            if (CM_Locate_DevNode(out root, null, 0) == 0) CM_Reenumerate_DevNode(root, 0);
            return failed ? Result.Failed : Result.Done;
        }

        static void UseWinUsb(string id)
        {
            IntPtr devices;
            DeviceInfo device;
            Open(id, out devices, out device);
            string usbClass = UsbClass.ToString("B");
            // Windows only offers drivers for the class a device is in.
            Check(SetupDiSetDeviceRegistryProperty(devices, ref device, ClassProperty, usbClass, (usbClass.Length + 1) * 2));
            SetupDiDestroyDeviceInfoList(devices);
            Open(id, out devices, out device);
            try
            {
                var options = new InstallOptions { Size = Marshal.SizeOf(typeof(InstallOptions)) };
                Check(SetupDiGetDeviceInstallParams(devices, ref device, ref options));
                options.Flags |= OnlyThisFile;
                options.MoreFlags |= AllowExcluded;
                options.Path = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows), @"INF\winusb.inf");
                Check(SetupDiSetDeviceInstallParams(devices, ref device, ref options));
                Check(SetupDiBuildDriverInfoList(devices, ref device, ByClass));
                var driver = new Driver { Size = Marshal.SizeOf(typeof(Driver)) };
                int i = 0;
                do Check(SetupDiEnumDriverInfo(devices, ref device, ByClass, i++, ref driver));
                while (driver.Name != "WinUsb Device" || driver.Provider != "Microsoft");

                using (RegistryKey key = Registry.LocalMachine.OpenSubKey(ParametersKey(id), true))
                    key.SetValue(InterfaceValue, new[] { Interface.ToString("B") }, RegistryValueKind.MultiString);
                bool restart;
                Check(DiInstallDevice(IntPtr.Zero, devices, ref device, ref driver, 0, out restart));
            }
            finally
            {
                SetupDiDestroyDeviceInfoList(devices);
            }
        }

        /// <summary>
        /// Whether this is a phone's normal mode that the user had switched, even if Windows put its own driver back since.
        /// Accessory mode doesn't count: only this app uses it, so it stays switched after turning USB off, which makes
        /// setting up again quick.
        /// </summary>
        static bool IsSwitched(string id)
        {
            return !UsbPhones.IsAccessory(id) && IsMarked(Value(ParametersKey(id), InterfaceValue) as string[]);
        }

        public static bool IsOursAt(string path) { return IsOurs(IdOf(path)); }

        static bool IsOurs(string id)
        {
            return IsOurs(Value(ParametersKey(id), InterfaceValue) as string[], Value(DeviceKey(id), "Service") as string);
        }

        /// <summary>
        /// Whether a device is switched, and still uses WinUSB. Windows can put its own driver back, which leaves the mark.
        /// </summary>
        public static bool IsOurs(string[] interfaces, string driver)
        {
            return IsMarked(interfaces) && string.Equals(driver, "WINUSB", StringComparison.OrdinalIgnoreCase);
        }

        static bool IsMarked(string[] interfaces)
        {
            return interfaces != null && interfaces.Contains(Interface.ToString("B"), StringComparer.OrdinalIgnoreCase);
        }

        static object Value(string path, string name)
        {
            using (RegistryKey key = Registry.LocalMachine.OpenSubKey(path)) return key == null ? null : key.GetValue(name);
        }

        /// <summary>The phone's serial number, which is the same in every mode, or null if it has none.</summary>
        static string Serial(string id)
        {
            string serial;
            if (serials.TryGetValue(id, out serial)) return serial;
            serial = FindSerial(id);
            if (serial != null) serials[id] = serial; // Otherwise Windows may still be adding the phone.
            return serial;
        }

        static string FindSerial(string id)
        {
            string[] parts = id.Split('\\'); // USB, kind of device, then which one.
            string instance = parts[2];
            // A part of a phone starts with what Windows calls the parent's prefix.
            string kind = string.Join("&", parts[1].Split('&').Take(2));
            using (RegistryKey phones = Registry.LocalMachine.OpenSubKey(@"SYSTEM\CurrentControlSet\Enum\USB\" + kind))
            {
                foreach (string phone in phones == null ? new string[0] : phones.GetSubKeyNames())
                {
                    using (RegistryKey key = phones.OpenSubKey(phone))
                    {
                        var prefix = key == null ? null : key.GetValue("ParentIdPrefix") as string;
                        if (prefix != null && instance.StartsWith(prefix + "&", StringComparison.OrdinalIgnoreCase)) instance = phone;
                    }
                }
            }
            return instance.Contains("&") ? null : instance.ToUpperInvariant(); // Windows makes one up with & in it.
        }

        static string DeviceKey(string id)
        {
            return @"SYSTEM\CurrentControlSet\Enum\" + id;
        }

        static string ParametersKey(string id)
        {
            return DeviceKey(id) + @"\Device Parameters";
        }

        static void Check(bool succeeded)
        {
            if (!succeeded) throw new Win32Exception(Marshal.GetLastWin32Error());
        }

        sealed class Device
        {
            public string Id, Name;
            public string[] CompatibleIds, HardwareIds;
            public Guid Class;
            public long ReadMs;
        }

        /// <summary>
        /// Everything on USB now, or ever. Which ones there are and their class is always asked. The rest is remembered for a moment, as
        /// asking takes long, often for more than a hundred devices, and this is needed all the time.
        /// </summary>
        static List<Device> All(bool onlyConnected, bool isFresh = false)
        {
            var found = new List<Device>();
            IntPtr devices = SetupDiGetClassDevs(IntPtr.Zero, "USB", IntPtr.Zero, AllClasses | (onlyConnected ? Present : 0));
            if (devices == new IntPtr(-1)) return found;
            var device = new DeviceInfo { Size = Marshal.SizeOf(typeof(DeviceInfo)) };
            for (int i = 0; SetupDiEnumDeviceInfo(devices, i, ref device); i++)
            {
                var id = new StringBuilder(200);
                if (!SetupDiGetDeviceInstanceId(devices, ref device, id, id.Capacity, IntPtr.Zero)) continue;
                Device known;
                if (isFresh || !details.TryGetValue(id.ToString(), out known) || known.Class != device.Class || clock.ElapsedMilliseconds - known.ReadMs >= DetailsMs)
                {
                    string name = Property(devices, ref device, NameProperty);
                    details[id.ToString()] = known = new Device
                    {
                        Id = id.ToString(), Class = device.Class, Name = (name == "" ? Property(devices, ref device, KindProperty) : name).TrimEnd('\0'),
                        CompatibleIds = List(devices, ref device, CompatibleProperty), HardwareIds = List(devices, ref device, HardwareProperty),
                        ReadMs = clock.ElapsedMilliseconds
                    };
                }
                found.Add(known);
            }
            SetupDiDestroyDeviceInfoList(devices);
            return found;
        }

        static string[] List(IntPtr devices, ref DeviceInfo device, int property)
        {
            return Property(devices, ref device, property).Split(new[] { '\0' }, StringSplitOptions.RemoveEmptyEntries);
        }

        static string Property(IntPtr devices, ref DeviceInfo device, int property)
        {
            var buffer = new byte[4096];
            int size;
            return SetupDiGetDeviceRegistryProperty(devices, ref device, property, IntPtr.Zero, buffer, buffer.Length, out size)
                ? Encoding.Unicode.GetString(buffer, 0, size) : "";
        }

        static void Open(string id, out IntPtr devices, out DeviceInfo device)
        {
            devices = SetupDiCreateDeviceInfoList(IntPtr.Zero, IntPtr.Zero);
            device = new DeviceInfo { Size = Marshal.SizeOf(typeof(DeviceInfo)) };
            if (SetupDiOpenDeviceInfo(devices, id, IntPtr.Zero, 0, ref device)) return;
            int error = Marshal.GetLastWin32Error();
            SetupDiDestroyDeviceInfoList(devices);
            throw new Win32Exception(error);
        }

        const int Present = 2, AllClasses = 4;
        const int KindProperty = 0, HardwareProperty = 1, CompatibleProperty = 2, ClassProperty = 8, FlagsProperty = 10, NameProperty = 12;
        const int Reinstall = 0x20;
        static readonly PropertyKey Product = new PropertyKey { Group = new Guid("540B947E-8B40-45BC-A8A2-6A0B894CBDA2"), Id = 4 };
        const uint CyclePort = 0x220444;
        static readonly Guid Hub = new Guid("F18A0E88-C30C-11D0-8815-00A0C906BED8");
        const int OnlyThisFile = 0x10000, AllowExcluded = 0x800, ByClass = 1;

        [StructLayout(LayoutKind.Sequential)]
        struct PropertyKey
        {
            public Guid Group;
            public int Id;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct DeviceInfo
        {
            public int Size;
            public Guid Class;
            public int Instance;
            public IntPtr Reserved;
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct InstallOptions
        {
            public int Size, Flags, MoreFlags;
            public IntPtr Window, Handler, Context, Queue, ClassReserved;
            public int Reserved;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 260)] public string Path;
        }

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        struct Driver
        {
            public int Size, Type;
            public IntPtr Reserved;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)] public string Name;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)] public string Maker;
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)] public string Provider;
            public long Date, Version;
        }

        [DllImport("setupapi.dll", CharSet = CharSet.Unicode)]
        static extern IntPtr SetupDiGetClassDevs(IntPtr kind, string enumerator, IntPtr window, int flags);
        [DllImport("setupapi.dll")] static extern IntPtr SetupDiCreateDeviceInfoList(IntPtr kind, IntPtr window);
        [DllImport("setupapi.dll")] static extern bool SetupDiDestroyDeviceInfoList(IntPtr devices);
        [DllImport("setupapi.dll")] static extern bool SetupDiEnumDeviceInfo(IntPtr devices, int index, ref DeviceInfo device);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool SetupDiOpenDeviceInfo(IntPtr devices, string id, IntPtr window, int flags, ref DeviceInfo device);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode)]
        static extern bool SetupDiGetDeviceInstanceId(IntPtr devices, ref DeviceInfo device, StringBuilder id, int size, IntPtr required);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode)]
        static extern bool SetupDiGetDeviceRegistryProperty(IntPtr devices, ref DeviceInfo device, int property, IntPtr type,
            byte[] buffer, int size, out int required);
        [DllImport("setupapi.dll", EntryPoint = "SetupDiGetDevicePropertyW", SetLastError = true)]
        static extern bool SetupDiGetDeviceProperty(IntPtr devices, ref DeviceInfo device, ref PropertyKey key, out int type,
            byte[] buffer, int size, out int required, int flags);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool SetupDiSetDeviceRegistryProperty(IntPtr devices, ref DeviceInfo device, int property, string value, int size);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool SetupDiSetDeviceRegistryProperty(IntPtr devices, ref DeviceInfo device, int property, byte[] value, int size);
        [DllImport("kernel32.dll", SetLastError = true)]
        static extern bool DeviceIoControl(SafeFileHandle file, uint code, int[] input, int inputSize, int[] output, int outputSize, out int done, IntPtr overlapped);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool SetupDiGetDeviceInstallParams(IntPtr devices, ref DeviceInfo device, ref InstallOptions options);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool SetupDiSetDeviceInstallParams(IntPtr devices, ref DeviceInfo device, ref InstallOptions options);
        [DllImport("setupapi.dll", SetLastError = true)]
        static extern bool SetupDiBuildDriverInfoList(IntPtr devices, ref DeviceInfo device, int type);
        [DllImport("setupapi.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool SetupDiEnumDriverInfo(IntPtr devices, ref DeviceInfo device, int type, int index, ref Driver driver);
        [DllImport("newdev.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        static extern bool DiInstallDevice(IntPtr window, IntPtr devices, ref DeviceInfo device, ref Driver driver, int flags, out bool restart);
        [DllImport("cfgmgr32.dll")] static extern int CMP_WaitNoPendingInstallEvents(int timeoutMs);
        [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode, EntryPoint = "CM_Locate_DevNodeW")]
        static extern int CM_Locate_DevNode(out uint device, string id, int flags);
        [DllImport("cfgmgr32.dll")] static extern int CM_Get_Parent(out uint parent, uint device, int flags);
        [DllImport("cfgmgr32.dll", CharSet = CharSet.Unicode, EntryPoint = "CM_Get_Device_IDW")]
        static extern int CM_Get_Device_ID(uint device, StringBuilder id, int size, int flags);
        [DllImport("cfgmgr32.dll")] static extern int CM_Reenumerate_DevNode(uint device, int flags);
    }
}
