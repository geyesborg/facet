# Launch the dev instance with meshdump capture enabled. Env vars do not
# cross WSL->Windows unless WSLENV lists them, so set it here in PowerShell.
$env:RUSTVULKAN_MESHDUMP = 'C:/Users/Matthew/CascadeProjects/rustvulkan/build/meshdump'
& "$PSScriptRoot\..\dev-run-agent.ps1" -WaitSeconds 100
