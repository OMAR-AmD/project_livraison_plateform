# Demo preflight: one command to verify the local SwiftDeliver stack is ready
# for a presentation. Checks Docker, .env, TLS material, compose services,
# model, OSRM, InfluxDB, Mosquitto, health endpoints, demo accounts and the
# SSE token regression. Exits 0 only when every check passes.
#
# Usage (from the repository root):
#   powershell -ExecutionPolicy Bypass -File scripts/demo_preflight.ps1
#   powershell -ExecutionPolicy Bypass -File scripts/demo_preflight.ps1 -Build   # rebuild images first
#   powershell -ExecutionPolicy Bypass -File scripts/demo_preflight.ps1 -SkipStackStart
param(
  [switch]$Build,
  [switch]$SkipStackStart,
  [string]$ApiBase = "http://localhost:8080",
  [string]$FrontendUrl = "http://localhost:3000",
  [string]$OsrmUrl = "http://localhost:5000",
  [string]$ManagementUrl = "http://localhost:9090",
  [string]$InfluxUrl = "http://localhost:8086",
  [string]$DemoPassword = ""
)

$ErrorActionPreference = "Continue"
$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
Set-Location $RepoRoot

if (-not $DemoPassword) {
  if ($env:DEMO_PASSWORD) { $DemoPassword = $env:DEMO_PASSWORD } else { $DemoPassword = "password123" }
}

$script:Failures = New-Object System.Collections.Generic.List[string]

function Write-Step([string]$title) {
  Write-Host ""
  Write-Host "== $title" -ForegroundColor Cyan
}

function Write-Pass([string]$message) {
  Write-Host "  [PASS] $message" -ForegroundColor Green
}

function Write-Fail([string]$message, [string]$hint = "") {
  Write-Host "  [FAIL] $message" -ForegroundColor Red
  if ($hint) { Write-Host "         -> $hint" -ForegroundColor Yellow }
  $script:Failures.Add($message)
}

function Write-Info([string]$message) {
  Write-Host "  [INFO] $message"
}

function Convert-ResponseContent($content) {
  # Windows PowerShell 5.1 returns .Content as byte[] for some JSON content
  # types (e.g. Spring Actuator's application/vnd.spring-boot.actuator.v3+json).
  if ($content -is [byte[]]) {
    return [System.Text.Encoding]::UTF8.GetString($content)
  }
  return [string]$content
}

function Get-Json([string]$url, [int]$timeoutSec = 8) {
  $res = Invoke-WebRequest -UseBasicParsing -Uri $url -TimeoutSec $timeoutSec
  if ($res.StatusCode -lt 200 -or $res.StatusCode -ge 300) { throw "HTTP $($res.StatusCode)" }
  return ((Convert-ResponseContent $res.Content) | ConvertFrom-Json)
}

function Post-Json([string]$url, [hashtable]$body, [int]$timeoutSec = 10) {
  $json = $body | ConvertTo-Json -Compress
  $res = Invoke-WebRequest -UseBasicParsing -Uri $url -Method Post -ContentType "application/json" -Body $json -TimeoutSec $timeoutSec
  return ((Convert-ResponseContent $res.Content) | ConvertFrom-Json)
}

function Test-Port([string]$hostName, [int]$port, [int]$timeoutMs = 3000) {
  $client = New-Object System.Net.Sockets.TcpClient
  try {
    $async = $client.BeginConnect($hostName, $port, $null, $null)
    if ($async.AsyncWaitHandle.WaitOne($timeoutMs, $false) -and $client.Connected) {
      return $true
    }
    return $false
  } catch {
    return $false
  } finally {
    $client.Close()
  }
}

# ---------------------------------------------------------------------------
Write-Step "1. Docker engine"
# ---------------------------------------------------------------------------
docker info 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) {
  Write-Fail "Docker engine is not reachable" "Start Docker Desktop, wait until it says 'Engine running', then rerun this script."
  Write-Host ""
  Write-Host "DEMO PREFLIGHT: STOPPED (Docker is required)" -ForegroundColor Red
  exit 1
}
Write-Pass "Docker engine reachable ($((docker version --format '{{.Server.Version}}') 2>$null))"

# ---------------------------------------------------------------------------
Write-Step "2. Environment file (.env)"
# ---------------------------------------------------------------------------
if (-not (Test-Path ".env")) {
  Write-Fail ".env is missing" "Copy-Item .env.example .env, then set JWT_SECRET_KEY (32+ chars) and DB_PASSWORD."
} else {
  $envText = Get-Content ".env" -Raw
  foreach ($key in @("JWT_SECRET_KEY", "DB_PASSWORD")) {
    $pattern = "(?m)^\s*" + [regex]::Escape($key) + "\s*=\s*(.*)$"
    if ($envText -match $pattern) {
      $value = $Matches[1].Trim()
      $minLen = if ($key -eq "JWT_SECRET_KEY") { 32 } else { 1 }
      if ($value.Length -ge $minLen) {
        Write-Pass ".env defines $key ($($value.Length) chars)"
      } else {
        Write-Fail ".env $key is too short ($($value.Length) chars, need >= $minLen)" "Generate values as shown in .env.example / README."
      }
    } else {
      Write-Fail ".env does not define $key" "Add $key=... to .env (see .env.example)."
    }
  }
}

# ---------------------------------------------------------------------------
Write-Step "3. Mosquitto TLS material"
# ---------------------------------------------------------------------------
$certDir = Join-Path $RepoRoot "infra\mosquitto\certs"
$certFiles = @("ca.crt", "server.crt", "server.key")
$missingCerts = @($certFiles | Where-Object { -not (Test-Path (Join-Path $certDir $_)) })
if ($missingCerts.Count -gt 0) {
  Write-Info "TLS material missing ($($missingCerts -join ', ')); generating with scripts/gen_mqtt_certs.ps1"
  & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $RepoRoot "scripts\gen_mqtt_certs.ps1") | Out-Null
}
$stillMissing = @($certFiles | Where-Object { -not (Test-Path (Join-Path $certDir $_)) })
if ($stillMissing.Count -eq 0) {
  Write-Pass "TLS material present in infra/mosquitto/certs (gitignored)"
} else {
  Write-Fail "TLS material still missing: $($stillMissing -join ', ')" "Run: powershell -ExecutionPolicy Bypass -File scripts/gen_mqtt_certs.ps1"
}

# ---------------------------------------------------------------------------
Write-Step "4. Compose configuration and services"
# ---------------------------------------------------------------------------
docker compose config -q 2>&1 | Out-Null
if ($LASTEXITCODE -eq 0) {
  Write-Pass "docker compose configuration is valid"
} else {
  Write-Fail "docker compose configuration is invalid" "Run: docker compose config"
}

if ($SkipStackStart) {
  Write-Info "Stack start skipped (-SkipStackStart)"
} else {
  if ($Build) {
    Write-Info "Starting stack with image rebuild (this can take a few minutes)..."
    docker compose up -d --build 2>&1 | Out-Null
  } else {
    Write-Info "Starting stack (docker compose up -d)..."
    docker compose up -d 2>&1 | Out-Null
  }
  if ($LASTEXITCODE -eq 0) {
    Write-Pass "docker compose stack started"
  } else {
    Write-Fail "docker compose up failed" "Run 'docker compose up -d' to see the error; check that ports 3000, 8080, 9090, 5432, 6379, 5000, 8086, 8883 are free."
  }
}

$expectedServices = @("delivery_postgres", "delivery_redis", "delivery_osrm", "delivery_influxdb", "delivery_mosquitto", "delivery_backend", "delivery_frontend")
foreach ($svc in $expectedServices) {
  $state = (docker inspect -f "{{.State.Status}}" $svc 2>$null)
  if ($LASTEXITCODE -eq 0 -and $state -eq "running") {
    Write-Pass "$svc is running"
  } else {
    Write-Fail "$svc is not running (state: $state)" "docker logs $svc --tail 40"
  }
}

# ---------------------------------------------------------------------------
Write-Step "5. Backend health and AI model"
# ---------------------------------------------------------------------------
$health = $null
for ($i = 0; $i -lt 45; $i++) {
  try {
    $health = Get-Json "$ApiBase/api/v1/health" 4
    if ($health.status -eq "UP") { break }
  } catch { }
  Start-Sleep -Seconds 2
}
if ($null -eq $health) {
  Write-Fail "Backend /api/v1/health did not become reachable" "docker logs delivery_backend --tail 60 (check Flyway migration, DB_PASSWORD, JWT_SECRET_KEY)."
} else {
  if ($health.status -eq "UP") { Write-Pass "Backend health status is UP" } else { Write-Fail "Backend health status is $($health.status)" "docker logs delivery_backend --tail 60" }
  if ($health.fraudModel -eq "loaded") { Write-Pass "Integrity model loaded" } else { Write-Fail "Integrity model not loaded (fraudModel=$($health.fraudModel))" "docker logs delivery_backend --tail 60" }
  if ($health.fraudTrees -and [int]$health.fraudTrees -gt 0) {
    Write-Pass "Model has $($health.fraudTrees) trees"
    if ([int]$health.fraudTrees -ne 120) { Write-Info "Expected 120 trees for model v2; current artifact reports $($health.fraudTrees)." }
  } else {
    Write-Fail "Model tree count missing or zero" "Check backend/src/main/resources/model artifact."
  }
}

try {
  $oidc = Get-Json "$ApiBase/api/v1/auth/oidc-config" 5
  if ($oidc.enabled) {
    Write-Info "Auth mode: OIDC enabled (issuer $($oidc.issuer)); Keycloak login expected."
  } else {
    Write-Pass "Auth mode: local JWT (OIDC disabled)"
  }
} catch {
  Write-Fail "Could not read /api/v1/auth/oidc-config" "Backend may not be ready yet."
}

try {
  $mgmt = Get-Json "$ManagementUrl/actuator/health" 5
  if ($mgmt.status -eq "UP") { Write-Pass "Management health UP ($ManagementUrl/actuator/health)" } else { Write-Fail "Management health is $($mgmt.status)" "docker logs delivery_backend --tail 40" }
} catch {
  Write-Fail "Management health endpoint unreachable at $ManagementUrl/actuator/health" "Check MANAGEMENT_PORT and compose port mapping 127.0.0.1:9090."
}

try {
  $prom = Invoke-WebRequest -UseBasicParsing -Uri "$ManagementUrl/actuator/prometheus" -TimeoutSec 6
  if ($prom.StatusCode -eq 200 -and $prom.Content -match "jvm_memory_used_bytes") {
    Write-Pass "Prometheus metrics exposed on management port ($([Math]::Round($prom.RawContentLength / 1024)) KB)"
  } else {
    Write-Fail "Prometheus endpoint answered without expected metrics" "Check actuator exposure in application.yml."
  }
} catch {
  Write-Fail "Prometheus endpoint unreachable at $ManagementUrl/actuator/prometheus" "Check ManagementSecurityConfig / port 9090."
}

# ---------------------------------------------------------------------------
Write-Step "6. OSRM routing"
# ---------------------------------------------------------------------------
$osrmUrl = "$OsrmUrl/route/v1/driving/-7.6311,33.5891;-7.5898,33.5731?overview=false"
$osrmOk = $false
for ($i = 0; $i -lt 20; $i++) {
  try {
    $route = Get-Json $osrmUrl 5
    if ($route.code -eq "Ok" -and $route.routes -and $route.routes[0].distance -gt 100) {
      Write-Pass "OSRM route Ok ($([Math]::Round($route.routes[0].distance)) m from Casablanca points)"
      $osrmOk = $true
      break
    }
  } catch { }
  Start-Sleep -Seconds 2
}
if (-not $osrmOk) {
  Write-Fail "OSRM is not answering with a real road route" "If distance is 0 or no route: osrm-data may not be prepared (scripts/prepare-osrm.sh). Check docker logs delivery_osrm."
}

# ---------------------------------------------------------------------------
Write-Step "7. InfluxDB and Mosquitto"
# ---------------------------------------------------------------------------
try {
  $influx = Get-Json "$InfluxUrl/health" 5
  if ($influx.status -eq "pass") { Write-Pass "InfluxDB health pass" } else { Write-Fail "InfluxDB health is $($influx.status)" "docker logs delivery_influxdb --tail 40" }
} catch {
  Write-Fail "InfluxDB health endpoint unreachable at $InfluxUrl/health" "docker logs delivery_influxdb --tail 40"
}

if (Test-Port "127.0.0.1" 8883 3000) {
  Write-Pass "Mosquitto TLS port 8883 is reachable on localhost"
  Write-Info "Before using the MQTT simulator, provision courier identities: python scripts/provision_mqtt_courier.py --all"
} else {
  Write-Fail "Mosquitto TLS port 8883 is not reachable" "Check infra/mosquitto/certs and docker logs delivery_mosquitto."
}

# ---------------------------------------------------------------------------
Write-Step "8. Frontend and proxy"
# ---------------------------------------------------------------------------
$frontendOk = $false
for ($i = 0; $i -lt 30; $i++) {
  try {
    $page = Invoke-WebRequest -UseBasicParsing -Uri "$FrontendUrl/login" -TimeoutSec 5
    if ($page.StatusCode -eq 200) { $frontendOk = $true; break }
  } catch { }
  Start-Sleep -Seconds 2
}
if ($frontendOk) { Write-Pass "Frontend /login answers 200 ($FrontendUrl)" } else { Write-Fail "Frontend /login is not reachable" "docker logs delivery_frontend --tail 40" }

try {
  $proxyHealth = Get-Json "$FrontendUrl/api/v1/health" 6
  if ($proxyHealth.status -eq "UP") { Write-Pass "Next.js /api proxy reaches the backend" } else { Write-Fail "Proxied health status is $($proxyHealth.status)" "Check BACKEND_URL and frontend logs." }
} catch {
  Write-Fail "Next.js /api proxy did not reach the backend" "docker logs delivery_frontend --tail 40; check BACKEND_URL in compose."
}

# ---------------------------------------------------------------------------
Write-Step "9. Demo accounts and API access"
# ---------------------------------------------------------------------------
$accounts = @(
  @{ email = "admin@swift.com"; role = "ADMIN" },
  @{ email = "courier1@swift.com"; role = "LIVREUR" },
  @{ email = "client1@swift.com"; role = "CLIENT" }
)
$adminToken = $null
$courierToken = $null
foreach ($acc in $accounts) {
  try {
    $login = Post-Json "$ApiBase/api/v1/auth/login" @{ email = $acc.email; password = $DemoPassword } 10
    if ($login.token -and $login.role -eq $acc.role) {
      Write-Pass "Login $($acc.email) -> $($login.role)"
      if ($acc.role -eq "ADMIN") { $adminToken = $login.token }
      if ($acc.role -eq "LIVREUR") { $courierToken = $login.token }
    } else {
      Write-Fail "Login $($acc.email) returned unexpected role/token" "Check demo seed and DEMO_PASSWORD/password123."
    }
  } catch {
    Write-Fail "Login failed for $($acc.email)" "Demo accounts missing or password differs. Seed runs with SPRING_PROFILES_ACTIVE=demo; see README."
  }
}

if ($adminToken) {
  try {
    $headers = @{ Authorization = "Bearer $adminToken" }
    $deliveriesRes = Invoke-WebRequest -UseBasicParsing -Uri "$ApiBase/api/v1/admin/deliveries" -Headers $headers -TimeoutSec 10
    $deliveries = (Convert-ResponseContent $deliveriesRes.Content) | ConvertFrom-Json
    Write-Pass "Admin deliveries endpoint reachable ($(@($deliveries).Count) deliveries)"
  } catch {
    Write-Fail "Admin deliveries endpoint failed" "Check backend logs and ABAC configuration."
  }
}

if ($courierToken) {
  # Security regression check: SSE must reject a token passed in the URL query
  # string (it must only accept Authorization: Bearer). Expect 401/403 quickly.
  $rejected = $false
  try {
    Invoke-WebRequest -UseBasicParsing -Uri "$ApiBase/api/v1/notifications/stream?token=$courierToken" -TimeoutSec 5 | Out-Null
  } catch {
    $code = $null
    if ($_.Exception.Response) { $code = [int]$_.Exception.Response.StatusCode }
    if ($code -eq 401 -or $code -eq 403) { $rejected = $true }
  }
  if ($rejected) {
    Write-Pass "SSE query-string token is rejected (Authorization header required)"
  } else {
    Write-Fail "SSE query-string token was not rejected with 401/403" "Check JwtAuthenticationFilter accepts only the Authorization header."
  }
}

# ---------------------------------------------------------------------------
Write-Host ""
if ($script:Failures.Count -eq 0) {
  Write-Host "DEMO PREFLIGHT: ALL CHECKS PASSED" -ForegroundColor Green
  Write-Host "  Frontend:   $FrontendUrl"
  Write-Host "  API:        $ApiBase"
  Write-Host "  Metrics:    $ManagementUrl/actuator/prometheus"
  Write-Host "  Reminders:  book a fresh order for each demo, keep MQTT provisioning in mind for the MQTT simulator,"
  Write-Host "              and record/keep your backup demo video."
  exit 0
} else {
  Write-Host "DEMO PREFLIGHT: $($script:Failures.Count) CHECK(S) FAILED" -ForegroundColor Red
  foreach ($f in $script:Failures) { Write-Host "  - $f" -ForegroundColor Red }
  exit 1
}
