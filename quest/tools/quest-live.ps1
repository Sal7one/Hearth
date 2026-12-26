# Run with -Install only after you have accepted USB debugging on your Quest.
[CmdletBinding()]
param(
    [ValidateSet('connected','offline')][string]$Edition = 'connected',
    [switch]$Development,
    [switch]$Install,
    [switch]$ToolsOnly
)
$ErrorActionPreference = 'Stop'
$adb = $null
foreach ($root in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk", "$env:USERPROFILE\AppData\Local\Android\Sdk")) {
    if (!$root) { continue }
    $candidate = Join-Path $root 'platform-tools\adb.exe'
    if (Test-Path -LiteralPath $candidate -PathType Leaf) { $adb = $candidate; break }
}
if (!$adb) { $adb = (Get-Command adb.exe -ErrorAction Stop).Source }
& $adb version
if ($LASTEXITCODE) { throw 'Could not run Android platform tools.' }
if ($ToolsOnly) { return }

$rows = @(& $adb devices -l | Where-Object { $_ -match '^\S+\s+(device|unauthorized|offline)(\s|$)' })
if ($LASTEXITCODE) { throw 'ADB could not list devices.' }
if (!$rows.Count) { throw 'No device. Check Developer Mode, the Windows driver and a USB data cable.' }
if ($rows.Count -ne 1) { throw 'Connect just one Quest over USB. Disconnect other Android devices and emulators.' }
$fields = $rows[0] -split '\s+'
if ($fields[1] -eq 'unauthorized') { throw 'Put on the headset and accept Allow USB debugging for this PC. Then retry.' }
if ($fields[1] -ne 'device' -or $fields[0] -notmatch '^[A-Za-z0-9_-]+$') { throw 'Use a direct USB connection to a ready headset.' }
$serial = $fields[0]
$model = (& $adb -s $serial shell getprop ro.product.model | Out-String).Trim()
if ($LASTEXITCODE -or $model -notmatch '^(Meta )?Quest 3S?$') { throw 'Expected a Quest 3 or Quest 3S. No install attempted.' }
Write-Output "$model is authorized on this PC."
if (!$Install) { return }

$version = if ($Development) { '0.7.0-dev' } else { '0.6.0' }
$drop = Join-Path $PSScriptRoot "..\..\build\quest-$version"
$name = "hearth-quest-$version-$Edition-debug.apk"
$apk = Join-Path $drop $name
$digest = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
if ((Get-Content -LiteralPath (Join-Path $drop 'SHA256SUMS')) -notcontains "$digest  $name") {
    throw 'Unexpected APK checksum. No install attempted.'
}
$package = 'com.sal7one.hearth.quest'
if ($Edition -eq 'connected') { $package += '.connected' }
& $adb -s $serial install -r $apk
if ($LASTEXITCODE) { throw 'Install failed. Check available storage or the installed signature. Existing data was not cleared.' }
& $adb -s $serial shell am start -W -n "$package/com.sal7one.hearth.quest.HearthQuestActivity"
if ($LASTEXITCODE) { throw 'Open Hearth Quest in the headset library.' }
Write-Output 'Open Listen. Choose Spanish, Hearth, SMaLL-100 and Face follow. Enable Head aim for hands-free Start and Stop.'
