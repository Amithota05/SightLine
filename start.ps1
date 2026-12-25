[CmdletBinding()]
param([switch]$NoMonitor)
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw "Install Docker Desktop with Linux containers first." }
docker info --format '{{.OSType}}' | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Start Docker Desktop and wait until the engine is running." }
if (-not (Test-Path -LiteralPath .env)) {
    $existing = docker volume ls --filter "name=sightline-v2_database" --format '{{.Name}}'
    if ($LASTEXITCODE -ne 0) { throw "Unable to inspect Docker volumes." }
    if ($existing -contains "sightline-v2_database") {
        throw "Previous Sightline data found. Copy your original private .env next to this script before starting."
    }
    & "$PSScriptRoot/setup.ps1"
}
$profileArgs = @()
if (-not $NoMonitor) { $profileArgs = @('--profile','monitor') }
docker compose @profileArgs config -q
if ($LASTEXITCODE -ne 0) { throw "Check the Compose file and .env." }
docker compose @profileArgs up --build -d
if ($LASTEXITCODE -ne 0) { throw "Compose failed. Check Docker Desktop and local ports." }
$port = '8080'
$setting = Get-Content .env | Where-Object { $_ -match '^APP_PORT=[0-9]+$' } | Select-Object -Last 1
if ($setting) { $port = ($setting -split '=')[1] }
if ($env:APP_PORT) { $port = $env:APP_PORT }
$base = "http://localhost:$port"
for ($step = 0; $step -lt 90; $step++) {
    try {
        Invoke-RestMethod -Uri "$base/api/events" -TimeoutSec 5 | Out-Null
        Write-Host "Sightline is ready at $base"
        Write-Host "Demo email inbox at http://localhost:8025"
        if (-not $NoMonitor) { Write-Host "Grafana at http://localhost:3100 and Prometheus at http://localhost:9095" }
        return
    } catch { Start-Sleep -Seconds 2 }
}
docker compose logs --tail=40 app
throw "Sightline did not become ready. Check docker compose ps and the application logs."
