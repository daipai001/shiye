param(
  [string]$OutputDir = (Join-Path $PSScriptRoot '..\dist')
)

$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '..\frontend\user-extension-wxt'

Push-Location $root
try {
  npm run build
  if ($LASTEXITCODE -ne 0) { throw 'chrome build failed' }
  npm run build:firefox
  if ($LASTEXITCODE -ne 0) { throw 'firefox build failed' }
  npm run zip
  if ($LASTEXITCODE -ne 0) { throw 'chrome zip failed' }
  npm run zip:firefox
  if ($LASTEXITCODE -ne 0) { throw 'firefox zip failed' }

  New-Item -ItemType Directory -Force -Path $OutputDir | Out-Null
  Copy-Item '.output\*.zip' $OutputDir -Force
  Write-Host 'extension packages created:'
  Get-ChildItem $OutputDir -Filter 'shiye-extension-*.zip' | ForEach-Object {
    Write-Host "  $($_.FullName)"
  }
} finally {
  Pop-Location
}
