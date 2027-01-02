# Builds Padoru.exe with the C# compiler that ships with Windows, and runs the tests first.
$ErrorActionPreference = 'Stop'
$csc = "$env:WINDIR\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
$src = "$PSScriptRoot\src"
$out = "$PSScriptRoot\build"
New-Item -ItemType Directory -Force $out | Out-Null

# Padoru runs this as administrator, so never bundle anything but the release that was checked.
$driver = "$PSScriptRoot\driver\ViGEmBus_1.22.0_x64_x86_arm64.exe"
$expected = [regex]::Match((Get-Content "$src\DriverInstaller.cs" -Raw), 'Sha256 = "(\w+)"').Groups[1].Value
if ((Get-FileHash $driver -Algorithm SHA256).Hash -ne $expected) { throw "Unexpected ViGEmBus installer: $driver" }
$bundle = "/resource:$driver,ViGEmBus.exe", "/resource:$PSScriptRoot\driver\LICENSE-ViGEmBus.txt,ViGEmBus.txt"

# The same text and icons as in the phone app.
$root = Split-Path $PSScriptRoot
$named = [regex]::Matches((Get-Content "$root\help\Help.txt" -Raw), '\[(\w+)\]') | ForEach-Object { $_.Groups[1].Value } | Select-Object -Unique
$help = @("/resource:$root\help\Help.txt,Help.txt") + ($named | ForEach-Object { "/resource:$root\android\app\src\main\res\drawable\ic_$_.xml,ic_$_.xml" })

& $csc /nologo /warnaserror $bundle $help /out:$out\Tests.exe "$src\XboxReport.cs" "$src\WifiMessage.cs" "$src\PairingKey.cs" "$src\WifiHost.cs" `
    "$src\Pairings.cs" "$src\Questions.cs" "$src\Persistent.cs" "$src\Watcher.cs" "$src\Players.cs" "$src\Flash.cs" "$src\Feedback.cs" "$src\RumbleTest.cs" "$src\Latency.cs" "$src\UpdateRate.cs" "$src\Precision.cs" "$src\Places.cs" "$src\History.cs" "$src\Settings.cs" "$src\SafeFile.cs" "$src\Transfer.cs" "$src\Backups.cs" "$src\Guides.cs" "$src\DeviceBook.cs" "$src\Controllers.cs" "$src\DriverInstaller.cs" `
    "$src\Devices.cs" "$src\WinUsb.cs" "$src\UsbPhones.cs" "$src\CableUse.cs" "$src\Handover.cs" "$src\LinkLog.cs" "$src\UsbSetup.cs" "$src\Log.cs" "$src\Admin.cs" "$src\PhonePad.cs" "$src\BluetoothPhones.cs" "$src\Hiding.cs" "$src\BluetoothEntries.cs" `
    "$src\Wired.cs" "$src\ModeSync.cs" "$src\Adoptions.cs" "$src\FocusKeeper.cs" "$src\Tethering.cs" "$src\NetworkBook.cs" "$src\MidiFraming.cs" "$src\MidiPort.cs" "$PSScriptRoot\tests\*.cs"
if ($LASTEXITCODE) { exit 1 }
& $out\Tests.exe
if ($LASTEXITCODE) { exit 1 }

# The window's layout and look.
$wpf = "$(Split-Path $csc)\WPF"
$icons = "/resource:$PSScriptRoot\icons\Black.ico,Black.ico", "/resource:$PSScriptRoot\icons\White.ico,White.ico"
$xaml = Get-ChildItem "$src\ui\*.xaml" | ForEach-Object { "/resource:$($_.FullName),$($_.Name)" }
& $csc /nologo /warnaserror /optimize /target:winexe /platform:x64 "/win32manifest:$PSScriptRoot\app.manifest" "/win32icon:$PSScriptRoot\icons\Padoru.ico" $bundle $help $icons $xaml `
    "/lib:$wpf" /r:PresentationFramework.dll /r:PresentationCore.dll /r:WindowsBase.dll /r:System.Xaml.dll /r:System.Windows.Forms.dll /r:System.Drawing.dll `
    /out:$out\Padoru.exe "$src\*.cs" "$src\ui\*.cs"
if ($LASTEXITCODE) { exit 1 }
Write-Output "Built $out\Padoru.exe"
