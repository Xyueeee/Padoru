# Padoru

An Android app that acts as a Bluetooth gamepad for a PC, with an optional Windows app for games that need an Xbox
controller.

![The Padoru controller screen](docs/screenshot.png)

## Features

- Two sticks, D-pad, ABXY, bumpers, triggers, stick clicks, Back, Start and Guide
- Pairs as a standard Bluetooth gamepad, without a PC app
- Xbox mode, where the PC app presents the phone as an Xbox 360 controller
- Automatic reconnection to the last PC

## Requirements

- Android 9 or newer, on a phone whose maker hasn't disabled Bluetooth HID device support
- For Xbox mode, 64-bit Windows 10 or 11

## Getting started

Download the latest version from [Releases](https://github.com/Xyueeee/Padoru/releases/latest):

- `.apk` for the phone. Android asks you to allow installs from your browser or file manager.
- `.exe` for the PC, only needed for [Xbox mode](#xbox-mode). It isn't signed, so Windows may warn about an unknown
  publisher. To continue, choose **More info > Run anyway**.

Then pair them:

1. Install the APK on the phone and open Padoru.
2. Wait for **Not connected**, tap it, then tap **Pair a new PC**. Starting up can take several seconds.
3. On the PC, go to **Settings > Bluetooth & devices > Add device > Bluetooth** and pick the phone. Keep Padoru open.

If the phone was already paired with the PC, remove it on both sides first. Windows remembers what a device could do when
it was paired, so it won't notice the new gamepad.

To check that it works, press <kbd>Win</kbd>+<kbd>R</kbd> and run `joy.cpl`.

### Xbox mode

Run `Padoru.exe` on the PC with the phone connected, then start the game. It doesn't need installing, but it uses the
[ViGEmBus](https://github.com/nefarius/ViGEmBus) driver and offers to install the bundled copy if it's missing.

## Known limitations

- Android only lets the app on screen act as a gamepad, so switching apps disconnects it until you return.
- Triggers are either fully pressed or released.
- There's no rumble.
- With Xbox mode on, games that support both kinds of controller may react twice to each press. Close `Padoru.exe` for
  those.

## How it works

```
Phone app ──Bluetooth HID──> Windows ──> games that accept any gamepad
                                └──> Padoru.exe ──ViGEmBus──> games that need an Xbox controller
```

| Folder | Contents |
|---|---|
| [`android/core`](android/core) | Controller logic in plain Kotlin: layout, touch handling and the Bluetooth report format |
| [`android/app`](android/app) | The Android app: controller screen, Bluetooth and pairing |
| [`pc`](pc) | `Padoru.exe`, the Windows app for Xbox mode |

The phone's report format is defined in
[`HidGamepad.kt`](android/core/src/main/kotlin/com/padoru/core/HidGamepad.kt) and read by
[`XboxReport.cs`](pc/src/XboxReport.cs). Change them together.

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
- [ViGEmBus](https://github.com/nefarius/ViGEmBus) by [Nefarius](https://github.com/nefarius), the virtual controller driver behind Xbox mode
- [Kotlin](https://kotlinlang.org) by JetBrains

## License

[MIT](LICENSE) © [Xyueeee](https://github.com/Xyueeee). The bundled ViGEmBus installer in `pc/driver` has its own
[BSD 3-Clause License](pc/driver/LICENSE-ViGEmBus.txt).

Padoru isn't affiliated with Microsoft. Xbox is a trademark of Microsoft.
