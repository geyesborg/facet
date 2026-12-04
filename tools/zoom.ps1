param([string]$src, [string]$dst, [int]$x, [int]$y, [int]$w, [int]$h, [int]$scale = 4)
Add-Type -AssemblyName System.Drawing
$img = [System.Drawing.Image]::FromFile($src)
$rect = New-Object System.Drawing.Rectangle $x, $y, $w, $h
$crop = $img.Clone($rect, $img.PixelFormat)
$big = New-Object System.Drawing.Bitmap ($w * $scale), ($h * $scale)
$g = [System.Drawing.Graphics]::FromImage($big)
$g.InterpolationMode = 'NearestNeighbor'
$g.DrawImage($crop, 0, 0, $w * $scale, $h * $scale)
$big.Save($dst)
$g.Dispose()
$img.Dispose()
