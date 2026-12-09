# CP-P1-03: PowerShell equivalent of fetch-model.sh (Windows CI). Downloads the pinned embedding model and
# tokenizer.json into the cache and verifies each file against core/buddyai-core-memory/embedding-model.sha256.
# Usage: scripts/fetch-model.ps1 [-TokenizerOnly]
# Env:   BUDDYAI_MODEL_CACHE, BUDDYAI_MODEL_BASE_URL (see the .sh script)
param([switch]$TokenizerOnly)
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$sums = Join-Path $root 'core/buddyai-core-memory/embedding-model.sha256'
$lines = Get-Content $sums
$revision = (($lines | Where-Object { $_ -match '^# revision:\s*(.+)$' } | Select-Object -First 1) -replace '^# revision:\s*', '').Trim()
$base = $env:BUDDYAI_MODEL_BASE_URL
if (-not $base) {
  $base = (($lines | Where-Object { $_ -match '^# origin:\s*(.+)$' } | Select-Object -First 1) -replace '^# origin:\s*', '').Trim()
}
$base = $base.TrimEnd('/')
$cache = $env:BUDDYAI_MODEL_CACHE
if (-not $cache) { $cache = Join-Path $HOME ".cache/buddyai-test/embedding-model/$revision" }

$status = 0
foreach ($line in $lines) {
  $t = $line.Trim()
  if ($t -eq '' -or $t.StartsWith('#')) { continue }
  $parts = $t -split '\s+', 2
  $expected = $parts[0].ToLowerInvariant(); $name = $parts[1].Trim()
  if ($TokenizerOnly -and $name -ne 'tokenizer.json') { continue }
  $target = Join-Path $cache $name
  New-Item -ItemType Directory -Force -Path (Split-Path -Parent $target) | Out-Null
  if ((Test-Path $target) -and ((Get-FileHash $target -Algorithm SHA256).Hash.ToLowerInvariant() -eq $expected)) {
    Write-Host "ok (cached): $name"; continue
  }
  $tmp = Join-Path $cache ("download." + [guid]::NewGuid().ToString('N'))
  try {
    Invoke-WebRequest -Uri "$base/$name" -OutFile $tmp -UseBasicParsing
  } catch {
    Remove-Item -Force -ErrorAction SilentlyContinue $tmp
    [Console]::Error.WriteLine("download failed: $base/$name")
    $status = 1; continue
  }
  $actual = (Get-FileHash $tmp -Algorithm SHA256).Hash.ToLowerInvariant()
  if ($actual -ne $expected) {
    Remove-Item -Force $tmp
    [Console]::Error.WriteLine("CHECKSUM MISMATCH for ${name}: expected $expected, got $actual (file rejected)")
    $status = 1; continue
  }
  Move-Item -Force $tmp $target
  Write-Host "ok (fetched): $name"
}
exit $status
