<#
.SYNOPSIS
  備份 Qdrant 全部 collection（snapshot）與 H2 資料庫檔，並寫入 manifest.json 供還原後核對。

.EXAMPLE
  .\backup.ps1
  .\backup.ps1 -OutDir D:\backups\chatbot -Keep 14

.NOTES
  - 這支腳本是依 Qdrant REST API 與 H2 檔案資料庫的行為撰寫，尚未在正式主機驗證。
    第一次使用請在測試環境執行一次，並用 restore.ps1 做還原演練。
  - H2 是檔案資料庫：複製時後端若正在寫入，可能得到不一致的檔案。
    請在離峰、或先停止後端再備份；正式環境換成 PostgreSQL 後請改用 pg_dump。
  - 備份內容含日報等資料，請放在受控位置並設定存取權限，不要放進 Git。
#>
param(
    [string]$QdrantUrl = "http://localhost:6333",
    [string]$QdrantApiKey = $env:QDRANT_API_KEY,
    [string]$DataDir = (Join-Path $PSScriptRoot "..\..\demo\data"),
    [string]$OutDir = (Join-Path $PSScriptRoot "backups"),
    [int]$Keep = 14
)

$ErrorActionPreference = "Stop"
$headers = @{}
if ($QdrantApiKey) { $headers["api-key"] = $QdrantApiKey }

$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$dest = Join-Path $OutDir $stamp
New-Item -ItemType Directory -Path $dest -Force | Out-Null

$manifest = [ordered]@{
    created_at  = (Get-Date).ToString("o")
    qdrant_url  = $QdrantUrl
    collections = @()
    h2_files    = @()
}

# 1. Qdrant：每個 collection 各做一份 snapshot 並下載
$collections = (Invoke-RestMethod -Uri "$QdrantUrl/collections" -Headers $headers).result.collections
foreach ($c in $collections) {
    $name = $c.name
    $snap = (Invoke-RestMethod -Method Post -Uri "$QdrantUrl/collections/$name/snapshots" -Headers $headers).result
    $file = Join-Path $dest ("{0}__{1}" -f $name, $snap.name)
    Invoke-WebRequest -Uri "$QdrantUrl/collections/$name/snapshots/$($snap.name)" -Headers $headers -OutFile $file
    $points = (Invoke-RestMethod -Uri "$QdrantUrl/collections/$name" -Headers $headers).result.points_count
    $manifest.collections += [ordered]@{
        name         = $name
        file         = (Split-Path $file -Leaf)
        points_count = $points
        sha256       = (Get-FileHash $file -Algorithm SHA256).Hash
    }
    Write-Host "Qdrant $name : $points points -> $(Split-Path $file -Leaf)"
}

# 2. H2 資料庫檔
if (Test-Path $DataDir) {
    Get-ChildItem -Path $DataDir -Filter "daily_reports*" -File | ForEach-Object {
        Copy-Item $_.FullName -Destination $dest
        $manifest.h2_files += [ordered]@{
            file   = $_.Name
            sha256 = (Get-FileHash (Join-Path $dest $_.Name) -Algorithm SHA256).Hash
        }
        Write-Host "H2 $($_.Name)"
    }
} else {
    Write-Warning "找不到 H2 資料夾 $DataDir，只備份了 Qdrant。"
}

$manifest | ConvertTo-Json -Depth 5 | Set-Content -Path (Join-Path $dest "manifest.json") -Encoding UTF8

# 3. 只保留最近 $Keep 份
Get-ChildItem -Path $OutDir -Directory | Sort-Object Name -Descending | Select-Object -Skip $Keep |
    ForEach-Object { Remove-Item $_.FullName -Recurse -Force; Write-Host "刪除舊備份 $($_.Name)" }

Write-Host "完成：$dest"
