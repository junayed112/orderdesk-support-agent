# F21 (U7): Windows entry point for load/verify.sh, run through Git Bash so there is one implementation.
# See the .sh for what it does. Usage: .\load\verify.ps1 [arguments of the .sh]
$ErrorActionPreference = 'Stop'
$bash = Get-Command bash -ErrorAction SilentlyContinue
if (-not $bash) {
  $gitBash = Join-Path $env:ProgramFiles 'Git\bin\bash.exe'
  if (-not (Test-Path $gitBash)) { throw 'Git Bash is needed (https://git-scm.com/download/win).' }
  $bash = $gitBash
}
& $bash (Join-Path $PSScriptRoot 'verify.sh') @args
exit $LASTEXITCODE
