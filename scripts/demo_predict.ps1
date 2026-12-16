param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$Email = "admin@swift.com",
    [string]$Password = "password123"
)

$ErrorActionPreference = "Stop"

Write-Host "Health:"
$health = Invoke-RestMethod -Uri "$BaseUrl/api/v1/health" -TimeoutSec 15
$health | ConvertTo-Json -Compress

$admin = Invoke-RestMethod -Method Post `
    -Uri "$BaseUrl/api/v1/auth/login" `
    -ContentType "application/json" `
    -Body (@{ email = $Email; password = $Password } | ConvertTo-Json -Compress) `
    -TimeoutSec 20

$headers = @{ Authorization = "Bearer $($admin.token)" }

$vectors = [ordered]@{
    normal = [ordered]@{
        speedMps = 14.625024987489027
        accelMps2 = -0.01960246729004691
        distanceToTargetM = 2760.534991864168
        progressRatio = 0.45630578228878105
        headingChangeDeg = 28.047888420037395
        targetBearingErr = 60.587412285492405
        stallSeconds = 70.0
        progressRate = 7.468776808697749
    }
    sprint = [ordered]@{
        speedMps = 58.56112611006381
        accelMps2 = 1.8913239107107713
        distanceToTargetM = 4136.541319494003
        progressRatio = 0.29006207512640103
        headingChangeDeg = 112.41960822547014
        targetBearingErr = 42.85329801172918
        stallSeconds = 0.0
        progressRate = 44.66340652233284
    }
    parked = [ordered]@{
        speedMps = 0.7192267167494404
        accelMps2 = 0.06792333850560438
        distanceToTargetM = 3624.1939308113406
        progressRatio = 0.046394248166461316
        headingChangeDeg = 68.2827701106932
        targetBearingErr = 2.8103065649787595
        stallSeconds = 430.0
        progressRate = 0.7183634609975798
    }
}

$results = foreach ($name in $vectors.Keys) {
    $body = $vectors[$name] | ConvertTo-Json -Compress
    $r = Invoke-RestMethod -Method Post `
        -Uri "$BaseUrl/api/v1/admin/fraud/predict" `
        -ContentType "application/json" `
        -Headers $headers `
        -Body $body `
        -TimeoutSec 20
    [pscustomobject]@{
        vector = $name
        score = [math]::Round($r.score, 6)
        threshold = [math]::Round($r.threshold, 6)
        fraud = $r.fraud
        trees = $r.trees
        synthetic = $r.synthetic
    }
}

$results | Format-Table -AutoSize
