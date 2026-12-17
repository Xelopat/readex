param(
    [string]$Sdk=$env:ANDROID_HOME,
    [string]$Jdk='C:/Program Files/Android/Android Studio/jbr',
    [string]$SigningDirectory="$env:USERPROFILE/.android/tapex-ocr"
)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$env:JAVA_HOME=$Jdk
$env:Path="$Jdk/bin;"+$env:Path
if(!$Sdk){$Sdk=Join-Path $env:LOCALAPPDATA 'Android/sdk'}
$tools="$Sdk/build-tools/36.0.0"
$android="$Sdk/platforms/android-36/android.jar"
$work="$PSScriptRoot/build/ocr"
$src="$PSScriptRoot/ocr"
$out="$PSScriptRoot/build/outputs/ocr"
$keystore="$SigningDirectory/module.p12"
$password="$SigningDirectory/store.pass"
if(!(Test-Path $keystore) -or !(Test-Path $password)){throw 'Missing Tapex OCR signing key or password file'}
New-Item -ItemType Directory -Force "$work/models","$work/classes","$work/res/drawable","$work/res/values","$work/res/mipmap-anydpi-v26",$out | Out-Null
function Get-PinnedOcrFile($uri,$path,$sha){
    if(!(Test-Path $path)){Invoke-WebRequest -Uri $uri -OutFile $path}
    if((Get-FileHash $path).Hash -ne $sha){throw "Unexpected content for $path"}
}
Get-PinnedOcrFile 'https://jitpack.io/cz/adaptech/tesseract4android/tesseract4android/4.9.0/tesseract4android-4.9.0.aar' "$work/engine.aar" 'BCE5D6413A1A5AE3D7240033FBBC851BA3217D0A08D9769400E17A077F42CB2A'
$models='https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/87416418657359cb625c412a48b6e1d6d41c29bd'
Get-PinnedOcrFile "$models/rus.traineddata" "$work/models/rus.traineddata" 'E16E5E036CCE1D9EC2B00063CF8B54472625B9E14D893A169E2B0DEDEB4DF225'
Get-PinnedOcrFile "$models/eng.traineddata" "$work/models/eng.traineddata" '7D4322BD2A7749724879683FC3912CB542F19906C83BCC1A52132556427170B2'
tar -xf "$work/engine.aar" -C $work classes.jar jni
foreach($file in 'drawable/pochitay_bookshelf_foreground.xml','values/pochitay_bookshelf_colors.xml','mipmap-anydpi-v26/pochitay_bookshelf.xml'){
    Copy-Item "$PSScriptRoot/app/src/main/res/$file" "$work/res/$file"
}
& "$tools/aapt2.exe" compile --dir "$work/res" -o "$work/icons.zip"
& "$tools/aapt2.exe" link -I $android --manifest "$src/AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 36 --version-code 1 --version-name 1.0 -A "$work/models" -o "$work/base.apk" "$work/icons.zip"
javac --release 11 -encoding UTF-8 -cp "$android;$work/classes.jar" -d "$work/classes" "$src/src/ru/readex/ocr/OcrProvider.java"
jar cf "$work/provider.jar" -C "$work/classes" .
& "$tools/d8.bat" --min-api 26 --lib $android --output $work "$work/provider.jar" "$work/classes.jar"
jar uf "$work/base.apk" -C $work classes.dex -C $src licenses
foreach($abi in 'arm64-v8a','armeabi-v7a','x86_64','x86'){
    $apk="$out/tapex-ocr-1-$abi.apk"
    New-Item -ItemType Directory -Force "$work/lib/$abi" | Out-Null
    Copy-Item "$work/jni/$abi/*.so" "$work/lib/$abi"
    Copy-Item "$work/base.apk" "$work/module.apk" -Force
    jar uf "$work/module.apk" -C $work "lib/$abi"
    & "$tools/zipalign.exe" -f -P 16 4 "$work/module.apk" "$work/aligned.apk"
    & "$tools/apksigner.bat" sign --ks $keystore --ks-key-alias tapex-ocr --ks-pass "file:$password" --out $apk "$work/aligned.apk"
    $cert=& "$tools/apksigner.bat" verify --print-certs $apk
    if(!($cert -match 'SHA-256 digest: 493c77dd7b25f64bd646c1c7daaf44e1c044a70bee918f26be7b662746905c86')){throw 'Wrong OCR signer'}
    Write-Output "$abi $((Get-Item $apk).Length) $((Get-FileHash $apk).Hash)"
}
