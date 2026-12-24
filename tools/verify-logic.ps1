param([switch]$Offline)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot "local-env.ps1")
$javaHome = Get-WeekWeeksJavaHome
$androidHome = Get-WeekWeeksAndroidHome
$gradleUserHome = Get-WeekWeeksGradleUserHome
$javac = Join-Path $javaHome "bin\javac.exe"
$androidJar = Join-Path $androidHome "platforms\android-36.1\android.jar"
$wrapper = Join-Path $root "gradlew.bat"

foreach ($required in @($javac, $androidJar, $wrapper)) {
    if (-not (Test-Path -LiteralPath $required)) {
        throw "Required verification dependency is missing: $required"
    }
}

# Unit tests live in app/src/test (JUnit 4) and run through Gradle, the same as Android Studio.
$env:JAVA_HOME = $javaHome
$env:ANDROID_HOME = $androidHome
$env:ANDROID_SDK_ROOT = $androidHome
$env:GRADLE_USER_HOME = $gradleUserHome
# Compile against the actual AndroidX, Material, BuildConfig and R classes for each variant.
# The old handwritten stubs do not include the views and resources used by the current UI.
$gradleArgs = @("--no-daemon", "testDebugUnitTest", "testReleaseUnitTest",
                "compileDebugJavaWithJavac", "compileReleaseJavaWithJavac", "compilePastelJavaWithJavac")
if ($Offline) { $gradleArgs += "--offline" }
Push-Location $root
try {
    & $wrapper @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw "Unit tests or Android compilation failed with exit code: $LASTEXITCODE" }
} finally {
    Pop-Location
}

Write-Host "Unit tests and Android Java compilation passed." -ForegroundColor Green
