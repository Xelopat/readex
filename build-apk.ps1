param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Jdk = $env:JAVA_HOME,
    [string]$Kotlin,
    [string]$DebugKeystore,
    [switch]$Website
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$Sdk) { $Sdk = Join-Path $env:USERPROFILE 'AppData/Local/Android/sdk' }
if (!$Jdk) { $Jdk = 'C:/Program Files/Android/Android Studio/jbr' }
if (!$Kotlin) { $Kotlin = 'C:/Program Files/Android/Android Studio/plugins/Kotlin/kotlinc' }
$kotlinRuntime = Join-Path $Kotlin 'lib/kotlin-stdlib.jar'
if (!(Test-Path -LiteralPath "$Kotlin/lib/kotlin-compiler.jar") -or !(Test-Path -LiteralPath $kotlinRuntime)) {
    throw 'Use -Kotlin to specify the Kotlin compiler directory from Android Studio.'
}
$env:JAVA_HOME = $Jdk
$env:Path = (Join-Path $Jdk 'bin') + ';' + $env:Path
$tools = Join-Path $Sdk 'build-tools/36.0.0'
$android = Join-Path $Sdk 'platforms/android-36/android.jar'
$src = Join-Path $PSScriptRoot 'app/src/main'
$pen = Join-Path $PSScriptRoot 'third_party/spen-remote-open'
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
$apkName = 'pochitay.apk'
if ($Website) { $apkName = 'pochitay-website.apk' }
$gradle = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'app/build.gradle') -Raw
$codeMatch = [regex]::Match($gradle, '(?m)^\s*versionCode\s+(\d+)\s*$')
$nameMatch = [regex]::Match($gradle, "(?m)^\s*versionName\s+'([0-9]+(?:\.[0-9]+)+)'\s*$")
if (!$codeMatch.Success -or !$nameMatch.Success) { throw 'APK version is missing from app/build.gradle.' }
$versionCode = [int]$codeMatch.Groups[1].Value
$versionName = $nameMatch.Groups[1].Value
$classes = Join-Path $work 'classes'
$generated = Join-Path $work 'generated'
$aidlGenerated = Join-Path $work 'aidl'
New-Item -ItemType Directory -Force $classes,$out,$generated,$aidlGenerated,$signing | Out-Null
& "$tools/aapt2.exe" compile --dir "$src/res" -o "$work/resources.zip"
[xml]$manifest = Get-Content "$src/AndroidManifest.xml" -Raw
$manifest.DocumentElement.SetAttribute('package', 'ru.readex.reader')
$manifest.Save("$work/AndroidManifest.xml")
& "$tools/aapt2.exe" link -I $android --manifest "$work/AndroidManifest.xml" --java $generated --min-sdk-version 26 --target-sdk-version 36 --version-code $versionCode --version-name $versionName -o "$work/resources.apk" "$work/resources.zip"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apk = [System.IO.Compression.ZipFile]::Open("$work/resources.apk", 'Update')
try {
    foreach ($assetDir in @("$src/assets", "$pen/assets")) {
        $assetRoot = (Resolve-Path $assetDir).Path
        foreach ($asset in Get-ChildItem -LiteralPath $assetRoot -Recurse -File) {
            # APK entries consistently use forward slashes, including on Windows.
            $relative = $asset.FullName.Substring($assetRoot.Length + 1).Replace('\', '/')
            [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apk, $asset.FullName, "assets/$relative")
        }
    }
} finally {
    $apk.Dispose()
}
$aidlRoot = (Resolve-Path "$pen/aidl").Path
$aidlSources = (Get-ChildItem $aidlRoot -Recurse -Filter '*.aidl').FullName
& "$tools/aidl.exe" --lang=java --min_sdk_version=26 "--include=$aidlRoot" "--out=$aidlGenerated" @aidlSources
$aidlJava = (Get-ChildItem $aidlGenerated -Recurse -Filter '*.java').FullName
$kotlinSources = (Get-ChildItem "$pen/java" -Recurse -Filter '*.kt').FullName
$kotlinClasspath = @($android, $kotlinRuntime) -join [IO.Path]::PathSeparator
& "$Jdk/bin/java.exe" -cp "$Kotlin/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect `
    -jvm-target 11 -classpath $kotlinClasspath -d $classes @kotlinSources @aidlJava
$sources = (Get-ChildItem @("$src/java", $generated) -Recurse -Filter '*.java').FullName + $aidlJava
$javaClasspath = @($kotlinClasspath, $classes) -join [IO.Path]::PathSeparator
& "$Jdk/bin/javac.exe" --release 11 -encoding UTF-8 -classpath $javaClasspath -d $classes @sources
& "$Jdk/bin/jar.exe" cf "$work/classes.jar" -C $classes .
& "$tools/d8.bat" --min-api 26 --lib $android --output $work "$work/classes.jar" $kotlinRuntime
& "$Jdk/bin/jar.exe" uf "$work/resources.apk" -C $work classes.dex
$ndk = Join-Path $Sdk 'ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64'
$abis = [ordered]@{'arm64-v8a'='aarch64';'armeabi-v7a'='armv7a';'x86_64'='x86_64';'x86'='i686'}
foreach ($abi in $abis.Keys) {
    New-Item -ItemType Directory -Force "$work/lib/$abi" | Out-Null
    & "$ndk/bin/clang.exe" "--target=$($abis[$abi])-linux-android26".Replace('armv7a-linux-android','armv7a-linux-androideabi') "--sysroot=$ndk/sysroot" -O2 -shared -fPIC -DCHM_USE_PREAD "-I$src/cpp/chmlib" "$src/cpp/readex_chm.c" "$src/cpp/chmlib/chm_lib.c" "$src/cpp/chmlib/lzx.c" -o "$work/lib/$abi/libreadex_chm.so"
}
& "$Jdk/bin/jar.exe" uf "$work/resources.apk" -C $work lib
& "$tools/zipalign.exe" -f 4 "$work/resources.apk" "$work/aligned.apk"
if (!$DebugKeystore -and !(Test-Path -LiteralPath $keystore)) {
    & "$Jdk/bin/keytool.exe" -genkeypair -keystore $keystore -storepass android -keypass android -alias $keyAlias -dname 'CN=Readex Debug' -keyalg RSA -keysize 2048 -validity 3650
}
& "$tools/apksigner.bat" sign --ks $keystore --ks-key-alias $keyAlias --ks-pass pass:android --key-pass pass:android --out "$work/signed.apk" "$work/aligned.apk"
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
$metadata = if ($Website) { 'pochitay-release.json' } else { 'pochitay-test.json' }
$releaseJson | Set-Content -Encoding utf8 -NoNewline -LiteralPath "$out/$metadata"
Write-Output "$out/$apkName"
