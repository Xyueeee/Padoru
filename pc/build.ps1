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

& $csc /nologo /warnaserror $bundle /out:$out\Tests.exe "$src\XboxReport.cs" "$src\WifiMessage.cs" "$src\PairingKey.cs" "$src\WifiHost.cs" `
    "$src\Pairings.cs" "$src\SharedPad.cs" "$src\DriverInstaller.cs" `
    "$src\Devices.cs" "$src\WinUsb.cs" "$src\UsbPhones.cs" "$src\UsbSetup.cs" "$src\Log.cs" "$src\Admin.cs" "$src\PhonePad.cs" "$src\BluetoothPhones.cs" `
    "$src\Wired.cs" "$src\ModeSync.cs" "$src\FocusKeeper.cs" "$src\Tethering.cs" "$src\MidiFraming.cs" "$src\MidiPort.cs" "$PSScriptRoot\tests\*.cs"
if ($LASTEXITCODE) { exit 1 }
& $out\Tests.exe
if ($LASTEXITCODE) { exit 1 }

& $csc /nologo /warnaserror /optimize /target:winexe /platform:x64 "/win32manifest:$PSScriptRoot\app.manifest" $bundle `
    /r:System.Windows.Forms.dll /r:System.Drawing.dll /out:$out\Padoru.exe "$src\*.cs"
if ($LASTEXITCODE) { exit 1 }
Write-Output "Built $out\Padoru.exe"
