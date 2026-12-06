# Build, deploy to the selected Prism instance, launch it, and print the relevant log lines.
#   -Instance stock     Cleanroom 0.7.14 through CleanroomRelauncher (Forge 2864 + relauncher mod)
#   -Instance wide-ids  local Cleanroom build from ..\cleanroom-wide-ids (MMC pack, wide IDs)
# Only the selected instance is deployed to and launched.
#   -AcquireProfile     builds the diagnostic jar with the acquire-profile cargo feature
param([int]$WaitSeconds = 45, [switch]$NoLaunch, [ValidateSet('stock', 'wide-ids')][string]$Instance = 'wide-ids', [switch]$AcquireProfile)
$ErrorActionPreference = 'Stop'
# Build JDK: the pinned one if it is still installed, else the newest installed
# Adoptium JDK 26 or 25 (JDK updates remove the previous folder).
$jdk = 'C:\Program Files\Eclipse Adoptium\jdk-26.0.2.101-hotspot'
if (-not (Test-Path "$jdk\bin\java.exe")) {
    $jdk = Get-ChildItem 'C:\Program Files\Eclipse Adoptium' -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '^jdk-(25|26)\.' -and (Test-Path "$($_.FullName)\bin\java.exe") } |
        Sort-Object { [version](($_.Name -replace '^jdk-', '') -replace '-hotspot$', '') } -Descending |
        Select-Object -First 1 -ExpandProperty FullName
    if (-not $jdk) { throw 'no JDK 25/26 found under C:\Program Files\Eclipse Adoptium' }
    Write-Host "build JDK: $jdk"
}
$env:JAVA_HOME = $jdk
$env:GRADLE_OPTS = '--enable-native-access=ALL-UNNAMED'
Set-Location $PSScriptRoot
$buildArgs = @('reobfJar', '--console=plain', '-q')
if ($AcquireProfile) { $buildArgs += '-PrustvulkanAcquireProfile=true' }
# Cargo/gradle write progress to stderr; under 'Stop' a redirected stderr line
# aborts the script. The exit code is the real failure signal.
& { $ErrorActionPreference = 'Continue'; .\gradlew.bat @buildArgs }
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
foreach ($name in @($instances[$Instance])) {
    $mods = "$root\$name\minecraft\mods"
    if (-not (Test-Path $mods)) { continue }
    Copy-Item $jar "$mods\rustvulkan.jar" -Force
    if ((Get-FileHash $jar).Hash -ne (Get-FileHash "$mods\rustvulkan.jar").Hash) { throw "deployed jar differs in $name" }
}
if ($NoLaunch) { return }
$game = "$root\$($instances[$Instance])\minecraft"
Remove-Item "$game\logs\rustvulkan.log", "$game\logs\latest.log" -ErrorAction SilentlyContinue
Start-Process 'C:\Users\Matthew\AppData\Local\Programs\PrismLauncher\prismlauncher.exe' -ArgumentList '-l', "`"$($instances[$Instance])`""
# Prism's "Low free memory" QMessageBox blocks -l launches with no timeout (the
# console opens, the JVM never spawns). Answer "Yes" if it shows up.
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$ua = [System.Windows.Automation.AutomationElement]
for ($i = 0; $i -lt 20; $i++) {
    Start-Sleep -Milliseconds 500
    $prism = Get-Process prismlauncher -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $prism) { continue }
    $byPid = New-Object System.Windows.Automation.PropertyCondition($ua::ProcessIdProperty, $prism.Id)
    $box = $ua::RootElement.FindAll([System.Windows.Automation.TreeScope]::Children, $byPid) |
        Where-Object { $_.Current.ClassName -eq 'QMessageBox' -and $_.Current.Name -match 'Low free memory' } | Select-Object -First 1
    if (-not $box) { continue }
    $yes = New-Object System.Windows.Automation.PropertyCondition($ua::NameProperty, 'Yes')
    $button = $box.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $yes)
    if ($button) {
        $button.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern).Invoke()
        Write-Host 'answered Prism low-free-memory prompt (launch anyway)'
        break
    }
}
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
