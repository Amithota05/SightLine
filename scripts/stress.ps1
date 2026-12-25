$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
try {
    docker compose -p sightline-stress -f compose.stress.yaml run --rm stress
    if ($LASTEXITCODE -ne 0) { throw "Booking stress test failed" }
} finally {
    docker compose -p sightline-stress -f compose.stress.yaml down
}
