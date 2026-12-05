$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$buildTools = Join-Path $sdk 'build-tools\34.0.0'
$androidJar = Join-Path $sdk 'platforms\android-35\android.jar'
$out = Join-Path $root 'out'
$dist = Join-Path $root 'dist'
$keystore = Join-Path $root 'debug.keystore'

foreach ($tool in @(
        (Join-Path $buildTools 'aapt2.exe'),
        (Join-Path $buildTools 'd8.bat'),
        (Join-Path $buildTools 'apksigner.bat'),
        $androidJar)) {
    if (-not (Test-Path $tool)) {
        throw "Missing build tool: $tool"
    }
}

Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $out, $dist | Out-Null
New-Item -ItemType Directory -Force (Join-Path $out 'classes') | Out-Null
New-Item -ItemType Directory -Force (Join-Path $out 'dex') | Out-Null

$manifest = Join-Path $root 'app\src\main\AndroidManifest.xml'
$resDir = Join-Path $root 'app\src\main\res'
$resZip = Join-Path $out 'res.zip'
$baseApk = Join-Path $out 'base.apk'

Write-Host '[1/5] compile resources'
& (Join-Path $buildTools 'aapt2.exe') compile --dir $resDir -o $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

Write-Host '[2/5] link apk'
& (Join-Path $buildTools 'aapt2.exe') link -o $baseApk -I $androidJar `
    --manifest $manifest `
    --min-sdk-version 24 --target-sdk-version 33 `
    --version-code 1 --version-name 1.0 `
    $resZip
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Write-Host '[3/5] compile java'
$javaFiles = Get-ChildItem (Join-Path $root 'app\src\main\java') -Recurse -Filter *.java |
    ForEach-Object { $_.FullName }
& javac -encoding UTF-8 -source 8 -target 8 -classpath $androidJar `
    -d (Join-Path $out 'classes') $javaFiles
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

Write-Host '[4/5] dex and package'
$classFiles = Get-ChildItem (Join-Path $out 'classes') -Recurse -Filter *.class |
    ForEach-Object { $_.FullName }
& (Join-Path $buildTools 'd8.bat') --lib $androidJar --min-api 24 `
    --output (Join-Path $out 'dex') $classFiles
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($baseApk, 'Update')
$existing = $zip.GetEntry('classes.dex')
if ($existing) { $existing.Delete() }
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
    $zip, (Join-Path $out 'dex\classes.dex'), 'classes.dex') | Out-Null
$zip.Dispose()

Write-Host '[5/6] zipalign'
# 4 字节对齐；resources.arsc 必须未压缩且对齐，否则 Android 11+ / HarmonyOS 直接判为无效安装包
# 用 Start-Process 传参数组，避免 PowerShell 直接调用时静默丢参
$zipalign = "$buildTools\zipalign.exe"
$alignedPath = "$out\base-aligned.apk"
$alignProc = Start-Process -FilePath $zipalign -NoNewWindow -Wait -PassThru `
    -ArgumentList @('-f', '-p', '4', $baseApk, $alignedPath)
if ($alignProc.ExitCode -ne 0 -or -not (Test-Path $alignedPath)) { throw 'zipalign failed' }
$checkProc = Start-Process -FilePath $zipalign -NoNewWindow -Wait -PassThru `
    -ArgumentList @('-c', '4', $alignedPath)
if ($checkProc.ExitCode -ne 0) { throw 'zipalign check failed' }
Write-Host 'alignment ok'

Write-Host '[6/6] sign'
if (-not (Test-Path $keystore)) {
    & keytool -genkeypair -v -keystore $keystore -storepass android `
        -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 `
        -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }
}
$apk = Join-Path $dist 'ai-kb-agent.apk'
Remove-Item $apk -Force -ErrorAction SilentlyContinue
& (Join-Path $buildTools 'apksigner.bat') sign `
    --ks $keystore --ks-pass pass:android --key-pass pass:android `
    --min-sdk-version 21 `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
    --out $apk (Join-Path $out 'base-aligned.apk')
if ($LASTEXITCODE -ne 0) { throw 'apksigner sign failed' }
& (Join-Path $buildTools 'apksigner.bat') verify -v --print-certs $apk | Select-Object -First 6 | Out-Host

Write-Host "APK generated: $apk"
