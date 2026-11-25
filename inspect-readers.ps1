param(
    [string]$Adb = 'adb',
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Serial,
    [int]$AndroidUser = 0
)
$ErrorActionPreference = 'Stop'
# Windows PowerShell 5.1 also needs to stop on failed native commands.
$PSNativeCommandUseErrorActionPreference = $false
if (!$Sdk) { $Sdk = Join-Path $env:USERPROFILE 'AppData/Local/Android/sdk' }
if ($Adb -eq 'adb' -and !(Get-Command adb -ErrorAction SilentlyContinue)) {
    $Adb = Join-Path $Sdk 'platform-tools/adb.exe'
}
$dexdump = Join-Path $Sdk 'build-tools/36.0.0/dexdump.exe'
if (!(Test-Path -LiteralPath $dexdump -PathType Leaf)) {
    throw "dexdump.exe not found: $dexdump"
}
$device = if ($Serial) { @('-s', $Serial) } else { @() }
& $Adb @device get-state
if ($LASTEXITCODE -ne 0) { throw 'ADB could not connect to an authorized Android device.' }
$installed = & $Adb @device shell pm list packages --user $AndroidUser
if ($LASTEXITCODE -ne 0) { throw 'ADB could not list installed packages.' }
$packages = $installed | ForEach-Object { $_ -replace '^package:', '' } | Where-Object {
    $_ -match '^(org\.geometerplus\.zlibrary\.ui\.android|org\.readera|com\.reader\.books)(\.[a-zA-Z0-9_]+)*$'
}
if (!$packages) { throw 'FBReader, eBoox and ReadEra packages were not found.' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
foreach ($package in $packages) {
    $destination = Join-Path $PSScriptRoot "reference-apks/$package"
    New-Item -ItemType Directory -Path $destination -Force | Out-Null
    $paths = & $Adb @device shell pm path --user $AndroidUser $package
    if ($LASTEXITCODE -ne 0) { throw "ADB could not locate APKs for $package." }
    foreach ($line in $paths) {
        if ($line -notmatch '^package:(/.+\.apk)$') { continue }
        $remote = $Matches[1]
        $name = ($remote -split '/')[-1]
        $apk = Join-Path $destination $name
        & $Adb @device pull $remote $apk
        if ($LASTEXITCODE -ne 0) { throw "ADB could not pull $remote." }
        $archive = [System.IO.Compression.ZipFile]::OpenRead($apk)
        try {
            foreach ($entry in $archive.Entries) {
                if ($entry.FullName -notmatch '^classes\d*\.dex$') { continue }
                $dex = Join-Path $destination "$name-$($entry.Name)"
                [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $dex, $true)
                & $dexdump -d $dex > "$dex.txt"
                if ($LASTEXITCODE -ne 0) { throw "dexdump failed for $dex." }
            }
        } finally { $archive.Dispose() }
    }
}
Write-Output "Saved APKs and DEX dumps to $PSScriptRoot\reference-apks"
