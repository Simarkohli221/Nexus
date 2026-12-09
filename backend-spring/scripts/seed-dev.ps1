<#
.SYNOPSIS
  Creates NEXUS development sample data in the database configured by .env (dev profile only).

.DESCRIPTION
  Creates lab@nexus.dev, hod@nexus.dev, principal@nexus.dev and seven students
  (student.<name>@nexus.dev) whose applications cover every workflow state: not started,
  no documents, at lab, at HOD, at principal, approved (certificate available) and rejected
  (can resubmit), plus dues that the student can pay.

  All seeded accounts share one password, taken from NEXUS_DEV_SEED_PASSWORD. If it is not
  set, a random password is generated and saved to the gitignored file .env.devseed, so it
  never appears on screen or in logs. Existing accounts are never modified; re-running is safe.

.EXAMPLE
  . .\scripts\use-jdk21.ps1; .\mvnw.cmd -DskipTests package; .\scripts\seed-dev.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$seedFile = Join-Path $projectRoot ".env.devseed"

if (-not $env:NEXUS_DEV_SEED_PASSWORD) {
    if (Test-Path $seedFile) {
        $line = Get-Content $seedFile | Where-Object { $_ -like "NEXUS_DEV_SEED_PASSWORD=*" } | Select-Object -First 1
        if ($line) { $env:NEXUS_DEV_SEED_PASSWORD = $line.Substring("NEXUS_DEV_SEED_PASSWORD=".Length) }
    }
    if (-not $env:NEXUS_DEV_SEED_PASSWORD) {
        $bytes = New-Object byte[] 18
        [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        $env:NEXUS_DEV_SEED_PASSWORD = "Dev-" + ([Convert]::ToBase64String($bytes) -replace '[+/=]', 'x')
        Set-Content -Path $seedFile -Encoding ascii -Value @(
            "# Development seed accounts (*@nexus.dev). Gitignored; development only.",
            "NEXUS_DEV_SEED_PASSWORD=$($env:NEXUS_DEV_SEED_PASSWORD)")
        Write-Host "Generated a development password and saved it to .env.devseed (not shown here)."
    }
}

$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\java.exe" } else { "java" }
$jar = Get-ChildItem -Path (Join-Path $projectRoot "target") -Filter "nexus-backend-*.jar" -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike "*.original" } | Select-Object -First 1
if (-not $jar) { throw "Backend jar not found. Build it first: .\mvnw.cmd -DskipTests package" }

Push-Location $projectRoot
try {
    & $java -jar $jar.FullName "--spring.profiles.active=dev" "--nexus.dev-seed=true" `
        "--logging.level.root=WARN" "--logging.level.com.nexus.devdata=INFO" "--spring.main.banner-mode=off"
    if ($LASTEXITCODE -ne 0) { throw "Seeding failed (exit code $LASTEXITCODE); see the message above." }
} finally {
    Pop-Location
}
