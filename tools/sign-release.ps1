# Signs the release builds for a store. Asks for the password; it is never shown or saved.
# The first run makes the signing key. Keep pashe-release.jks and its password somewhere safe:
# without them no update of the app can ever be published.
param(
    [string]$Jdk = "C:\Program Files\Android\Android Studio\jbr\bin"
)
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
$key = Join-Path $root "pashe-release.jks"
$out = Join-Path $root "app\release"
$apk = Join-Path $root "app\build\outputs\apk\release\app-release-unsigned.apk"
$aab = Join-Path $root "app\build\outputs\bundle\release\app-release.aab"

$sdk = (Get-Content (Join-Path $root "local.properties") | Where-Object { $_ -match "^sdk\.dir=" }) -replace "^sdk\.dir=", ""
$sdk = $sdk.Replace("\:", ":").Replace("\\", "\")
$tools = (Get-ChildItem (Join-Path $sdk "build-tools") -Directory | Sort-Object { [version]($_.Name -replace "-.*", "") } | Select-Object -Last 1).FullName

foreach ($f in $apk, $aab) { if (-not (Test-Path $f)) { throw "Not built yet: $f" } }

function Read-Password($text) {
    $secure = Read-Host $text -AsSecureString
    [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure))
}
function Assert-Done($what) { if ($LASTEXITCODE -ne 0) { throw "$what failed" } }

try {
    if (Test-Path $key) {
        $env:PASHE_PASS = Read-Password "Password of the signing key"
    } else {
        Write-Host "A new signing key is made. Choose a password of at least 8 characters (English letters and digits)."
        $env:PASHE_PASS = Read-Password "New password"
        if ($env:PASHE_PASS.Length -lt 8) { throw "The password is too short" }
        if ($env:PASHE_PASS -cne (Read-Password "The same password again")) { throw "The passwords differ" }
        & "$Jdk\keytool.exe" "-J-Duser.language=en" -genkeypair -keystore $key -storetype PKCS12 -alias pashe -keyalg RSA -keysize 4096 `
            -validity 10950 -dname "CN=Pashe VPN" -storepass:env PASHE_PASS
        Assert-Done "Making the key"
    }
    New-Item -ItemType Directory -Force $out | Out-Null
    $env:JAVA_HOME = Split-Path $Jdk -Parent

    $name = (& "$tools\aapt2.exe" dump badging $apk | Select-String "versionName='([^']+)'").Matches[0].Groups[1].Value
    $apkOut = Join-Path $out "pashe-vpn-$name.apk"
    $aabOut = Join-Path $out "pashe-vpn-$name.aab"

    $aligned = Join-Path $out "aligned.tmp"
    & "$tools\zipalign.exe" -f -p 4 $apk $aligned
    Assert-Done "Aligning"
    & "$tools\apksigner.bat" sign --v4-signing-enabled false --ks $key --ks-key-alias pashe --ks-pass env:PASHE_PASS --out $apkOut $aligned
    Assert-Done "Signing the APK"
    Remove-Item $aligned
    & "$tools\apksigner.bat" verify $apkOut
    Assert-Done "Checking the APK"

    & "$Jdk\jarsigner.exe" "-J-Duser.language=en" -keystore $key -storepass:env PASHE_PASS -sigalg SHA256withRSA -digestalg SHA-256 `
        -signedjar $aabOut $aab pashe | Out-Null
    Assert-Done "Signing the bundle"
    & "$Jdk\jarsigner.exe" -verify $aabOut | Out-Null
    Assert-Done "Checking the bundle"

    Write-Host ""
    Write-Host "DONE. Signed files:" -ForegroundColor Green
    Write-Host "  $apkOut"
    Write-Host "  $aabOut"
    Write-Host "Back up this file and remember its password: $key" -ForegroundColor Yellow
} finally {
    Remove-Item Env:PASHE_PASS -ErrorAction SilentlyContinue
}
