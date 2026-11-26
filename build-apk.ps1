param(
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if (!$Sdk) { $Sdk = Join-Path $env:USERPROFILE 'AppData/Local/Android/sdk' }
if (!$Jdk) { $Jdk = 'C:/Program Files/Android/Android Studio/jbr' }
$env:JAVA_HOME = $Jdk
$env:Path = (Join-Path $Jdk 'bin') + ';' + $env:Path
$tools = Join-Path $Sdk 'build-tools/36.0.0'
$android = Join-Path $Sdk 'platforms/android-36/android.jar'
$src = Join-Path $PSScriptRoot 'app/src/main'
$work = Join-Path $PSScriptRoot 'build/sdk'
$out = Join-Path $PSScriptRoot 'build/outputs'
$classes = Join-Path $work 'classes'
$generated = Join-Path $work 'generated'
New-Item -ItemType Directory -Force $classes,$out,$generated | Out-Null
& "$tools/aapt2.exe" compile --dir "$src/res" -o "$work/resources.zip"
(Get-Content "$src/AndroidManifest.xml" -Raw).Replace('<manifest ', '<manifest package="ru.readex.reader" ') | Set-Content "$work/AndroidManifest.xml" -Encoding utf8
& "$tools/aapt2.exe" link -I $android --manifest "$work/AndroidManifest.xml" --java $generated --min-sdk-version 26 --target-sdk-version 35 --version-code 18 --version-name 0.12.1 -o "$work/resources.apk" "$work/resources.zip"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apk = [System.IO.Compression.ZipFile]::Open("$work/resources.apk", 'Update')
try {
    $assetRoot = (Resolve-Path "$src/assets").Path
    foreach ($asset in Get-ChildItem -LiteralPath $assetRoot -Recurse -File) {
        # APK entries consistently use forward slashes, including on Windows.
        $relative = $asset.FullName.Substring($assetRoot.Length + 1).Replace('\', '/')
        [void][System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apk, $asset.FullName, "assets/$relative")
    }
} finally {
    $apk.Dispose()
}
$sources = (Get-ChildItem "$src/java",$generated -Recurse -Filter '*.java').FullName
& "$Jdk/bin/javac.exe" --release 11 -encoding UTF-8 -classpath $android -d $classes @sources
$bytecode = (Get-ChildItem $classes -Recurse -Filter '*.class').FullName
& "$tools/d8.bat" --min-api 26 --lib $android --output $work @bytecode
& "$Jdk/bin/jar.exe" uf "$work/resources.apk" -C $work classes.dex
$ndk = Join-Path $Sdk 'ndk/28.2.13676358/toolchains/llvm/prebuilt/windows-x86_64'
$abis = [ordered]@{'arm64-v8a'='aarch64';'armeabi-v7a'='armv7a';'x86_64'='x86_64';'x86'='i686'}
foreach ($abi in $abis.Keys) {
    New-Item -ItemType Directory -Force "$work/lib/$abi" | Out-Null
    & "$ndk/bin/clang.exe" "--target=$($abis[$abi])-linux-android26".Replace('armv7a-linux-android','armv7a-linux-androideabi') "--sysroot=$ndk/sysroot" -O2 -shared -fPIC -DCHM_USE_PREAD "-I$src/cpp/chmlib" "$src/cpp/readex_chm.c" "$src/cpp/chmlib/chm_lib.c" "$src/cpp/chmlib/lzx.c" -o "$work/lib/$abi/libreadex_chm.so"
}
& "$Jdk/bin/jar.exe" uf "$work/resources.apk" -C $work lib
& "$tools/zipalign.exe" -f 4 "$work/resources.apk" "$work/aligned.apk"
$keystore = "$work/readex-debug.jks"
if (!(Test-Path -LiteralPath $keystore)) {
    & "$Jdk/bin/keytool.exe" -genkeypair -keystore $keystore -storepass android -keypass android -alias readex -dname 'CN=Readex Debug' -keyalg RSA -keysize 2048 -validity 3650
}
& "$tools/apksigner.bat" sign --ks $keystore --ks-pass pass:android --key-pass pass:android --out "$out/Readex.apk" "$work/aligned.apk"
& "$tools/apksigner.bat" verify "$out/Readex.apk"
Write-Output "$out/Readex.apk"
