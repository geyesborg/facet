param([string]$JvmArgsValue = "")
$cfg = 'C:\Users\Matthew\AppData\Roaming\PrismLauncher\instances\1.12.2 Rust-Vulkan wide-ids\instance.cfg'
$lines = Get-Content $cfg
$out = foreach ($line in $lines) {
    if ($line -like 'JvmArgs=*') { "JvmArgs=$JvmArgsValue" } else { $line }
}
Set-Content -Path $cfg -Value $out
Select-String -Path $cfg -Pattern '^JvmArgs' | ForEach-Object { $_.Line }
