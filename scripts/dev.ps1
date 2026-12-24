<#
.SYNOPSIS
  Starts, stops or shows the local Collectb development stack: Postgres (and MinIO), the API and the admin portal.

.DESCRIPTION
  start   Starts the containers, builds the modules (every time, unless the API is already running), starts the API
          on :8080 and the portal on :3000, waits until both answer and opens the collector landing page (:3001) in the
          browser. -Rebuild is still accepted but no longer needed.
  stop    Stops the API and the portal (whatever listens on :8080 and :3000). Containers keep running; add
          -WithContainers to stop them too. Data is kept (named volumes).
  status  Shows the containers and what listens on :8080 and :3000.

  -Storage minio  (default) media storage on the MinIO container (S3 API), so portal uploads work and the sample
                  catalog image is uploaded at startup.
  -Storage local  the default development storage: nothing extra to run, but upload tickets are not available
                  ("Direct uploads are not available"); see docs/dev-seed-data.md.

  -ResetDb        before starting, stops the API if it runs and DROPS ALL TABLES in the local database (drops and
                  recreates the public schema), so Liquibase rebuilds it and the dev seed data is re-created.
                  Local data is lost. Only the schema is reset; MinIO objects are kept.

  Logs: collectb-platform-api/target/dev-logs/{api,portal}.log. Windows PowerShell 5.1 or later; needs Docker, JDK 27
  (JAVA_HOME or a JDK 27 under ~/.jdks) and Node.js.

.EXAMPLE
  .\scripts\dev.ps1                      # start everything with MinIO storage
  .\scripts\dev.ps1 -Storage local -NoBrowser
  .\scripts\dev.ps1 -ResetDb             # start from an empty database (schema and dev seed rebuilt)
  .\scripts\dev.ps1 -Action stop -WithContainers
#>
[CmdletBinding()]
param(
	[ValidateSet('start', 'stop', 'status')] [string] $Action = 'start',
	[ValidateSet('minio', 'local')] [string] $Storage = 'minio',
	[switch] $NoBrowser,
	[switch] $Rebuild,
	[switch] $WithContainers,
	[switch] $ResetDb
)

# Native tools (docker, npm) write progress to stderr, which 'Stop' would turn into errors; exit codes are checked explicitly.
$ErrorActionPreference = 'Continue'
$Root = Split-Path -Parent $PSScriptRoot
$PortalDir = Join-Path $Root 'collectb-admin-portal'
$LogDir = Join-Path $Root 'collectb-platform-api\target\dev-logs'
$ApiPort = 8080
$PortalPort = 3000
$CollectorDir = Join-Path $Root 'collectb-collector-portal'
$CollectorPort = 3001
$MinioContainer = 'collectb-minio'
$Bucket = 'collectb-dev-media'

function Write-Step([string] $message) { Write-Host "==> $message" -ForegroundColor Cyan }

function Test-PortOpen([string] $address, [int] $port) {
	$client = New-Object System.Net.Sockets.TcpClient
	try {
		$pending = $client.BeginConnect($address, $port, $null, $null)
		return $pending.AsyncWaitHandle.WaitOne(500) -and $client.Connected
	} catch { return $false } finally { $client.Close() }
}

function Get-ListenerPid([int] $port) {
	$connection = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
	if ($connection) { return $connection.OwningProcess }
	return $null
}

function Find-Jdk27 {
	$candidates = @()
	if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
	$jdks = Join-Path $env:USERPROFILE '.jdks'
	if (Test-Path $jdks) { $candidates += (Get-ChildItem $jdks -Directory | Sort-Object Name -Descending | ForEach-Object FullName) }
	foreach ($candidate in $candidates) {
		$release = Join-Path $candidate 'release'
		if ((Test-Path $release) -and (Select-String -Path $release -Pattern 'JAVA_VERSION="27' -Quiet)) { return $candidate }
	}
	throw 'JDK 27 not found. Set JAVA_HOME to a JDK 27 or install one under ~/.jdks (the system java may be older).'
}

function Wait-Until([scriptblock] $condition, [int] $seconds, [string] $what) {
	$deadline = (Get-Date).AddSeconds($seconds)
	while ((Get-Date) -lt $deadline) {
		if (& $condition) { return }
		Start-Sleep -Seconds 2
	}
	throw "Timed out waiting for $what. See the logs in $LogDir"
}

function Get-MinioEnv([string] $name) {
	$lines = docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' $MinioContainer
	foreach ($line in $lines) { if ($line -like "$name=*") { return $line.Substring($name.Length + 1) } }
	throw "Could not read $name from the $MinioContainer container"
}

function Stop-Port([int] $port, [string] $name) {
	$owner = Get-ListenerPid $port
	if ($owner) {
		# /T also ends child processes (maven -> java, npm -> node)
		taskkill /PID $owner /T /F | Out-Null
		Write-Host "Stopped $name (pid $owner)"
	} else {
		Write-Host "$name was not running"
	}
}

function Start-Containers {
	docker info *> $null
	if ($LASTEXITCODE -ne 0) { throw 'Docker is not running. Start Docker Desktop and try again.' }
	$services = @('postgres')
	if ($Storage -eq 'minio') { $services += 'minio' }
	Write-Step "Starting containers: $($services -join ', ')"
	Push-Location $Root
	try { docker compose up -d @services; if ($LASTEXITCODE -ne 0) { throw 'docker compose failed' } } finally { Pop-Location }
	Wait-Until { (docker exec collectb pg_isready -U collectdb 2>$null) -match 'accepting' } 60 'Postgres'
	if ($Storage -eq 'minio') {
		Wait-Until { Test-PortOpen 'localhost' 9000 } 60 'MinIO'
	}
}

function Reset-Database {
	# The API holds connections and Liquibase state, so it must not be running while the schema is dropped.
	if (Get-ListenerPid $ApiPort) {
		Write-Host 'The API is running; stopping it before resetting the database.' -ForegroundColor Yellow
		Stop-Port $ApiPort 'API'
		Start-Sleep -Seconds 2
	}
	Write-Step 'Resetting the database (dropping all tables in schema public)'
	docker exec collectb psql -U collectdb -d collectdb -v ON_ERROR_STOP=1 -c 'DROP SCHEMA public CASCADE; CREATE SCHEMA public;'
	if ($LASTEXITCODE -ne 0) { throw 'Resetting the database failed' }
}

function Remove-JvmCrashLogs {
	Get-ChildItem $Root -Filter 'hs_err_pid*.log' -ErrorAction SilentlyContinue | Remove-Item -Force
	Get-ChildItem $Root -Filter 'replay_pid*.log' -ErrorAction SilentlyContinue | Remove-Item -Force
}

# The API runs the sibling modules from the local Maven repository, so they are installed before every start:
# otherwise a new module is missing and a changed one runs stale. Needs JAVA_HOME to be a JDK 27.
function Initialize-Build {
	for ($attempt = 1; $attempt -le 2; $attempt++) {
		Write-Step "Building the modules (mvnw install, tests skipped, attempt $attempt)"
		Remove-JvmCrashLogs
		Push-Location $Root
		try { & .\mvnw.cmd -q -DskipTests install } finally { Pop-Location }
		if ($LASTEXITCODE -eq 0) { return }
		if ($attempt -eq 1 -and (Get-ChildItem $Root -Filter 'hs_err_pid*.log' -ErrorAction SilentlyContinue)) {
			Write-Host 'The JVM crashed (known to happen occasionally on JDK 27); retrying once.' -ForegroundColor Yellow
			continue
		}
		throw 'mvnw install failed'
	}
}

function Start-Api {
	if (Test-PortOpen 'localhost' $ApiPort) {
		Write-Host "API already answers on :$ApiPort - leaving it running (to pick up code changes, run -Action stop first)"
		return
	}
	$env:JAVA_HOME = Find-Jdk27
	Initialize-Build
	if ($Storage -eq 'minio') {
		# Same dev-only credentials as docker-compose.yml, read from the running container (not stored here).
		$env:COLLECTB_MEDIA_STORAGE_TYPE = 's3'
		$env:COLLECTB_MEDIA_STORAGE_S3_BUCKET = $Bucket
		$env:COLLECTB_MEDIA_STORAGE_S3_REGION = 'eu-west-1'
		$env:COLLECTB_MEDIA_STORAGE_S3_ENDPOINT_OVERRIDE = 'http://localhost:9000'
		$env:AWS_ACCESS_KEY_ID = Get-MinioEnv 'MINIO_ROOT_USER'
		$env:AWS_SECRET_ACCESS_KEY = Get-MinioEnv 'MINIO_ROOT_PASSWORD'
	}
	New-Item -ItemType Directory -Force $LogDir | Out-Null
	$log = Join-Path $LogDir 'api.log'
	for ($attempt = 1; $attempt -le 2; $attempt++) {
		Write-Step "Starting the API on :$ApiPort (storage: $Storage, attempt $attempt)"
		Remove-JvmCrashLogs
		$process = Start-Process -FilePath 'cmd.exe' -WorkingDirectory $Root -WindowStyle Hidden -PassThru `
			-ArgumentList '/c', "`"`"$Root\mvnw.cmd`" -pl collectb-platform-api spring-boot:run > `"$log`" 2>&1`""
		$deadline = (Get-Date).AddSeconds(180)
		while ((Get-Date) -lt $deadline -and -not $process.HasExited -and -not (Test-PortOpen 'localhost' $ApiPort)) { Start-Sleep -Seconds 2 }
		if (Test-PortOpen 'localhost' $ApiPort) { return }
		$crashed = [bool](Get-ChildItem $Root -Filter 'hs_err_pid*.log' -ErrorAction SilentlyContinue)
		if ($crashed -and $attempt -eq 1) {
			Write-Host 'The JVM crashed (known to happen occasionally on JDK 27); retrying once.' -ForegroundColor Yellow
			Remove-JvmCrashLogs
			continue
		}
		Write-Host (Get-Content $log -Tail 25 | Out-String)
		throw "The API did not start. Full log: $log"
	}
}

# The lockfile's hash is kept inside node_modules after each install. Dates would not do: git gives the lockfile a new
# one on every branch switch.
function Get-LockStamp([string]$Dir) { Join-Path $Dir 'node_modules\.collectb-lock-hash' }

function Get-LockHash([string]$Dir) { (Get-FileHash -LiteralPath (Join-Path $Dir 'package-lock.json') -Algorithm SHA256).Hash }

function Test-PackagesCurrent([string]$Dir) {
	$stamp = Get-LockStamp $Dir
	(Test-Path -LiteralPath $stamp) -and ((Get-Content -LiteralPath $stamp -TotalCount 1) -eq (Get-LockHash $Dir))
}

function Install-Packages([string]$Dir, [string]$Name) {
	if (Test-PackagesCurrent $Dir) { return }
	Write-Step "Installing $Name dependencies (npm install)"
	Push-Location $Dir
	try { npm install; if ($LASTEXITCODE -ne 0) { throw 'npm install failed' } } finally { Pop-Location }
	Set-Content -LiteralPath (Get-LockStamp $Dir) -Value (Get-LockHash $Dir) -Encoding ascii
}

function Start-Portal {
	param([string]$Dir = $PortalDir, [int]$Port = $PortalPort, [string]$Name = 'portal', [string]$NpmScript = 'start')
	if (Test-PortOpen '127.0.0.1' $Port) {
		Write-Host "The $Name already answers on :$Port - leaving it running"
		# Not installed here: npm cannot replace files a running server holds open on Windows.
		if (-not (Test-PackagesCurrent $Dir)) {
			Write-Warning "The $Name may be missing new packages. Run dev.ps1 -Action stop, then start it again to install them."
		}
		return
	}
	Install-Packages $Dir $Name
	New-Item -ItemType Directory -Force $LogDir | Out-Null
	$log = Join-Path $LogDir (($Name -replace ' ', '-') + '.log')
	Write-Step "Starting the $Name on :$Port"
	Start-Process -FilePath 'cmd.exe' -WorkingDirectory $Dir -WindowStyle Hidden `
		-ArgumentList '/c', "npm run $NpmScript > `"$log`" 2>&1" | Out-Null
	Wait-Until { Test-PortOpen '127.0.0.1' $Port } 180 "the $Name"
}

switch ($Action) {
	'start' {
		Start-Containers
		if ($ResetDb) { Reset-Database }
		Start-Api
		Start-Portal
		Start-Portal -Dir $CollectorDir -Port $CollectorPort -Name 'collector portal' -NpmScript 'dev'
		Write-Host ''
		Write-Host "Portal     http://127.0.0.1:$PortalPort" -ForegroundColor Green
		Write-Host "Collector  http://127.0.0.1:$CollectorPort" -ForegroundColor Green
		Write-Host "API     http://localhost:$ApiPort"
		Write-Host "Logs    $LogDir"
		Write-Host 'Dev users: docs/dev-seed-data.md. Stop with: .\scripts\dev.ps1 -Action stop'
		if (-not $NoBrowser) {
			$landingUrl = "http://127.0.0.1:$CollectorPort/"
			Write-Host "Opening the browser at $landingUrl  (script: $PSCommandPath)" -ForegroundColor Cyan
			Start-Process $landingUrl
		}
	}
	'stop' {
		Stop-Port $CollectorPort 'collector portal'
		Stop-Port $PortalPort 'portal'
		Stop-Port $ApiPort 'API'
		if ($WithContainers) {
			Push-Location $Root
			try { docker compose stop } finally { Pop-Location }
		}
	}
	'status' {
		docker ps -a --filter 'name=collectb' --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
		foreach ($entry in @(@('API', $ApiPort), @('Portal', $PortalPort), @('Collector', $CollectorPort))) {
			$owner = Get-ListenerPid $entry[1]
			if ($owner) { Write-Host "$($entry[0]): listening on :$($entry[1]) (pid $owner)" } else { Write-Host "$($entry[0]): not running" }
		}
	}
}
