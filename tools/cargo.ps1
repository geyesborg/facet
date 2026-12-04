# cargo wrapper with the full user PATH (same fix as dev-run-agent.ps1).
$userPath = [Environment]::GetEnvironmentVariable('PATH', 'User')
$machinePath = [Environment]::GetEnvironmentVariable('PATH', 'Machine')
$env:PATH = "$machinePath;$userPath;$env:PATH"
Set-Location "$PSScriptRoot\..\native"
& cargo @args
