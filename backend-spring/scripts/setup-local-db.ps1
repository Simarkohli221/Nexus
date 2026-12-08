<#
.SYNOPSIS
  One-time local PostgreSQL setup for the NEXUS Spring Boot backend.

.DESCRIPTION
  - Prompts for the PostgreSQL administrator password (hidden input, never stored).
  - Creates the login role nexus_app (NOT superuser, cannot create roles or databases).
  - Creates databases nexus (development) and nexus_test (tests), both owned by nexus_app.
  - Generates a strong random password for nexus_app and writes it ONLY to
    backend-spring/.env (gitignored), readable by the current Windows user only.
  - Verifies that nexus_app can connect to both databases and create objects in schema public.

  Safety: the script stops without changing anything if the role nexus_app, either
  database, or backend-spring/.env already exists. Existing databases are never touched.
  No password is printed.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\scripts\setup-local-db.ps1
#>
[CmdletBinding()]
param(
    [string]$PgHost = "localhost",
    [int]$Port = 5432,
    [string]$AdminUser = "postgres",
    [string]$AppUser = "nexus_app",
    [string]$PsqlPath = "C:\Program Files\PostgreSQL\18\bin\psql.exe"
)

$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $projectRoot ".env"
$databases = @("nexus", "nexus_test")

if (-not (Test-Path $PsqlPath)) { throw "psql not found at '$PsqlPath'. Pass -PsqlPath." }
if (Test-Path $envFile) { throw "$envFile already exists. Not overwriting it; move it away to re-run." }

function New-StrongPassword([int]$Length = 32) {
    # Alphanumeric only: safe in SQL literals, .env files and JDBC, ~190 bits of entropy.
    $alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".ToCharArray()
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    $bytes = New-Object byte[] 1
    $chars = New-Object System.Collections.Generic.List[char]
    try {
        while ($chars.Count -lt $Length) {
            $rng.GetBytes($bytes)
            # Rejection sampling keeps the distribution uniform (248 = 62 * 4).
            if ($bytes[0] -lt 248) { $chars.Add($alphabet[$bytes[0] % 62]) }
        }
    } finally { $rng.Dispose() }
    return -join $chars
}

function Invoke-Psql {
    param([string]$Database, [string]$Sql, [string]$User, [string]$Password, [switch]$Sensitive)
    $env:PGPASSWORD = $Password
    $previous = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        # SQL goes through stdin (not the command line), so it never appears in the process list.
        $output = $Sql | & $PsqlPath -h $PgHost -p $Port -U $User -d $Database -X -q -t -A -w -v ON_ERROR_STOP=1 2>&1
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
        Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
    }
    if ($code -ne 0) {
        if ($Sensitive) { throw "psql failed on database '$Database' (details hidden: statement contained a secret)." }
        throw "psql failed on database '$Database': $($output -join ' ')"
    }
    return ($output | ForEach-Object { "$_" }) -join "`n"
}

# --- 1. Administrator password (hidden) --------------------------------------
$secure = Read-Host -AsSecureString "PostgreSQL password for '$AdminUser' on ${PgHost}:$Port"
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
try { $adminPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }

try {
    $who = Invoke-Psql -Database "postgres" -User $AdminUser -Password $adminPassword `
        -Sql "SELECT current_setting('server_version') || ' superuser=' || rolsuper FROM pg_roles WHERE rolname = current_user;"
    Write-Host "Connected as $AdminUser (PostgreSQL $who)"

    # --- 2. Refuse to touch anything that already exists ----------------------
    $existing = Invoke-Psql -Database "postgres" -User $AdminUser -Password $adminPassword -Sql @"
SELECT 'role:' || rolname FROM pg_roles WHERE rolname = '$AppUser'
UNION ALL
SELECT 'database:' || datname FROM pg_database WHERE datname IN ('nexus', 'nexus_test');
"@
    if ($existing.Trim()) {
        throw "Already exists, nothing changed: $($existing -replace "`n", ', ')"
    }

    # --- 3. Role and databases -------------------------------------------------
    $appPassword = New-StrongPassword
    Invoke-Psql -Database "postgres" -User $AdminUser -Password $adminPassword -Sensitive -Sql @"
SET client_min_messages = warning;
CREATE ROLE $AppUser LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS PASSWORD '$appPassword';
"@ | Out-Null
    Write-Host "Created role $AppUser (LOGIN, NOSUPERUSER, NOCREATEDB, NOCREATEROLE)"

    foreach ($db in $databases) {
        Invoke-Psql -Database "postgres" -User $AdminUser -Password $adminPassword -Sql @"
SET client_min_messages = warning;
CREATE DATABASE $db OWNER $AppUser;
REVOKE ALL ON DATABASE $db FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE $db TO $AppUser;
"@ | Out-Null
        Invoke-Psql -Database $db -User $AdminUser -Password $adminPassword -Sql @"
SET client_min_messages = warning;
ALTER SCHEMA public OWNER TO $AppUser;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO $AppUser;
"@ | Out-Null
        Write-Host "Created database $db (owner $AppUser, schema public owned by $AppUser)"
    }

    # --- 4. Verify as the application user --------------------------------------
    foreach ($db in $databases) {
        $check = Invoke-Psql -Database $db -User $AppUser -Password $appPassword -Sql @"
SELECT current_user || ' @ ' || current_database()
    || ' | superuser=' || (SELECT rolsuper FROM pg_roles WHERE rolname = current_user)
    || ' | create-in-public=' || has_schema_privilege('public', 'CREATE')
    || ' | encoding=' || pg_encoding_to_char(encoding)
FROM pg_database WHERE datname = current_database();
"@
        Write-Host "Verified: $check"
    }

    # --- 5. Store credentials locally (gitignored, current user only) ----------
    $content = @"
# Local NEXUS credentials - generated by scripts/setup-local-db.ps1 on $(Get-Date -Format s)
# Gitignored. Never commit or share this file.
NEXUS_DB_URL=jdbc:postgresql://${PgHost}:$Port/nexus
NEXUS_DB_USERNAME=$AppUser
NEXUS_DB_PASSWORD=$appPassword
NEXUS_TEST_DB_URL=jdbc:postgresql://${PgHost}:$Port/nexus_test
NEXUS_TEST_DB_USERNAME=$AppUser
NEXUS_TEST_DB_PASSWORD=$appPassword

"@
    [System.IO.File]::WriteAllText($envFile, $content.Replace("`r`n", "`n"), (New-Object System.Text.UTF8Encoding $false))
    & icacls $envFile /inheritance:r /grant:r "${env:USERNAME}:(M)" | Out-Null
    Write-Host "Credentials written to $envFile (gitignored; access limited to $env:USERNAME)"
    Write-Host "Done."
}
finally {
    $adminPassword = $null
    $appPassword = $null
    [GC]::Collect()
}
