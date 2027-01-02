using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Threading;

namespace Padoru
{
    /// <summary>
    /// Changes how a phone connects. That can need the cable set up in another way first, with questions. Only for the window's
    /// own thread.
    /// </summary>
    sealed class CableSetup
    {
        const int LateMs = 3000; // A phone that's connected knows about a new mode sooner.
        const string PlugIn = "Plug in the phone and unlock it, then click Retry. If it still isn't found, turn off USB Tethering on the phone, tap its USB notification and choose File transfer.";
        const string StopTethering = "The phone is still using USB Tethering, which only the phone can turn off.\n\n1. Turn off USB Tethering on the phone.\n"
            + "2. Tap the phone's USB notification and choose File transfer.\n3. Click Retry.";
        const string TurnOnUsb = "Use \"{0}\" with the cable?\n\n{1}The phone will ask to open Padoru, "
            + "so tick Always and tap OK there. After that, plug it in and open Padoru on it.\n\nFile Explorer can't show the phone's files while it plays through the cable. It can again once you close Padoru here, or on the phone for 30 seconds. The phone may then ask you to choose File transfer.";
        const string TurnOffUsb = "Turn off WinUSB for every phone? They then need to be set up again before Padoru can use their cable like this. This can take a minute.";
        const string UsbIsOff = "WinUSB is off. If File Explorer doesn't show a phone's files, swipe down on the phone, tap its USB notification and choose File transfer.";
        const string Refused = "Nothing was changed, as Windows didn't get your permission. To try again, click Yes when Windows asks.";

        public static readonly string[] WiredNames = { "WinUSB (recommended)", "MIDI", "USB Tethering" };
        public static readonly string[] WirelessNames = { "Wi-Fi", "Bluetooth: XInput (Xbox)", "Bluetooth: DirectInput (Plain)" };

        readonly Engine engine;
        readonly IAsk ask;
        readonly DeviceBook book;
        readonly Adoptions adoptions;
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly Dictionary<string, long> picked = new Dictionary<string, long>(); // When a mode was chosen here last, by phone.
        bool isAsking;

        public CableSetup(Engine engine, IAsk ask)
        {
            this.engine = engine;
            this.ask = ask;
            book = engine.Book;
            adoptions = new Adoptions(() => clock.ElapsedMilliseconds);
            IsOn = UsbSetup.IsOn;
            book.OnAdopted = (device, before) =>
            {
                Log.Write("Connection chosen on the phone: " + NameOf(device.Modes.Mode) + ".", device.Id);
                engine.Later(() => adoptions.Add(device.Id, before));
            };
        }

        /// <summary>Whether nothing can be chosen now, as it's still busy with something.</summary>
        public bool IsBusy { get { return isAsking || engine.IsChangingCable; } }

        /// <summary>Whether any phone is set up for WinUSB, connected or not.</summary>
        public bool IsOn { get; private set; }

        public static string NameOf(ConnectionMode mode)
        {
            return mode == ConnectionMode.Automatic ? "Automatic"
                : ModeSync.IsWireless(mode) ? "Wireless, " + WirelessNames[mode - ConnectionMode.WiFi] : "Wired, " + WiredNames[mode - ConnectionMode.WinUsb];
        }

        /// <summary>Whether something was chosen here for a phone that should have heard about it by now, but didn't.</summary>
        public bool IsLate(Device device)
        {
            long since;
            return device.Modes.IsNew && !(picked.TryGetValue(device.Id, out since) && clock.ElapsedMilliseconds - since < LateMs);
        }

        /// <summary>Whether the user never set this phone up for WinUSB, as far as that's known.</summary>
        public static bool NeedsSetup(Device device)
        {
            return device != null && device.Serial != null ? !UsbSetup.IsSetUp(device.Serial) : !UsbSetup.IsOn || UsbSetup.Phones().Count > 0;
        }

        /// <param name="device">Null for the first phone that will connect.</param>
        public void Pick(Device device, ConnectionMode mode)
        {
            ModeSync modes = device == null ? book.Usual : device.Modes;
            if (IsBusy || mode == modes.Mode) return;
            if (device != null) adoptions.Drop(device.Id);
            Change(device, mode, () =>
            {
                if (device != null) picked[device.Id] = clock.ElapsedMilliseconds;
                modes.Pick(mode);
                Log.Write("Connection chosen here: " + NameOf(mode) + ".", device == null ? null : device.Id);
            }, null);
        }

        /// <summary>Follows a phone that changed its mode, once its user stopped changing it. Call this often.</summary>
        public void Follow()
        {
            string id;
            ConnectionMode before;
            if (IsBusy || !adoptions.Take(out id, out before)) return;
            Device device = book.Find(id);
            if (device == null) return;
            ConnectionMode mode = device.Modes.Mode;
            Change(device, mode, delegate { }, () =>
            {
                if (device.Modes.Mode == mode) device.Modes.Pick(before); // Unless it changed again meanwhile.
            });
        }

        /// <param name="then">Called once the cable is ready for it.</param>
        /// <param name="otherwise">Called if the user said no, or it failed. Null if it was chosen here.</param>
        void Change(Device device, ConnectionMode mode, Action then, Action otherwise)
        {
            Asking(() => UseCableFor(device, mode, then, otherwise));
        }

        void Asking(Action action)
        {
            isAsking = true;
            try
            {
                action();
            }
            finally
            {
                isAsking = false;
            }
        }

        void UseCableFor(Device device, ConnectionMode mode, Action then, Action otherwise)
        {
            if (device != null) device.Next = null;
            WiredType? type = ModeSync.TypeOf(mode);
            if (type == null || type == WiredType.WinUsb)
            {
                // The phone plays on as before until it's set up, so a no changes nothing.
                bool needsSetup = type != null && !IsConnected(device, Wired.UsbPrefix) && NeedsSetup(device);
                if (needsSetup) FindAndSetUp(device, then);
                else then();
                return;
            }
            CableNext next = type == WiredType.Midi ? CableNext.Midi : CableNext.Tethering;
            // Otherwise the phone would stay in accessory mode, or its MIDI wouldn't work.
            List<string> serials = book.SerialsFor(device, UsbSetup.MustLeave());
            if (device != null) device.Next = Wired.NextMessage(next);
            if (serials.Count == 0) then();
            else ChangeUsb("Making way for " + WiredNames[(int)type.Value] + "...", () => UsbSetup.Leave(serials), serials.Contains, null, then, otherwise);
        }

        /// <summary>Whether the phone uses this kind of connection right now.</summary>
        bool IsConnected(Device device, string prefix)
        {
            return device != null && engine.Active().Any(p => p.Connection.StartsWith(prefix) && book.Find(p.Connection) == device);
        }

        /// <param name="device">Null for any phone that's plugged in.</param>
        public void SetUp(Device device)
        {
            if (!IsBusy) Asking(() => FindAndSetUp(device, null));
        }

        /// <param name="then">Called once it's set up. Can be null.</param>
        void FindAndSetUp(Device device, Action then)
        {
            string serial = device == null ? null : device.Serial;
            List<UsbSetup.Phone> found;
            while ((found = UsbSetup.Phones().Where(p => serial == null || p.Serial == serial).ToList()).Count == 0)
            {
                if (device == null ? engine.Active().Any(p => p.Connection.StartsWith(Wired.UsbPrefix)) : IsConnected(device, Wired.UsbPrefix))
                {
                    ask.Tell("Every phone on the cable is already set up. Open Padoru on the one that you want to add, or plug it in first.");
                    return;
                }
                bool isTethering = UsbSetup.TetheringPhones().Any(s => serial == null || s == serial);
                Log.Write(isTethering ? "USB setup: the phone is still tethering." : "USB setup: no phone found.", device == null ? null : device.Id);
                if (!ask.Confirm(isTethering ? StopTethering : PlugIn, "Retry")) return;
            }
            foreach (UsbSetup.Phone each in found)
            {
                UsbSetup.Phone phone = each;
                Device saved = phone.Serial == "" ? null : book.Devices.FirstOrDefault(d => d.Serial == phone.Serial);
                string name = UsbSetup.NameToShow(saved == null ? null : saved.Name, phone.Serial == "" ? null : UsbSetup.NameOf(phone.Serial), phone.Name, phone.IsMidi);
                if (!ask.Confirm(string.Format(TurnOnUsb, name, Admin.IsAdmin ? "" : "Windows will ask for permission once. "), "Set up")) continue;
                ChangeUsb("Setting up WinUSB. This can take a minute...", () => UsbSetup.TurnOn(phone.Id), s => s == phone.Serial, null, then);
                return;
            }
        }

        public void TurnOff()
        {
            if (IsBusy) return;
            Asking(() =>
            {
                if (!ask.Confirm(TurnOffUsb, "Turn off")) return;
                foreach (Device device in book.Devices) device.Next = Wired.NextMessage(CableNext.Files);
                ChangeUsb("Turning off WinUSB. This can take a minute...", UsbSetup.TurnOff, delegate { return true; }, UsbIsOff);
            });
        }

        /// <param name="isHeld">Tells which phones to let go of for it, by serial number. The others play on.</param>
        void ChangeUsb(string busy, Func<UsbSetup.Result> change, Func<string, bool> isHeld, string afterwards = null, Action onDone = null, Action otherwise = null)
        {
            string before = engine.Status;
            engine.Hold(isHeld); // Only one program can use a phone's USB connection at a time.
            engine.SetStatus(busy);
            new Thread(() =>
            {
                UsbSetup.Result result;
                bool isOn = true;
                try
                {
                    engine.WaitUntilFree();
                    result = change();
                    isOn = UsbSetup.IsOn;
                }
                catch (Exception e)
                {
                    Log.Write("USB setup: " + e.Message);
                    result = UsbSetup.Result.Failed;
                }
                Log.Write("USB setup: " + result + ".");
                engine.Later(() =>
                {
                    IsOn = isOn;
                    if (result == UsbSetup.Result.Done && onDone != null) onDone();
                    if (result != UsbSetup.Result.Done && otherwise != null) otherwise();
                    foreach (Device device in book.Devices) device.Next = null; // Said by now, if it could be.
                    engine.Hold(null); // Only now, as it could take the phone back before the new choice counts.
                    if (engine.Status == busy) engine.ShowAgain(before);
                    string text = result == UsbSetup.Result.Done ? afterwards : result == UsbSetup.Result.NotSupported ? "This phone doesn't support it."
                        : result == UsbSetup.Result.Refused ? Refused : "That didn't work. Unplug the phone, plug it back in and try again.";
                    if (text != null) Asking(() => ask.Tell(text));
                });
            }) { IsBackground = true }.Start();
        }
    }
}
