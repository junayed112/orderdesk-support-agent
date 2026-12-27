# U8 / F24: Windows entry point for scripts/replay-events.sh, run through Git Bash so there is one
# implementation. See the .sh for what it does, its arguments and the variables it needs.
# Usage: .\scripts\replay-events.ps1 [base-url | --dry-run]
$ErrorActionPreference = 'Stop'
# Git Bash first: a bare "bash" on Windows can be WSL's, which cannot see this checkout's paths.
$bash = Join-Path $env:ProgramFiles 'Git\bin\bash.exe'
if (-not (Test-Path $bash)) {
  $cmd = Get-Command bash -ErrorAction SilentlyContinue
  if (-not $cmd) { throw 'Git Bash is needed (https://git-scm.com/download/win).' }
  $bash = $cmd.Source
}
& $bash (Join-Path $PSScriptRoot 'replay-events.sh') @args
exit $LASTEXITCODE
