# Padoru

An Android app that acts as a gamepad for a PC over Bluetooth, with an optional Windows app that adds USB, Wi-Fi and
Xbox controller support.

![The Padoru controller screen](docs/screenshot.png)

## Features

- Two sticks, D-pad, ABXY, bumpers, triggers, stick clicks, Back, Start and Guide
- Pairs as a standard Bluetooth gamepad, without a PC app
- Xbox mode, where the PC app presents the phone as an Xbox 360 controller
- Wired connection through the PC app, without USB debugging
- Wi-Fi connection through the PC app
- Switches to the best connection by itself, or stays on the one you choose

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
2. Wait for **Not connected**, tap it, then tap **Pair a new PC with Bluetooth**. Starting up can take several seconds.
3. On the PC, go to **Settings > Bluetooth & devices > Add device > Bluetooth** and pick the phone. Keep Padoru open.

If the phone was already paired with the PC, remove it on both sides first. Windows remembers what a device could do
when it was paired, so it won't notice the new gamepad.

To check that it works, press <kbd>Win</kbd>+<kbd>R</kbd> and run `joy.cpl`.
Gamepad test websites work too. In Xbox mode they only react while the browser is the window in front, and the phone and
the Xbox controller can each have their own tab on the page.

### Xbox mode

Run `Padoru.exe` on the PC with the phone connected, then start the game. It doesn't need installing, but it uses the
[ViGEmBus](https://github.com/nefarius/ViGEmBus) driver and offers to install the bundled copy if it's missing.

It asks for administrator rights at startup. Only setting up WinUSB needs them, so everything else works after a **No**.

To check that input arrives, press something on the phone: `Padoru.exe` shows what's pressed. Its **Log** tab shows what
happened since it started.

### Wi-Fi

1. Connect the phone and the PC to the same network, and run `Padoru.exe` on the PC.
2. In the phone app, tap the status text at the top and tap **Choose PC**, then pick the PC.
3. The first time, the phone shows a code. Type it in on the PC. After a **Cancel**, pick
   the PC again to retry.

Guest and public networks often stop devices from reaching each other. The phone's hotspot can be used instead.

After pairing, input is signed, so other devices on the network can't send any. It isn't encrypted. The PC keeps its
list of allowed phones in `%APPDATA%\Padoru`.

To unpair, click **Unpair** next to the phone in `Padoru.exe`, or tap the status text on the phone and choose **Unpair a
PC**. Bluetooth pairings are removed in the settings of Windows and Android.

### Wired

Run `Padoru.exe`, plug in the phone and open Padoru on it. There are three ways to use the cable:

| Type | What to do |
|---|---|
| WinUSB (recommended) | In `Padoru.exe`, click **Set up a phone for WinUSB** once per phone. It can take a minute. |
| MIDI | Choose **MIDI** in the phone's USB settings each time you plug it in. |
| USB Tethering | Turn on **USB Tethering** on the phone each time, and pair as with Wi-Fi. The PC may use the phone's mobile data. |

WinUSB replaces the driver that Windows uses for the phone, so its files don't show up in File Explorer. To get them
back, click **Turn off WinUSB, to open phones' files again** in `Padoru.exe`.

### Choosing a connection

Tap the status text on the phone, or use the lists in `Padoru.exe`. Changing it on one side changes it on the other.

**Automatic** uses the best connection that's already set up: the cable, then Wi-Fi, then Bluetooth. If one is lost, it
moves to the next. It only moves up to a better one after 10 seconds without input, so it doesn't interrupt a game.

Without `Padoru.exe`, only Bluetooth works. **Bluetooth (plain controller)** makes `Padoru.exe` leave the phone alone.

## Known limitations

- Android only lets the app on screen act as a gamepad, so switching apps disconnects it until you return.
- The PC app uses one phone at a time: the one that connected last. The other one shows that, and a tap takes it back.
- In Bluetooth mode, opening quick settings or notifications disconnects the controller until you return.
- Triggers are either fully pressed or released.
- There's no rumble.
- The phone can't wake a sleeping PC. Android tells PCs that its Bluetooth gamepads can't, and apps can't change that.
- With Xbox mode on over Bluetooth, games also see the phone's own gamepad. It stays idle, unless the phone was paired
  before v1.1. In that case games may react twice to each press, until you remove it on both sides and pair again.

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
