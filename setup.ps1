$ErrorActionPreference = "Stop"
Set-Location -LiteralPath $PSScriptRoot
if (Test-Path -LiteralPath .env) {
    Write-Host "Existing .env preserved. Start with docker compose up --build -d"
    exit 0
}
$random = [Security.Cryptography.RandomNumberGenerator]::Create()
function New-SightlineSecret {
    $bytes = New-Object byte[] 32
    $random.GetBytes($bytes)
    return [BitConverter]::ToString($bytes).Replace("-","").ToLowerInvariant()
}
$alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'
$buffer = New-Object byte[] 32
$random.GetBytes($buffer)
$seed = -join ($buffer | ForEach-Object { $alphabet[$_ -band 31] })
$values = @{
    POSTGRES_PASSWORD = (New-SightlineSecret)
    DB_PASSWORD = (New-SightlineSecret)
    MFA_KEY = (New-SightlineSecret)
    ADMIN_EMAIL = "host-$((New-SightlineSecret).Substring(0,8))@example.test"
    ADMIN_PASSWORD = "A!1a$(New-SightlineSecret)"
    ADMIN_TOTP = $seed
}
Get-Content .env.example | ForEach-Object {
    $key = ($_ -split '=',2)[0]
    if ($values.ContainsKey($key)) { "$key=$($values[$key])" } else { $_ }
} | Set-Content .env -Encoding Ascii
$random.Dispose()
Write-Host "Ready. Open .env privately for admin credentials and the authenticator setup key."
