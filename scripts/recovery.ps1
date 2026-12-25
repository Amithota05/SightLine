$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
function Invoke-DrillCompose {
    docker compose -p sightline-drill @args
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose failed." }
}
$env:PAYMENT_MODE = "DEMO"
$env:APP_PORT = "8188"
$env:PUBLIC_URL = "http://localhost:8188"
$env:SMTP_HOST = "mailpit"
$env:SMTP_PORT = "1025"
$env:SMTP_AUTH = "false"
$env:SMTP_TLS = "false"
$env:SECURE_COOKIE = "false"
try {
    Invoke-DrillCompose up --build -d
    $ready = $false
    for ($i=0; $i -lt 90; $i++) {
        try {
            Invoke-RestMethod http://127.0.0.1:8188/api/events | Out-Null
            $ready = $true
            break
        } catch { Start-Sleep -Seconds 2 }
    }
    if (-not $ready) { throw "Drill app is unavailable." }
    python scripts/recovery.py
    if ($LASTEXITCODE -ne 0) { throw "Recovery checks failed." }
} finally {
    foreach ($service in @("redis", "kafka")) {
    $id = docker compose -p sightline-drill ps -q $service
    if ($id -and (docker inspect --format '{{.State.Paused}}' $id) -eq "true") {
        docker unpause $id
    }
}
    docker compose -p sightline-drill down
}
