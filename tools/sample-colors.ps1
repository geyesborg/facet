# Average colour of small patches at the same relative screen positions in the Rust debug view
# and the game window (from tools/screenshot.ps1), to compare colours numerically.
# Windows PowerShell 5.1: powershell.exe -File tools\sample-colors.ps1
param([double[]]$Ys = @(0.55, 0.7, 0.85), [double[]]$Xs = @(0.3, 0.5, 0.7))
Add-Type -AssemblyName System.Drawing
foreach ($f in 'rv-debug', 'rv-game') {
    $b = [System.Drawing.Bitmap]::FromFile("$env:TEMP\$f.png")
    $top = 32
    $h = $b.Height - $top
    Write-Output "$f ($($b.Width)x$($b.Height))"
    foreach ($fy in $Ys) {
        $line = "  y=$fy"
        foreach ($fx in $Xs) {
            $cx = [int]($b.Width * $fx); $cy = $top + [int]($h * $fy)
            $r = 0; $g = 0; $bl = 0; $n = 0
            for ($dx = -5; $dx -le 5; $dx++) { for ($dy = -5; $dy -le 5; $dy++) {
                $p = $b.GetPixel($cx + $dx, $cy + $dy); $r += $p.R; $g += $p.G; $bl += $p.B; $n++ } }
            $line += "  x={0}:({1},{2},{3})" -f $fx, [int]($r / $n), [int]($g / $n), [int]($bl / $n)
        }
        Write-Output $line
    }
    $b.Dispose()
}
