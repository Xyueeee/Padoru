# Tests and builds both apps, and puts the files to upload for a release in the release folder.
#
# The APK is signed with your own key, which is created the first time. Android only accepts updates signed with the same
# key, so back up the key file and its password. Neither belongs in the repository.
param([string]$Keystore = "$PSScriptRoot\keys\padoru-release.jks")

$ErrorActionPreference = 'Stop'
$gradleFile = "$PSScriptRoot\android\app\build.gradle.kts"
$version = [regex]::Match((Get-Content $gradleFile -Raw), 'versionName = "(.+?)"').Groups[1].Value
$pcVersion = [regex]::Match((Get-Content "$PSScriptRoot\pc\src\AssemblyInfo.cs" -Raw), 'InformationalVersion\("(.+?)"').Groups[1].Value
if ($version -ne $pcVersion) { throw "Versions differ: the Android app is $version and the PC app is $pcVersion." }

$isNew = -not (Test-Path $Keystore)
$askForPassword = -not $env:PADORU_KEY_PASSWORD
try {
    if ($askForPassword) {
        if ($isNew) { Write-Host 'Creating your signing key. Choose a password of at least 6 characters.' }
        $env:PADORU_KEY_PASSWORD = (New-Object PSCredential 'key', (Read-Host 'Signing key password' -AsSecureString)).GetNetworkCredential().Password
        if ($isNew) {
            $again = (New-Object PSCredential 'key', (Read-Host 'Type it again' -AsSecureString)).GetNetworkCredential().Password
            if ($again -cne $env:PADORU_KEY_PASSWORD) { throw "The passwords don't match." }
        }
    }
    if ($isNew) {
        $keytool = @("$env:JAVA_HOME\bin\keytool.exe", "$env:ProgramFiles\Android\Android Studio\jbr\bin\keytool.exe") +
            @(Get-ChildItem "$env:ProgramFiles\Java\*\bin\keytool.exe" -ErrorAction SilentlyContinue | ForEach-Object FullName) |
            Where-Object { Test-Path $_ } | Select-Object -First 1
        if (-not $keytool) { throw "Couldn't find keytool. Install a JDK or set JAVA_HOME." }
        New-Item -ItemType Directory -Force (Split-Path $Keystore) | Out-Null
        & $keytool -genkeypair -keystore $Keystore -alias padoru -keyalg RSA -keysize 4096 -validity 10000 `
            -dname 'CN=Padoru' -storepass:env PADORU_KEY_PASSWORD
        if ($LASTEXITCODE) { throw "Couldn't create the signing key." }
    }

    & powershell -NoProfile -ExecutionPolicy Bypass -File "$PSScriptRoot\pc\build.ps1"
    if ($LASTEXITCODE) { throw 'The PC app failed to build. If Padoru.exe is open, close it and try again.' }

    $env:PADORU_KEYSTORE = $Keystore
    & "$PSScriptRoot\android\gradlew.bat" -p "$PSScriptRoot\android" --no-build-cache --rerun-tasks :core:test :app:assembleRelease --console=plain -q
    if ($LASTEXITCODE) { throw 'The Android app failed to build. Check the signing key password.' }
}
finally {
    Remove-Item Env:\PADORU_KEYSTORE -ErrorAction SilentlyContinue
    if ($askForPassword) { Remove-Item Env:\PADORU_KEY_PASSWORD -ErrorAction SilentlyContinue }
}

$out = "$PSScriptRoot\release"
New-Item -ItemType Directory -Force $out | Out-Null
Copy-Item "$PSScriptRoot\android\app\build\outputs\apk\release\app-release.apk" "$out\Padoru-v$version.apk"
Copy-Item "$PSScriptRoot\pc\build\Padoru.exe" "$out\Padoru-v$version.exe"
Write-Host "`nReady to upload as v${version}:"
Get-ChildItem "$out\Padoru-v$version.*" | ForEach-Object { Write-Host "  $($_.FullName)" }
if ($isNew) { Write-Host "`nBack up your new signing key, along with its password: $Keystore" }
