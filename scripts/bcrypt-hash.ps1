# Prints a BCrypt hash for an approver password (U6 / F16), using Spring Security from the
# project's own classpath: no new dependency. The password is read without echo.
# Usage: .\scripts\bcrypt-hash.ps1
$ErrorActionPreference = 'Stop'
Set-Location (Join-Path $PSScriptRoot '..')
$cpFile = 'target/bcrypt-classpath.txt'
if (-not (Test-Path $cpFile) -or (Get-Item $cpFile).Length -eq 0) {
  & .\mvnw.cmd -q -B dependency:build-classpath "-Dmdep.outputFile=$cpFile" '-Dmdep.includeScope=runtime' | Out-Null
}
& java -cp (Get-Content $cpFile -Raw).Trim() scripts/BcryptHash.java
