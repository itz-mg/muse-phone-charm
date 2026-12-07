<#
.SYNOPSIS
    Builds the Muse Phone (muse-phone-charm) debug APK.

.DESCRIPTION
    Runs the Gradle wrapper to assemble the debug APK (and optionally the
    debug test APK and JVM unit tests). Verifies that the required JDK 17
    and Android SDK are available before building, and prints the path to
    the resulting APK on success.

.EXAMPLE
    .\build-apk.ps1
    Builds the debug APK.

.EXAMPLE
    .\build-apk.ps1 -Clean
    Cleans first, then builds.

.EXAMPLE
    .\build-apk.ps1 -SkipTests
    Skips the JVM unit tests and androidTest APK.
#>
param(
    [switch]$Clean,
    [switch]$SkipTests,
    [string]$SdkDir = $env:ANDROID_HOME
)

$ErrorActionPreference = "Stop"

function Write-Step {
    param([string]$Message)
    Write-Host "`n==> $Message" -ForegroundColor Cyan
}

function Fail {
    param([string]$Message)
    Write-Host "ERROR: $Message" -ForegroundColor Red
    exit 1
}

# --- Resolve project root (script directory) ---
$ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ProjectRoot

# --- Check Java ---
Write-Step "Checking Java installation"
$javaCmd = Get-Command java -ErrorAction SilentlyContinue
if (-not $javaCmd) {
    Fail "Java is not on PATH. Install JDK 17 (https://adoptium.net/) and add it to PATH."
}
$javaVersion = (& java -version 2>&1 | Out-String)
if ($javaVersion -notmatch '"17\.') {
    Write-Host "Warning: JDK 17 is recommended. Detected: $javaVersion" -ForegroundColor Yellow
} else {
    Write-Host "Java OK: $($javaVersion.Trim())"
}

# --- Resolve Android SDK ---
Write-Step "Resolving Android SDK"
if (-not $SdkDir) {
    # Common default locations on Windows
    $candidates = @(
        "$env:LOCALAPPDATA\Android\Sdk",
        "$env:USERPROFILE\AppData\Local\Android\Sdk",
        "C:\Android\Sdk"
    )
    foreach ($c in $candidates) {
        if (Test-Path $c) { $SdkDir = $c; break }
    }
}
if (-not $SdkDir -or -not (Test-Path $SdkDir)) {
    Fail "Android SDK not found. Set ANDROID_HOME or pass -SdkDir <path>."
}
Write-Host "Android SDK: $SdkDir"

# Write local.properties if missing (Gradle reads sdk.dir from it)
$localProps = Join-Path $ProjectRoot "local.properties"
if (-not (Test-Path $localProps)) {
    "sdk.dir=$($SdkDir -replace '\\','\\')" | Set-Content -Path $localProps -Encoding ASCII
    Write-Host "Created local.properties"
}

# --- Gradle wrapper ---
$gradlew = Join-Path $ProjectRoot "gradlew.bat"
if (-not (Test-Path $gradlew)) {
    Fail "gradlew.bat not found. Are you in the project root?"
}

# --- Build tasks ---
$tasks = @(":app:assembleDebug")
if (-not $SkipTests) {
    $tasks += ":app:assembleDebugAndroidTest"
    $tasks += ":app:testDebugUnitTest"
}

if ($Clean) {
    Write-Step "Cleaning previous build"
    & $gradlew clean
    if ($LASTEXITCODE -ne 0) { Fail "Gradle clean failed." }
}

Write-Step "Building APK (tasks: $($tasks -join ', '))"
& $gradlew @tasks
if ($LASTEXITCODE -ne 0) {
    Fail "Gradle build failed. See output above."
}

# --- Result ---
$apkPath = Join-Path $ProjectRoot "app\build\outputs\apk\debug\app-debug.apk"
if (Test-Path $apkPath) {
    $apk = Get-Item $apkPath
    Write-Host "`nBUILD SUCCESSFUL" -ForegroundColor Green
    Write-Host "APK: $($apk.FullName)"
    Write-Host "Size: $([math]::Round($apk.Length / 1MB, 2)) MB"
    Write-Host "Modified: $($apk.LastWriteTime)"
} else {
    Fail "Build reported success but APK not found at $apkPath"
}
"