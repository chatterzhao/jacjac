# Install the Android SDK on Windows: cmdline-tools + platform-tools + emulator + platform 34 + x86_64 image.
# ASCII only: Windows PowerShell 5.1 reads .ps1 as ANSI when there is no BOM, and CJK comments break the parser.
# Artifacts land in D:\Android\sdk (machine-level tooling, like D:\jdk17; never inside the repo).
param(
    [string]$Sdk = 'D:\Android\sdk',
    [string]$Dl = 'D:\Android\dl'
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

New-Item -ItemType Directory -Force -Path $Sdk, $Dl | Out-Null

$env:JAVA_HOME = 'D:\jdk17'
$env:ANDROID_SDK_ROOT = $Sdk
$env:ANDROID_HOME = $Sdk

function Step($m) { Write-Host "==> $m" }

$Zip = Join-Path $Dl 'commandlinetools.zip'
if (-not (Test-Path $Zip)) {
    Step 'download cmdline-tools (~143 MB)'
    Invoke-WebRequest -UseBasicParsing -OutFile $Zip -Uri 'https://dl.google.com/android/repository/commandlinetools-win-13114758_latest.zip'
} else {
    Step 'cmdline-tools already downloaded'
}

$SdkMgr = Join-Path $Sdk 'cmdline-tools\latest\bin\sdkmanager.bat'
if (-not (Test-Path $SdkMgr)) {
    Step 'unzip cmdline-tools'
    $tmp = Join-Path $Dl 'x'
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
    Expand-Archive -Path $Zip -DestinationPath $tmp -Force
    $inner = Get-ChildItem $tmp -Directory | Select-Object -First 1
    New-Item -ItemType Directory -Force -Path (Join-Path $Sdk 'cmdline-tools') | Out-Null
    Move-Item $inner.FullName (Join-Path $Sdk 'cmdline-tools\latest')
    Remove-Item -Recurse -Force $tmp
}

Step 'accept licenses'
$yes = ("y`n" * 60)
$yes | & $SdkMgr --sdk_root=$Sdk --licenses 2>&1 | Select-Object -Last 3

Step 'install platform-tools / emulator / platform-34 / build-tools-34 / system image x86_64'
& $SdkMgr --sdk_root=$Sdk 'platform-tools' 'emulator' 'platforms;android-34' 'build-tools;34.0.0' 'system-images;android-34;google_apis;x86_64' 2>&1 | Select-Object -Last 12

Step 'done. contents:'
Get-ChildItem $Sdk | Select-Object Name
& (Join-Path $Sdk 'platform-tools\adb.exe') version
