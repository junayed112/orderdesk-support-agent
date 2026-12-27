# U8 / F24: Windows entry point for scripts/check-provider-refunds.sh, run through Git Bash so there
# is one implementation. See the .sh for what it does and its arguments.
# Usage: .\scripts\check-provider-refunds.ps1 [mock-url | --file <refunds.json> | --self-test]
$ErrorActionPreference = 'Stop'
# Git Bash first: a bare "bash" on Windows can be WSL's, which cannot see this checkout's paths.
$bash = Join-Path $env:ProgramFiles 'Git\bin\bash.exe'
if (-not (Test-Path $bash)) {
  $cmd = Get-Command bash -ErrorAction SilentlyContinue
  if (-not $cmd) { throw 'Git Bash is needed (https://git-scm.com/download/win).' }
  $bash = $cmd.Source
}
& $bash (Join-Path $PSScriptRoot 'check-provider-refunds.sh') @args
exit $LASTEXITCODE
