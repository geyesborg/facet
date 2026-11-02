# Build, deploy to the Prism instances, launch one, and print the relevant log lines.
#   -Instance stock     Cleanroom 0.7.14 through CleanroomRelauncher (Forge 2864 + relauncher mod)
#   -Instance wide-ids  local Cleanroom build from ..\cleanroom-wide-ids (MMC pack, wide IDs)
# The jar is always deployed to both, so they never drift apart.
param([int]$WaitSeconds = 45, [switch]$NoLaunch, [ValidateSet('stock', 'wide-ids')][string]$Instance = 'wide-ids')
$ErrorActionPreference = 'Stop'
$env:JAVA_HOME = 'C:\Program Files\Eclipse Adoptium\jdk-25.0.5.8-hotspot'
$env:GRADLE_OPTS = '--enable-native-access=ALL-UNNAMED'
Set-Location $PSScriptRoot
.\gradlew.bat reobfJar --console=plain -q
if ($LASTEXITCODE -ne 0) { throw 'build failed' }
# The version (and so the file name) changes with every commit; take the jar this build produced.
$jar = Get-ChildItem 'build\libs\rustvulkan-*.jar' |
    Where-Object { $_.Name -notmatch '-(mcp|sources|javadoc)\.jar$' } |
    Sort-Object LastWriteTime | Select-Object -Last 1 -ExpandProperty FullName
Write-Host "deploying $(Split-Path $jar -Leaf)"
$instances = @{
    'stock'    = '1.12.2 Cleanroom-Rust-Vulkan Mod'
    'wide-ids' = '1.12.2 Rust-Vulkan wide-ids'
}
$root = 'C:\Users\Matthew\AppData\Roaming\PrismLauncher\instances'
foreach ($name in $instances.Values) {
    $mods = "$root\$name\minecraft\mods"
    if (-not (Test-Path $mods)) { continue }
    Copy-Item $jar "$mods\rustvulkan.jar" -Force
    if ((Get-FileHash $jar).Hash -ne (Get-FileHash "$mods\rustvulkan.jar").Hash) { throw "deployed jar differs in $name" }
}
if ($NoLaunch) { return }
$game = "$root\$($instances[$Instance])\minecraft"
Remove-Item "$game\logs\rustvulkan.log", "$game\logs\latest.log" -ErrorAction SilentlyContinue
Start-Process 'C:\Users\Matthew\AppData\Local\Programs\PrismLauncher\prismlauncher.exe' -ArgumentList '-l', "`"$($instances[$Instance])`""
Start-Sleep $WaitSeconds
Write-Host '--- latest.log'
Select-String -Path "$game\logs\latest.log" -Pattern 'Rust Vulkan|ERROR|FATAL|Exception|Stopping' | Select-Object -Last 30 | ForEach-Object Line
Write-Host '--- rustvulkan.log'
Get-Content "$game\logs\rustvulkan.log" -ErrorAction SilentlyContinue
Write-Host '--- prism console (tail)'
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$p = Get-Process prismlauncher | Where-Object MainWindowTitle -match 'Console window' | Select-Object -First 1
if ($p) {
    $root = [System.Windows.Automation.AutomationElement]::FromHandle($p.MainWindowHandle)
    foreach ($e in $root.FindAll([System.Windows.Automation.TreeScope]::Descendants, [System.Windows.Automation.Condition]::TrueCondition)) {
        try {
            $t = $e.GetCurrentPattern([System.Windows.Automation.TextPattern]::Pattern).DocumentRange.GetText(-1)
            $t.Substring([Math]::Max(0, $t.Length - 3500))
        } catch { }
    }
}
