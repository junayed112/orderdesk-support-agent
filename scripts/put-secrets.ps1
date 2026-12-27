# U8 / F22: Windows entry point for scripts/put-secrets.sh, run through Git Bash so there is one
# implementation. See the .sh for what it writes and the variables it reads. Needs the AWS CLI.
# Usage: .\scripts\put-secrets.ps1 [--dry-run]
$ErrorActionPreference = 'Stop'
# Git Bash first: a bare "bash" on Windows can be WSL's, which cannot see this checkout's paths.
$bash = Join-Path $env:ProgramFiles 'Git\bin\bash.exe'
if (-not (Test-Path $bash)) {
  $cmd = Get-Command bash -ErrorAction SilentlyContinue
  if (-not $cmd) { throw 'Git Bash is needed (https://git-scm.com/download/win).' }
  $bash = $cmd.Source
}
& $bash (Join-Path $PSScriptRoot 'put-secrets.sh') @args
exit $LASTEXITCODE
