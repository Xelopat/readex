# Bundle only the worker. Android WebView may not serve submodule requests from workers.
$ErrorActionPreference='Stop'
$assets=Join-Path $PSScriptRoot '../app/src/main/assets'
npx --yes esbuild@0.25.12 "$assets/rar-worker.js" --bundle --format=iife --target=chrome80 --minify --legal-comments=inline --banner:js="/* bitjs (MIT), see vendor/bitjs/LICENSE. Rebuild with tools/build-rar-worker.ps1. */" --outfile="$assets/rar-bundle.js"
if($LASTEXITCODE){throw 'RAR worker bundle failed'}
