<#
.SYNOPSIS
    Builds the Muse Phone (muse-phone-charm) debug APK.

.DESCRIPTION
    Runs the Gradle wrapper to assemble the debug APK and JVM unit tests.
    The legacy Android instrumentation suite is intentionally excluded:
    it still targets the removed Rabbit side-button accessibility service.
    Verifies that a compatible JDK
    (17-25; Gradle 9.5.1 runs on Java 25, bytecode is still emitted at
    Java 17 for Android compatibility) and the Android SDK are available
    before building, and prints the path to the resulting APK on success.

.EXAMPLE
    .\build-apk.ps1
    Builds the debug APK using JAVA_HOME / PATH.

.EXAMPLE
    .\build-apk.ps1 -JavaHome "C:\Program Files\Eclipse Adoptium\jdk-25.0.1.8-hotspot"
    Builds using a specific JDK (e.g. Java 25) without changing system PATH.

.EXAMPLE
    .\build-apk.ps1 -Clean
    Cleans first, then builds.

.EXAMPLE
    .\build-apk.ps1 -SkipTests
    Builds only the app APK, without running JVM unit tests.
#>
param(
    [switch]$Clean,
    [switch]$SkipTests,
    [string]$SdkDir = $env:ANDROID_HOME,
    [string]$JavaHome = $env:JAVA_HOME
)

$ErrorActionPreference = "Stop"

# Minimum/maximum JDK feature versions this build supports.
#   < 17 : AGP 9.x requires JDK 17+
#   > 25 : not supported by Gradle 9.5.1 / AGP 9.1.x
$MinJdk = 17
$MaxJdk = 25
$CompileSdk = 36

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
Write-Step "Checking Java installation (need JDK $MinJdk-$MaxJdk)"

if ($JavaHome) {
    if (-not (Test-Path (Join-Path $JavaHome "bin\java.exe"))) {
        Fail "-JavaHome / JAVA_HOME points to '$JavaHome' but bin\java.exe was not found there."
    }
    # Prepend the chosen JDK so gradlew.bat and any child processes use it.
    $env:JAVA_HOME = $JavaHome
    $env:PATH = (Join-Path $JavaHome "bin") + ";$env:PATH"
    Write-Host "Using JDK from: $JavaHome"
}

$javaCmd = Get-Command java -ErrorAction SilentlyContinue
if (-not $javaCmd) {
    Fail "Java is not on PATH. Install a JDK $MinJdk-$MaxJdk (https://adoptium.net/) or pass -JavaHome <path>."
}

# java -version writes to stderr. Temporarily allow native stderr output while capturing it.
$previousErrorActionPreference = $ErrorActionPreference
try {
    $ErrorActionPreference = "Continue"
    $javaVersionOutput = (& java -version 2>&1 | Out-String).Trim()
}
finally {
    $ErrorActionPreference = $previousErrorActionPreference
}

# Parse the feature version out of e.g.:
#   openjdk version "25.0.1" 2025-10-21
#   openjdk version "17.0.13" 2024-10-15 LTS
#   java version "1.8.0_451"           (legacy - reject)
$featureVersion = $null
if ($javaVersionOutput -match 'version\s+"(\d+)(?:\.(\d+))?(?:\.(\d+))?') {
    $major = [int]$Matches[1]
    if ($major -eq 1 -and $Matches[2]) {
        # Legacy "1.x" scheme -> x was the real major version (1.8 == Java 8)
        $featureVersion = [int]$Matches[2]
    } else {
        $featureVersion = $major
    }
}

if (-not $featureVersion) {
    Fail "Could not parse Java version from output:`n$javaVersionOutput"
}

if ($featureVersion -lt $MinJdk) {
    Fail "JDK $featureVersion detected, but this build requires JDK $MinJdk or newer (AGP 9.x needs 17+, Gradle 9.5.1 needs 17+).`nDetected: $javaVersionOutput"
}
if ($featureVersion -gt $MaxJdk) {
    Fail "JDK $featureVersion detected, which is newer than what Gradle 9.5.1 / AGP 9.1.x support (max $MaxJdk).`nInstall a JDK between $MinJdk and $MaxJdk, or pass -JavaHome pointing to one."
}

$javaFirstLine = ($javaVersionOutput -split "`n")[0].Trim()
Write-Host "Java OK (JDK $featureVersion): $javaFirstLine"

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

# --- Verify required SDK platform (compileSdk) ---
$platformDir = Join-Path $SdkDir "platforms\android-$CompileSdk"
if (-not (Test-Path $platformDir)) {
    Write-Host "Platform 'android-$CompileSdk' not installed." -ForegroundColor Yellow
    $sdkmanager = Join-Path $SdkDir "cmdline-tools\latest\bin\sdkmanager.bat"
    if (-not (Test-Path $sdkmanager)) {
        $sdkmanager = Get-ChildItem (Join-Path $SdkDir "cmdline-tools") -Recurse -Filter "sdkmanager.bat" -ErrorAction SilentlyContinue |
                      Select-Object -First 1 -ExpandProperty FullName
    }
    if ($sdkmanager -and (Test-Path $sdkmanager)) {
        Write-Step "Installing platforms;android-$CompileSdk via sdkmanager"
        # Accept licenses non-interactively, then install the platform.
        ("y`n" * 20) | & $sdkmanager --licenses 2>&1 | Out-Null
        & $sdkmanager "platforms;android-$CompileSdk"
        if (-not (Test-Path $platformDir)) {
            Fail "Failed to install platforms;android-$CompileSdk. Run it manually: `"$sdkmanager`" `"platforms;android-$CompileSdk`""
        }
    } else {
        Fail "Missing SDK platform 'android-$CompileSdk' and sdkmanager.bat was not found under '$SdkDir\cmdline-tools'. Install the platform via Android Studio's SDK Manager, then re-run."
    }
    Write-Host "Installed platforms;android-$CompileSdk"
} else {
    Write-Host "Platform OK: android-$CompileSdk"
}

# Write local.properties if missing (Gradle reads sdk.dir from it).
# Backslashes must be escaped per Java properties format.
$localProps = Join-Path $ProjectRoot "local.properties"
if (-not (Test-Path $localProps)) {
    # Forward slashes avoid Java-properties backslash escaping on Windows.
    $sdkPath = $SdkDir -replace '\\', '/'
    "sdk.dir=$sdkPath" | Set-Content -Path $localProps -Encoding ASCII
    Write-Host "Created local.properties"
}

# --- Gradle wrapper ---
$gradlew = Join-Path $ProjectRoot "gradlew.bat"
if (-not (Test-Path $gradlew)) {
    Fail "gradlew.bat not found. Are you in the project root?"
}
$wrapperJar = Join-Path $ProjectRoot "gradle\wrapper\gradle-wrapper.jar"
if (-not (Test-Path $wrapperJar)) {
    Fail "gradle\wrapper\gradle-wrapper.jar is missing. Restore it (e.g. run 'gradle wrapper' once with a local Gradle install)."
}

# --- Build tasks ---
# DeviceChecks.kt still targets the removed Rabbit SideButtonService. Do not
# include :app:assembleDebugAndroidTest here: it fails before producing the
# app APK and is not required to install or run Muse Phone.
$tasks = @(":app:assembleDebug")
if (-not $SkipTests) {
    $tasks += ":app:testDebugUnitTest"
}

if ($Clean) {
    Write-Step "Cleaning previous build"
    & $gradlew clean
    if ($LASTEXITCODE -ne 0) { Fail "Gradle clean failed." }
}

Write-Step "Building APK (tasks: $($tasks -join ', '))"
& $gradlew @tasks --stacktrace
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
