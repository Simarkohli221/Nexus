<#
.SYNOPSIS
    Points the CURRENT PowerShell session at a Java 21 JDK (JAVA_HOME and PATH).
    Nothing system-wide or user-wide is changed.

.DESCRIPTION
    Tess4J's bundled Tesseract library needs a Microsoft C++ runtime of 14.40 or newer.
    JDKs ship their own bin\msvcp140.dll, which is the one loaded into the JVM, so an
    older JDK build (for example 21.0.2 with 14.31) makes OCR crash. This script picks a
    suitable JDK and refuses one whose runtime is too old.

.EXAMPLE
    . .\scripts\use-jdk21.ps1                       # newest jdk-21* under ~\.jdks
    . .\scripts\use-jdk21.ps1 -JdkHome 'D:\java\jdk-21.0.13.1+2'
#>
param(
    [string]$JdkHome
)

$ErrorActionPreference = 'Stop'
if (-not $JdkHome) {
    $candidate = Get-ChildItem -Path (Join-Path $HOME '.jdks') -Directory -Filter 'jdk-21*' -ErrorAction SilentlyContinue |
        Sort-Object { [version](($_.Name -replace '^jdk-', '' -replace '[+].*$', '') -replace '[^0-9.]', '') } -Descending |
        Select-Object -First 1
    if (-not $candidate) { throw "No jdk-21* directory under $(Join-Path $HOME '.jdks'). Pass -JdkHome." }
    $JdkHome = $candidate.FullName
}
$java = Join-Path $JdkHome 'bin\java.exe'
if (-not (Test-Path $java)) { throw "Not a JDK: $JdkHome" }

$runtime = Join-Path $JdkHome 'bin\msvcp140.dll'
if (Test-Path $runtime) {
    $version = [version](Get-Item $runtime).VersionInfo.FileVersion
    if ($version -lt [version]'14.40') {
        throw "$runtime is $version; OCR needs 14.40 or newer. Use a newer JDK build."
    }
}

$env:JAVA_HOME = $JdkHome
$env:PATH = (Join-Path $JdkHome 'bin') + ';' + (($env:PATH -split ';' | Where-Object { $_ -and ($_ -notlike '*\Java\*\bin') -and ($_ -notlike '*\.jdks\*\bin') -and ($_ -notlike '*Adoptium*\bin') }) -join ';')
$ErrorActionPreference = 'Continue'
Write-Host "JAVA_HOME (this session only) = $env:JAVA_HOME"
# java -version prints to stderr; show it as plain text.
& cmd /c "`"$java`" -version 2>&1" | ForEach-Object { Write-Host $_ }
