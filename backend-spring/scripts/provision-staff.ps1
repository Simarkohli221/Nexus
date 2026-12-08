<#
.SYNOPSIS
  Creates a NEXUS staff account (lab, hod or principal) from the command line.

.DESCRIPTION
  There is no public staff registration. This runs the built backend jar in provisioning
  mode: it connects to the database configured by .env / environment variables, creates the
  account and exits. The password is prompted for twice with hidden input (or taken from
  the NEXUS_STAFF_PASSWORD environment variable), never shown and never logged.
  An existing account with the same email (any letter case) is never modified.

.EXAMPLE
  .\scripts\provision-staff.ps1 -Email lab@college.edu -Name "Lab In-charge" -Role lab
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Email,
    [Parameter(Mandatory = $true)][string]$Name,
    [Parameter(Mandatory = $true)][ValidateSet("lab", "hod", "principal")][string]$Role,
    [string]$JavaHome = $(if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\java.exe") -and ((& "$env:JAVA_HOME\bin\java.exe" -version 2>&1 | Out-String) -match 'version "2[1-9]')) { $env:JAVA_HOME } else { "C:\Program Files\Java\jdk-21" })
)

$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$jar = Get-ChildItem -Path (Join-Path $projectRoot "target") -Filter "nexus-backend-*.jar" -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike "*.original" } | Select-Object -First 1
if (-not $jar) { throw "Backend jar not found. Build it first: .\mvnw.cmd -DskipTests package" }

Push-Location $projectRoot
try {
    & "$JavaHome\bin\java.exe" -jar $jar.FullName `
        "--nexus.provision.staff=true" "--email=$Email" "--name=$Name" "--role=$Role" `
        "--logging.level.root=WARN" "--logging.level.com.nexus=INFO" "--spring.main.banner-mode=off"
    if ($LASTEXITCODE -ne 0) { throw "Provisioning failed (exit code $LASTEXITCODE); see the message above." }
} finally {
    Pop-Location
}
