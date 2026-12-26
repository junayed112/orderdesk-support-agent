# F18 (U6 Q12): Windows entry point for scripts/kill-mid-refund.sh, run through Git Bash so there is
# one implementation. See the .sh for what it does and the variables it needs.
# Usage: .\scripts\kill-mid-refund.ps1 [runs, default 5]
param([int]$Runs = 5)
$ErrorActionPreference = 'Stop'
$bash = Get-Command bash -ErrorAction SilentlyContinue
if (-not $bash) {
  $gitBash = Join-Path $env:ProgramFiles 'Git\bin\bash.exe'
  if (-not (Test-Path $gitBash)) { throw 'Git Bash is needed (https://git-scm.com/download/win).' }
  $bash = $gitBash
}
& $bash (Join-Path $PSScriptRoot 'kill-mid-refund.sh') $Runs
exit $LASTEXITCODE
