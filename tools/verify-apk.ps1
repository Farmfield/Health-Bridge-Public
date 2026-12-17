param(
    [string]$Apk = "app/build/outputs/apk/debug/app-debug.apk",
    [string]$Package = "se.farmfield.healthbridge.public",
    [string]$ExpectedSignerSha256 = "",
    [switch]$RequireExpectedSigner
)
$ErrorActionPreference = 'Stop'
$isWindowsHost = ($env:OS -eq 'Windows_NT')
$repoRoot = Split-Path $PSScriptRoot -Parent
$apkPath = if ([IO.Path]::IsPathRooted($Apk)) { $Apk } else { Join-Path $repoRoot $Apk }
$apkPath = (Resolve-Path -LiteralPath $apkPath).Path

$config = Get-Content -LiteralPath (Join-Path $repoRoot 'app/build.gradle.kts') -Raw
$versionName = [regex]::Match($config, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
$versionCode = [regex]::Match($config, 'versionCode\s*=\s*(\d+)').Groups[1].Value
$applicationId = [regex]::Match($config, 'applicationId\s*=\s*"([^"]+)"').Groups[1].Value
if ($applicationId -ne $Package) { throw "Gradle applicationId '$applicationId' does not match expected public package '$Package'." }
if ([string]::IsNullOrWhiteSpace($versionName) -or [string]::IsNullOrWhiteSpace($versionCode)) { throw 'Could not read versionName/versionCode from app/build.gradle.kts.' }

function Find-SdkRoot {
    if ($env:ANDROID_SDK_ROOT) { return $env:ANDROID_SDK_ROOT }
    if ($env:ANDROID_HOME) { return $env:ANDROID_HOME }
    $local = Join-Path $repoRoot 'local.properties'
    if (Test-Path -LiteralPath $local) {
        $match = [regex]::Match((Get-Content -LiteralPath $local -Raw), 'sdk\.dir\s*=\s*(.+)')
        if ($match.Success) { return $match.Groups[1].Value.Trim().Replace('\:', ':').Replace('\\', '\') }
    }
    if ($isWindowsHost) {
        if ($env:LOCALAPPDATA) { return (Join-Path $env:LOCALAPPDATA 'Android/Sdk') }
    } else {
        if ($env:HOME) { return (Join-Path $env:HOME 'Android/Sdk') }
    }
    throw 'Android SDK not found. Set ANDROID_SDK_ROOT or ANDROID_HOME.'
}
$sdkRoot = Find-SdkRoot
$buildToolsRoot = Join-Path $sdkRoot 'build-tools'
if (!(Test-Path -LiteralPath $buildToolsRoot)) { throw "Android build-tools not found under $sdkRoot." }
$buildTools = Get-ChildItem -LiteralPath $buildToolsRoot -Directory | Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (!$buildTools) { throw 'Android build tools not found.' }

function Resolve-Tool([string]$base) {
    $names = if ($isWindowsHost) { @("$base.exe", "$base.bat", $base) } else { @($base, "$base.bat", "$base.exe") }
    foreach ($name in $names) {
        $candidate = Join-Path $buildTools.FullName $name
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    return $null
}
$aapt = Resolve-Tool 'aapt'
if (!$aapt) { $aapt = Resolve-Tool 'aapt2' }
if (!$aapt) { throw 'aapt/aapt2 was not found in the Android build tools.' }
$apksigner = Resolve-Tool 'apksigner'
if (!$apksigner) { throw 'apksigner was not found in the Android build tools.' }

$badgingOutput = & $aapt dump badging $apkPath 2>&1
if ($LASTEXITCODE -ne 0) { throw "aapt could not read the APK: $($badgingOutput -join ' ')" }
$badging = ($badgingOutput | ForEach-Object { "$_" }) -join "`n"
if ($badging -cnotmatch "(?m)^application-label:'Health Bridge'\r?$") { throw 'Expected the installed app name to be Health Bridge.' }
$identityPattern = "package: name='$([regex]::Escape($Package))' versionCode='$versionCode' versionName='$([regex]::Escape($versionName))'"
if ($badging -notmatch $identityPattern) { throw "APK identity or version does not match the project. Expected: package: name='$Package' versionCode='$versionCode' versionName='$versionName'" }
if ($badging -notmatch "sdkVersion:'34'") { throw 'Unexpected minimum Android SDK (expected 34 / Android 14).' }
if ($badging -notmatch "targetSdkVersion:'35'") { throw 'Unexpected target Android SDK (expected 35).' }
if ($badging -match '(?m)^native-code:') { throw 'APK contains native-code ABIs; the public APK must be a universal pure-Java build.' }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($apkPath)
try {
    foreach ($entry in @('AndroidManifest.xml', 'classes.dex', 'resources.arsc')) {
        if (!$zip.GetEntry($entry)) { throw "Missing APK entry: $entry" }
    }
    $nativeEntries = @($zip.Entries | Where-Object { $_.FullName -match '^lib/' } | ForEach-Object { $_.FullName })
    if ($nativeEntries.Count -gt 0) { throw "APK contains native libraries (not universal): $($nativeEntries -join ', ')" }
} finally { $zip.Dispose() }

$signatureOutput = & $apksigner verify --verbose --print-certs $apkPath 2>&1
if ($LASTEXITCODE -ne 0) { throw "APK signature verification failed: $($signatureOutput -join ' ')" }
$signature = ($signatureOutput | ForEach-Object { "$_" }) -join "`n"
$signaturePlain = [regex]::Replace($signature, "`e\[[0-9;]*m", '')
if ($signaturePlain -notmatch 'Verifies') { throw 'apksigner did not confirm the signature.' }
$signerMatch = [regex]::Match($signaturePlain, '(?is)Signer\s*#?\s*1\b.*?SHA-?256\s+digest\s*:\s*([0-9a-fA-F:\s]+)')
$signerSha256 = if ($signerMatch.Success) {
    ([regex]::Replace($signerMatch.Groups[1].Value, '[^0-9a-fA-F]', '')).ToLowerInvariant()
} else { '' }
if ($signerSha256.Length -gt 64) { $signerSha256 = $signerSha256.Substring(0, 64) }
if ($RequireExpectedSigner -and [string]::IsNullOrWhiteSpace($ExpectedSignerSha256)) {
    throw 'Expected signer SHA-256 is required for release verification.'
}
if (![string]::IsNullOrWhiteSpace($ExpectedSignerSha256)) {
    $expected = ($ExpectedSignerSha256.Trim() -replace '[:\s]', '').ToLowerInvariant()
    if ($expected -notmatch '^[0-9a-f]{64}$') { throw 'Expected signer SHA-256 must be exactly 64 hexadecimal characters.' }
    if ([string]::IsNullOrEmpty($signerSha256) -and $signaturePlain.ToLowerInvariant().Contains($expected)) { $signerSha256 = $expected }
    if ([string]::IsNullOrEmpty($signerSha256)) { throw "Could not read the APK signing certificate. apksigner output: $signaturePlain" }
    if ($signerSha256 -ne $expected) { throw "APK signer $signerSha256 does not match the expected release signer $expected." }
}

[PSCustomObject]@{
    Package = $Package
    Version = $versionName
    VersionCode = [int]$versionCode
    MinSdk = 34
    TargetSdk = 35
    Universal = $true
    NativeCode = @()
    Bytes = (Get-Item -LiteralPath $apkPath).Length
    SHA256 = (Get-FileHash -LiteralPath $apkPath -Algorithm SHA256).Hash.ToLowerInvariant()
    SignatureVerified = $true
    SignerSha256 = $signerSha256
    ExpectedSignerMatched = if ($RequireExpectedSigner -or ![string]::IsNullOrWhiteSpace($ExpectedSignerSha256)) { $true } else { $null }
} | ConvertTo-Json
