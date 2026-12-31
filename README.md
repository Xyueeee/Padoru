<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo-white.svg">
    <img src="docs/logo-black.svg" alt="Padoru logo" width="240">
  </picture>
</p>

# Padoru

An Android app that acts as a gamepad for a PC over Bluetooth, with an optional Windows app that adds USB, Wi-Fi and
Xbox controller support.

![The Padoru controller screen](docs/screenshot.png)

## Features

- Two sticks, D-pad, ABXY, bumpers, triggers, stick clicks, Back, Start and Guide
- Pairs as a standard Bluetooth gamepad, without a PC app
- Xbox mode, where the PC app presents the phone as an Xbox 360 controller
- Up to 4 players, each with their own phone or a real controller, in the order you choose
- Wired connection through the PC app, without USB debugging
- Wi-Fi connection through the PC app
- Switches to the best connection by itself, or stays on the one you choose
- Stays quiet on networks that aren't your own
- Setup shown step by step and a help with search, in both apps
- Dark and light theme in both apps

## Requirements

- Android 9 or newer
- For Bluetooth, a phone whose maker hasn't disabled HID device support
- For Xbox mode, Wi-Fi and the cable, 64-bit Windows 10 or 11

## Getting started

Download the latest version from [Releases](https://github.com/Xyueeee/Padoru/releases):

- `.apk` for the phone. Android asks you to allow installs from your browser or file manager.
- `.exe` for the PC, not needed for [Bluetooth](#bluetooth) alone. It isn't signed, so Windows may warn about an unknown
  publisher. To continue, choose **More info > Run anyway**.

### Bluetooth

1. Install the APK on the phone and open Padoru.
2. Tap the icons at the top, then **Bluetooth** and **Pair a new PC with Bluetooth**. Starting up can take several seconds.
3. On the PC, go to **Settings > Bluetooth & devices > Add device > Bluetooth** and pick the phone. Keep Padoru open.

If the phone was already paired with the PC, remove it on both sides first. Windows remembers what a device could do
when it was paired, so it won't notice the new gamepad.

To check that it works, press <kbd>Win</kbd>+<kbd>R</kbd> and run `joy.cpl`.
Gamepad test websites work too. In Xbox mode they only react while the browser is the window in front, and the phone and
the Xbox controller can each have their own tab on the page.

### Xbox mode

Run `Padoru.exe` on the PC with the phone connected, then start the game. It doesn't need installing, but it uses the
[ViGEmBus](https://github.com/nefarius/ViGEmBus) driver and offers to install the bundled copy if it's missing.

It asks for administrator rights at startup. Only WinUSB needs them, so everything else works after a **No**.

**Add a phone** shows each way to connect step by step. The other pages are in the menu at the top left:

- **Controllers** shows who's which player and what's pressed. Drag phones, or use the arrows, to change their order.
- **Settings** has the theme (the same as Windows, dark or light) and can add a **Log** to the menu, which shows what happened since the start.
- **Help** has answers to common problems, and a search.

![The Controllers page of the PC app](docs/screenshot-pc.png)

### Wi-Fi

The first time, the phone app shows how to connect step by step. To see it again, tap the icons at the top, then **Help** and **Set up a
connection**. Help also answers common problems.

1. Connect the phone and the PC to the same network, and run `Padoru.exe` on the PC.
2. In the phone app, tap the icons at the top, then **PC**, and pick the PC.
3. The first time, the phone shows a code. Type it in on the PC. After a **Cancel**, pick
   the PC again to retry.

Both apps ask once for each new network whether it's your own, and send nothing there before that. On public or shared
networks, choose No and use Bluetooth or the cable. You can change it in `Padoru.exe` under **Settings**, **Manage networks**, and in the phone's
menu under **Current network**. Without the location permission, the phone can't see a network's name, so it can take two networks
with the same router address for one.

Guest and public networks often stop devices from reaching each other. The phone's hotspot can be used instead.

After pairing, input is signed, so other devices on the network can't send any. It isn't encrypted. The PC keeps its
list of allowed phones in `%APPDATA%\Padoru`.

To unpair, click the phone in `Padoru.exe` and choose **Remove this phone**, or tap the icons at the top on the phone, then **PC** and **Unpair a
PC**. A phone removed on the PC stays away on every connection, until you tap **Removed on the PC. Tap to connect again.** on it or add it
again. Bluetooth pairings are removed in the settings of Windows and Android.

### Wired

Run `Padoru.exe`, plug in the phone and open Padoru on it. There are three ways to use the cable:

| Type | What to do |
|---|---|
| WinUSB (recommended) | In `Padoru.exe`, choose **Add a phone**, then **Cable (WinUSB)**, once per phone. It can take a minute. |
| MIDI | Choose **MIDI** in the phone's USB settings each time you plug it in. Some phones ignore it after using WinUSB, without an error. Unplug the cable, plug it back in, and choose **File transfer** first, then **MIDI**. |
| USB Tethering | Turn on **USB Tethering** on the phone each time, and pair as with Wi-Fi. The PC may use the phone's mobile data. |

While a phone plays through WinUSB, File Explorer can't show its files. It can again when you close `Padoru.exe`, choose
**Wi-Fi** or **Bluetooth** for that phone, or keep Padoru closed on the phone for 30 seconds. The phone
then uses its own default USB mode, so you may have to choose **File transfer** in its USB notification. To stop using WinUSB, click
**Turn off WinUSB** in the first step of that same guide.

Plugging in a phone doesn't open Padoru on it, unless you turn that on for the phone under **Devices**, or it can only use the
cable. Once you open Padoru, it connects over Wi-Fi or Bluetooth and then moves to the cable.

### Choosing a connection

Tap the icons at the top of the phone app, turn off **Automatic** and choose **Wi-Fi**, **Bluetooth** or **Cable**, or pick the phone on the **Controllers** page of `Padoru.exe` and turn off **Switch automatically**. Changing it on one side changes it on the other.

**Automatic** uses the best connection that's already set up: the cable, then Wi-Fi, then Bluetooth. If one is lost, it
moves to the next. It only moves up to a better one after 10 seconds without input, so it doesn't interrupt a game. The
old connection stays in use until the new one works.

Without `Padoru.exe`, only Bluetooth works. **DirectInput (Plain)**, under **Bluetooth**, makes `Padoru.exe` leave the phone alone.

## Known limitations

- Android only lets the app on screen act as a gamepad, so switching apps disconnects it until you return.
- Windows lets games see 4 controllers, external ones included. It decides which players those are, so only phones can
  trade places.
- In Bluetooth mode, opening quick settings or notifications disconnects the controller until you return.
- Triggers are either fully pressed or released.
- There's no rumble.
- The phone can't wake a sleeping PC. Android tells PCs that its Bluetooth gamepads can't, and apps can't change that.
- With Xbox mode on over Bluetooth, games also see the phone's own gamepad. It stays idle, unless the phone was paired
  before v1.1. In that case games may react twice to each press, until you remove it on both sides and pair again.
- Windows keeps listing a phone paired over Bluetooth as a controller while it's away, and some games then miss your real
  controller. `Padoru.exe` hides the phone about 5 seconds after it leaves. Without `Padoru.exe` running, only removing
  the phone in the Bluetooth settings of Windows helps. A phone that's also connected for something else, such as sound, stays listed.
  So does one that a running game still holds on to, until the game lets go of it.
- `Padoru.exe` leaves a phone hidden when it closes, unless that phone last used DirectInput. To use DirectInput with it
  afterwards, open `Padoru.exe` once.
- With USB Tethering on, Windows can leave its own Wi-Fi. The phone then stays on the cable even if you choose Wi-Fi, until you
  turn USB Tethering off.
- After playing through WinUSB, some phones go to MIDI or charging only by themselves. Apps can't change that.
- A phone that only uses the cable doesn't notice if it was removed on the PC while Padoru was closed on it. Add it again there.
- On some phones, Bluetooth can get stuck until a restart if something other than you switches it off
  during a game, for example a routine. Switching it off in quick settings is fine.

## How it works

```
Phone app ──Bluetooth HID──> Windows ──> games that accept any gamepad
    │                           └──> Padoru.exe ──ViGEmBus──> games that need an Xbox controller
    └────────Wi-Fi or USB──────────────────^
```

| Folder | Contents |
|---|---|
| [`android/core`](android/core) | Controller logic in plain Kotlin: layout, touch handling, choosing the connection, and the message formats |
| [`android/app`](android/app) | The Android app: controller screen, Bluetooth, Wi-Fi and USB |
| [`pc`](pc) | `Padoru.exe`, the Windows app for Xbox mode, Wi-Fi and USB |
| [`docs`](docs) | The logo and the screenshots |

The phone's report format is defined in
[`HidGamepad.kt`](android/core/src/main/kotlin/com/padoru/core/HidGamepad.kt) and read by
[`XboxReport.cs`](pc/src/XboxReport.cs). The Wi-Fi messages are in
[`WifiProtocol.kt`](android/core/src/main/kotlin/com/padoru/core/WifiProtocol.kt) and
[`WifiMessage.cs`](pc/src/WifiMessage.cs), and those for the cable in
[`CableProtocol.kt`](android/core/src/main/kotlin/com/padoru/core/CableProtocol.kt) and
[`UsbPhones.cs`](pc/src/UsbPhones.cs). Change each pair together.

## Building

### Android app

Needs JDK 17 or newer and the Android SDK with platform 37. Open `android` in Android Studio, or set `ANDROID_HOME` and
run this in the `android` folder:

```powershell
.\gradlew.bat :core:test :app:assembleDebug
```

The APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`.

### PC app

Uses the C# compiler included with Windows, so there's nothing to install. This also runs the tests:

```powershell
powershell -ExecutionPolicy Bypass -File pc\build.ps1
```

The app is written to `pc/build/Padoru.exe`.

### Release

Run `release.ps1` in the main folder. It tests and builds both apps, signs the APK, and puts both files in `release`.

## Credits

- Built with [Claude](https://claude.com/product/claude-code) Opus 5.6
- [ViGEmBus](https://github.com/nefarius/ViGEmBus) by [Nefarius](https://github.com/nefarius), the virtual controller
  driver behind Xbox mode
- [Kotlin](https://kotlinlang.org) by JetBrains

## License

[MIT](LICENSE) © [Xyueeee](https://github.com/Xyueeee). The bundled ViGEmBus installer in `pc/driver` has its own
[BSD 3-Clause License](pc/driver/LICENSE-ViGEmBus.txt).

Padoru isn't affiliated with Microsoft. Xbox is a trademark of Microsoft.
