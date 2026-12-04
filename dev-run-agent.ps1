# Agent wrapper: dev-run.ps1 with the full user PATH (cargo) in the process environment.
# Needed because shells spawned outside a Windows login session don't inherit user PATH entries.
$userPath = [Environment]::GetEnvironmentVariable("PATH", "User")
$machinePath = [Environment]::GetEnvironmentVariable("PATH", "Machine")
$env:PATH = "$machinePath;$userPath;$env:PATH"
& "$PSScriptRoot\dev-run.ps1" @args
