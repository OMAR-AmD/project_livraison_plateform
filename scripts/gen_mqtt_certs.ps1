# Generates a local CA + server certificate for the Mosquitto TLS listener.
# Outputs to infra/mosquitto/certs/ (gitignored: never commit private keys).
# Requires openssl (on PATH or bundled with Git for Windows).
param(
  [string]$OutDir = (Join-Path $PSScriptRoot "..\infra\mosquitto\certs")
)

$ErrorActionPreference = "Continue"
$openssl = (Get-Command openssl -ErrorAction SilentlyContinue).Source
if (-not $openssl) {
  $gitOpenSsl = "C:\Program Files\Git\usr\bin\openssl.exe"
  if (Test-Path $gitOpenSsl) { $openssl = $gitOpenSsl }
}
if (-not $openssl) { throw "openssl not found. Install OpenSSL or Git for Windows." }

function Invoke-OpenSsl([string[]]$opensslArgs) {
  $output = & $openssl @opensslArgs 2>&1
  if ($LASTEXITCODE -ne 0) {
    $output | Select-Object -Last 10 | ForEach-Object { Write-Host $_ }
    throw "openssl failed ($LASTEXITCODE): $($opensslArgs -join ' ')"
  }
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
Push-Location $OutDir
try {
  if (-not (Test-Path "ca.crt")) {
    Invoke-OpenSsl @("req", "-x509", "-newkey", "rsa:2048", "-nodes",
      "-keyout", "ca.key", "-out", "ca.crt", "-days", "3650",
      "-subj", "/CN=SwiftDeliver Local MQTT CA")
  }
  if (-not (Test-Path "server.crt")) {
    Set-Content -Path "san.cnf" -Value "subjectAltName=DNS:localhost,DNS:mosquitto,IP:127.0.0.1"
    Invoke-OpenSsl @("req", "-newkey", "rsa:2048", "-nodes",
      "-keyout", "server.key", "-out", "server.csr", "-subj", "/CN=mosquitto")
    Invoke-OpenSsl @("x509", "-req", "-in", "server.csr", "-CA", "ca.crt", "-CAkey", "ca.key",
      "-CAcreateserial", "-out", "server.crt", "-days", "825", "-extfile", "san.cnf")
    Remove-Item server.csr,san.cnf,ca.srl -ErrorAction SilentlyContinue
  }
} finally {
  Pop-Location
}
Write-Host "TLS material ready in $OutDir (ca.crt, server.crt, server.key)"
