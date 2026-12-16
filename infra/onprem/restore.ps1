<#
.SYNOPSIS
  從 backup.ps1 產生的資料夾還原 Qdrant snapshot 與 H2 檔案，並核對筆數。

.EXAMPLE
  .\restore.ps1 -BackupDir .\backups\20261216-030000
  .\restore.ps1 -BackupDir .\backups\20261216-030000 -RestoreH2 -DataDir ..\..\demo\data

.NOTES
  - 尚未在正式主機驗證，請先在測試環境做還原演練（見 docs/deployment/onprem-deployment-and-backup.md）。
  - 還原 H2 前必須先停止後端，並會覆蓋現有的 daily_reports* 檔案。
  - 上傳 snapshot 使用 curl.exe（Windows 10 以上內建）。
#>
param(
    [Parameter(Mandatory = $true)][string]$BackupDir,
    [string]$QdrantUrl = "http://localhost:6333",
    [string]$QdrantApiKey = $env:QDRANT_API_KEY,
    [string]$DataDir = (Join-Path $PSScriptRoot "..\..\demo\data"),
    [switch]$RestoreH2
)

$ErrorActionPreference = "Stop"
$manifestPath = Join-Path $BackupDir "manifest.json"
if (-not (Test-Path $manifestPath)) { throw "找不到 $manifestPath" }
$manifest = Get-Content $manifestPath -Raw -Encoding UTF8 | ConvertFrom-Json

$headers = @{}
$curlHeader = @()
if ($QdrantApiKey) { $headers["api-key"] = $QdrantApiKey; $curlHeader = @("-H", "api-key: $QdrantApiKey") }

$failed = 0
foreach ($c in $manifest.collections) {
    $file = Join-Path $BackupDir $c.file
    $hash = (Get-FileHash $file -Algorithm SHA256).Hash
    if ($hash -ne $c.sha256) { Write-Warning "$($c.name)：檔案雜湊與 manifest 不符，略過"; $failed++; continue }

    Write-Host "還原 $($c.name) ..."
    & curl.exe -sS -X POST "$QdrantUrl/collections/$($c.name)/snapshots/upload?priority=snapshot" @curlHeader -F "snapshot=@$file" | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Warning "$($c.name)：上傳失敗"; $failed++; continue }

    $now = (Invoke-RestMethod -Uri "$QdrantUrl/collections/$($c.name)" -Headers $headers).result.points_count
    if ($now -eq $c.points_count) {
        Write-Host "  OK  筆數 $now"
    } else {
        Write-Warning "  筆數不符：備份時 $($c.points_count)，現在 $now"
        $failed++
    }
}

if ($RestoreH2) {
    Write-Host "還原 H2 前請確認後端已停止。"
    foreach ($f in $manifest.h2_files) {
        $src = Join-Path $BackupDir $f.file
        if ((Get-FileHash $src -Algorithm SHA256).Hash -ne $f.sha256) { Write-Warning "$($f.file)：雜湊不符，略過"; $failed++; continue }
        New-Item -ItemType Directory -Path $DataDir -Force | Out-Null
        Copy-Item $src -Destination $DataDir -Force
        Write-Host "H2 已還原 $($f.file)"
    }
}

if ($failed -gt 0) { Write-Error "還原完成但有 $failed 項異常，請檢查上面的警告。"; exit 1 }
Write-Host "還原完成，全部核對通過。"
