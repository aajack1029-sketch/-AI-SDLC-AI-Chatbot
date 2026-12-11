# Run this script from the repository root in Windows PowerShell 5.1 or PowerShell 7+.
$ErrorActionPreference = 'Stop'
$dataDir = Join-Path (Get-Location) 'demo/src/main/resources/Data'

$reportsPath = Join-Path $dataDir 'simulated_company_reports.json'
$reports = Get-Content -LiteralPath $reportsPath -Raw -Encoding UTF8 | ConvertFrom-Json
$taskCount = ($reports | ForEach-Object { $_.tasks.Count } | Measure-Object -Sum).Sum
$authorCount = ($reports | Select-Object -ExpandProperty author_uid -Unique | Measure-Object).Count
$dates = $reports | ForEach-Object { [datetime]::ParseExact($_.date, 'yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture) }

Write-Host '=== Canonical simulated company report dataset ==='
Write-Host ("Reports: {0}" -f $reports.Count)
Write-Host ("Tasks:   {0}" -f $taskCount)
Write-Host ("Authors: {0}" -f $authorCount)
Write-Host ("Dates:   {0:yyyy-MM-dd} to {1:yyyy-MM-dd}" -f (($dates | Measure-Object -Minimum).Minimum), (($dates | Measure-Object -Maximum).Maximum))

Write-Host "`n=== Other JSON file counts ==="
$files = @(
    'knowledge_docs.json',
    'company_policy.json',
    'onboarding_sop.json',
    'mentors.json',
    'mentor_modules.json',
    'onboarding_profiles.json',
    'onboarding_steps.json',
    'user_authors.json',
    'ground_truth_testset.json',
    'intent_testset.json',
    'mock_daily_reports.json',
    'mock_daily_tasks.json'
)
foreach ($file in $files) {
    $path = Join-Path $dataDir $file
    $items = Get-Content -LiteralPath $path -Raw -Encoding UTF8 | ConvertFrom-Json
    Write-Host ('{0}: {1}' -f $file, $items.Count)
}
