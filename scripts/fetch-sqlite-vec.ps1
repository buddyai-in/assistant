# XQ-P0-07: PowerShell equivalent of fetch-sqlite-vec.sh (Windows CI). Downloads the pinned
# sqlite-vec archive(s) into the test cache and verifies them against sqlite-vec.sha256.
# Usage: scripts/fetch-sqlite-vec.ps1 [-All]
# Env:   BUDDYAI_SQLITE_VEC_CACHE, BUDDYAI_SQLITE_VEC_BASE_URL (see the .sh script)
param([switch]$All)
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$sums = Join-Path $root 'core/buddyai-core-storage/src/main/resources/sqlite-vec.sha256'
$lines = Get-Content $sums
$tag = ($lines | Where-Object { $_ -match '^# release-tag:\s*(.+)$' } | Select-Object -First 1) -replace '^# release-tag:\s*', ''
$version = $tag.Trim().TrimStart('v')
$base = $env:BUDDYAI_SQLITE_VEC_BASE_URL
if (-not $base) {
  $base = (($lines | Where-Object { $_ -match '^# origin:\s*(.+)$' } | Select-Object -First 1) -replace '^# origin:\s*', '').Trim()
}
$base = $base.TrimEnd('/')
$cache = $env:BUDDYAI_SQLITE_VEC_CACHE
if (-not $cache) { $cache = Join-Path $HOME ".cache/buddyai-test/sqlite-vec/$version" }

$arch = if ([System.Runtime.InteropServices.RuntimeInformation]::OSArchitecture -eq 'Arm64') { 'aarch64' } else { 'x86_64' }
# CI runs this script with pwsh on every OS, so detect the OS (Windows PowerShell 5.1 lacks $IsWindows).
$os = if ($PSVersionTable.PSVersion.Major -lt 6 -or $IsWindows) { 'windows' } elseif ($IsMacOS) { 'macos' } else { 'linux' }
$pattern = if ($All) { 'loadable-' } else { "loadable-$os-$arch\." }

New-Item -ItemType Directory -Force -Path $cache | Out-Null
$status = 0
$found = $false
foreach ($line in $lines) {
  $t = $line.Trim()
  if ($t -eq '' -or $t.StartsWith('#')) { continue }
  $parts = $t -split '\s+', 2
  $expected = $parts[0].ToLowerInvariant(); $name = $parts[1].Trim()
  if ($name -notmatch $pattern) { continue }
  $found = $true
  $target = Join-Path $cache $name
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
    [Console]::Error.WriteLine("CHECKSUM MISMATCH for ${name}: expected $expected, got $actual (archive rejected)")
    $status = 1; continue
  }
  Move-Item -Force $tmp $target
  Write-Host "ok (fetched): $name"
}
if (-not $found) { [Console]::Error.WriteLine("no pinned archive for $os-$arch in $sums"); $status = 1 }
exit $status
