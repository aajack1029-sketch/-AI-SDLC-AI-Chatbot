<#
  專題開發環境檢查與安裝 (Windows PowerShell 5.1 / 7+)
  用法（在專案根目錄）:
    powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\setup-dev-env.ps1
  只做「檢查」，缺少的工具會用 winget 提示安裝；不會修改專案程式碼，也不會寫入任何金鑰。
#>
$ErrorActionPreference = 'Continue'
$results = @()

function Test-Tool($name, $cmd, $versionArgs, $wingetId, $minMajor) {
    $found = Get-Command $cmd -ErrorAction SilentlyContinue
    if (-not $found) {
        $script:results += [pscustomobject]@{ Tool=$name; Status='MISSING'; Detail="winget install $wingetId" }
        return
    }
    $ver = (& $cmd $versionArgs 2>&1 | Select-Object -First 1) -join ''
    $script:results += [pscustomobject]@{ Tool=$name; Status='OK'; Detail=$ver }
}

Test-Tool 'Git'     'git'    '--version' 'Git.Git'
Test-Tool 'Java 17+' 'java'  '-version'  'EclipseAdoptium.Temurin.17.JDK'
Test-Tool 'Node.js' 'node'   '--version' 'OpenJS.NodeJS.LTS'
Test-Tool 'npm'     'npm'    '--version' 'OpenJS.NodeJS.LTS'
Test-Tool 'Docker'  'docker' '--version' 'Docker.DockerDesktop'

# Docker daemon + Qdrant
$qdrant = 'not checked'
if (Get-Command docker -ErrorAction SilentlyContinue) {
    docker info *> $null
    if ($LASTEXITCODE -ne 0) { $qdrant = 'Docker Desktop 尚未啟動，請先開啟後重跑' }
    else {
        $running = docker ps --filter "name=qdrant-dev-v1-18" --format "{{.Status}}"
        if ($running) { $qdrant = "running: $running" }
        else {
            $exists = docker ps -a --filter "name=qdrant-dev-v1-18" --format "{{.Names}}"
            if ($exists) { docker start qdrant-dev-v1-18 *> $null; $qdrant = 'started existing container' }
            else {
                docker run -d --name qdrant-dev-v1-18 -p 6333:6333 -p 6334:6334 qdrant/qdrant:v1.18.0 *> $null
                $qdrant = if ($LASTEXITCODE -eq 0) { 'created and started' } else { 'FAILED to start (port 6333 被占用?)' }
            }
        }
    }
}
$results += [pscustomobject]@{ Tool='Qdrant (6333)'; Status=''; Detail=$qdrant }

# Qdrant HTTP health
try { $r = Invoke-WebRequest -Uri 'http://localhost:6333/healthz' -UseBasicParsing -TimeoutSec 5; $h = "HTTP $($r.StatusCode)" }
catch { $h = 'unreachable' }
$results += [pscustomobject]@{ Tool='Qdrant health'; Status=''; Detail=$h }

# 環境變數（只顯示有沒有設定，不顯示內容）
foreach ($v in 'GOOGLE_API_KEY','FIREBASE_PROJECT_ID','JWT_ISSUER_URI','GITHUB_TOKEN','GITHUB_REPO') {
    $set = if ([Environment]::GetEnvironmentVariable($v)) { 'set' } else { 'NOT set' }
    $results += [pscustomobject]@{ Tool="env:$v"; Status=''; Detail=$set }
}

$results | Format-Table -AutoSize -Wrap
Write-Host "`n下一步: cd demo; .\mvnw.cmd -q test   (後端測試)    cd my-ai-ui; npm ci; npm run build   (前端)"
