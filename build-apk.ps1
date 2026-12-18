param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$Gradle,
    [string]$DebugKeystore,
    [switch]$Website
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$Sdk) { $Sdk = Join-Path $env:USERPROFILE 'AppData/Local/Android/sdk' }
if (!$Jdk) { $Jdk = 'C:/Program Files/Android/Android Studio/jbr' }
$env:JAVA_HOME = $Jdk
$env:Path = (Join-Path $Jdk 'bin') + ';' + $env:Path
$tools = Join-Path $Sdk 'build-tools/36.0.0'
$src = Join-Path $PSScriptRoot 'app/src/main'
$signing = Join-Path $PSScriptRoot 'build/sdk'
$keystore = Join-Path $signing 'readex-debug.jks'
$keyAlias = 'readex'
if ($DebugKeystore) {
    $keystore = (Get-Item -LiteralPath $DebugKeystore).FullName
    $keyAlias = 'androiddebugkey'
}
if ($Website -and ($DebugKeystore -or !(Test-Path -LiteralPath $keystore -PathType Leaf))) {
    throw 'Website builds require the existing website keystore. Refusing to substitute or create a key.'
}
$work = Join-Path $PSScriptRoot 'build/sdk-open-spen'
$out = Join-Path $PSScriptRoot 'build/outputs'
$apkName = 'tapex.apk'
if ($Website) { $apkName = 'tapex-website.apk' }
$buildConfig = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'app/build.gradle') -Raw
$codeMatch = [regex]::Match($buildConfig, '(?m)^\s*versionCode\s+(\d+)\s*$')
$nameMatch = [regex]::Match($buildConfig, "(?m)^\s*versionName\s+'([0-9]+(?:\.[0-9]+)+)'\s*$")
if (!$codeMatch.Success -or !$nameMatch.Success) { throw 'APK version is missing from app/build.gradle.' }
$versionCode = [int]$codeMatch.Groups[1].Value
$versionName = $nameMatch.Groups[1].Value
# Gradle merges Google Play services and OkHttp resources, manifests, and code.
if (!$Gradle) {
    $Gradle = (Get-Command gradle.bat -ErrorAction SilentlyContinue).Source
    if (!$Gradle) {
        $Gradle = (Get-ChildItem "$env:USERPROFILE/.gradle/wrapper/dists/gradle-9.4.1-bin" -Recurse -Filter gradle.bat -ErrorAction SilentlyContinue | Select-Object -First 1).FullName
    }
}
if (!$Gradle) { throw 'Specify Gradle 9.4.1 via -Gradle (path to gradle.bat).' }
$env:ANDROID_HOME = $Sdk
New-Item -ItemType Directory -Force $work,$out,$signing | Out-Null
& $Gradle -p $PSScriptRoot --console=plain --max-workers=4 '-Dorg.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8' :app:assembleRelease
if ($LASTEXITCODE) { throw 'Gradle failed.' }
$unsigned = Join-Path $PSScriptRoot 'app/build/outputs/apk/release/app-release-unsigned.apk'
# Preserve the classpath used by tests/reader/test-shelves.ps1.
& "$Jdk/bin/jar.exe" cf "$work/classes.jar" -C "$PSScriptRoot/app/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes" .
& "$tools/zipalign.exe" -c -P 16 4 $unsigned
if (!$DebugKeystore -and !(Test-Path -LiteralPath $keystore)) {
    & "$Jdk/bin/keytool.exe" -genkeypair -keystore $keystore -storepass android -keypass android -alias $keyAlias -dname 'CN=Readex Debug' -keyalg RSA -keysize 2048 -validity 3650
}
& "$tools/apksigner.bat" sign --ks $keystore --ks-key-alias $keyAlias --ks-pass pass:android --key-pass pass:android --out "$work/signed.apk" $unsigned
$signer = & "$tools/apksigner.bat" verify --print-certs "$work/signed.apk"
if ($LASTEXITCODE -ne 0) { throw 'Signature verification failed' }
if ($Website) {
    $source = Get-Content -Raw -LiteralPath "$src/java/ru/readex/reader/AppUpdates.java"
    $expected = [regex]::Match($source, 'SITE_SIGNER = "([0-9a-f]{64})"').Groups[1].Value
    if (!$expected -or !($signer -match "certificate SHA-256 digest: $expected$")) { throw 'Wrong website signing key' }
}
Copy-Item -LiteralPath "$work/signed.apk" -Destination "$out/$apkName" -Force
if (Test-Path -LiteralPath "$work/signed.apk.idsig") {
    Copy-Item -LiteralPath "$work/signed.apk.idsig" -Destination "$out/$apkName.idsig" -Force
}
$notes = @{}
foreach ($locale in @{ en = 'values'; ru = 'values-ru' }.GetEnumerator()) {
    [xml]$strings = Get-Content -LiteralPath "$src/res/$($locale.Value)/strings.xml" -Raw -Encoding utf8
    $notes[$locale.Key] = @($strings.SelectNodes("/resources/string-array[@name='app_release_notes']/item") | ForEach-Object { $_.InnerText })
}
$releaseJson = @{ versionCode = $versionCode; versionName = $versionName; notes = $notes } | ConvertTo-Json -Depth 4
if ([Text.Encoding]::UTF8.GetByteCount($releaseJson) -gt 4096) { throw 'Release metadata exceeds 4096 UTF-8 bytes.' }
$metadata = if ($Website) { 'tapex-release.json' } else { 'tapex-test.json' }
$releaseJson | Set-Content -Encoding utf8 -NoNewline -LiteralPath "$out/$metadata"
Write-Output "$out/$apkName"
