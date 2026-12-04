# Pixel comparison of the Rust debug view against the game window.
# Resizes the Rust window so its client area matches the game's exactly (same aspect, so the
# same FOV shows the same image), captures both client areas, and writes:
#   $OutDir\cmp-game.png, cmp-rust.png, cmp-diff.png (|difference| x4, black = identical)
# plus mean absolute difference per channel and the share of pixels within a tolerance.
# Hide the HUD (F1) and turn off view bobbing in the game for a clean comparison.
# Windows PowerShell 5.1: powershell.exe -File tools\compare.ps1
param([string]$OutDir = $env:TEMP, [int]$Tolerance = 8, [int]$SettleMs = 1500)
Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition @'
using System; using System.Drawing; using System.Drawing.Imaging; using System.Runtime.InteropServices; using System.Text;
public static class Cmp {
  delegate bool EnumProc(IntPtr h, IntPtr p);
  [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc f, IntPtr p);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] static extern bool GetClientRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] static extern bool SetWindowPos(IntPtr h, IntPtr after, int x, int y, int w, int hgt, uint flags);
  [DllImport("user32.dll")] static extern bool PrintWindow(IntPtr h, IntPtr hdc, uint f);
  [DllImport("user32.dll")] static extern bool IsIconic(IntPtr h);
  [DllImport("user32.dll")] static extern bool ShowWindow(IntPtr h, int cmd);
  [DllImport("user32.dll")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
  public static void PhysicalPixels() { SetThreadDpiAwarenessContext(new IntPtr(-4)); }
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }

  public static IntPtr Find(string prefix, uint pid) {
    IntPtr found = IntPtr.Zero;
    EnumWindows((h, p) => {
      uint owner; GetWindowThreadProcessId(h, out owner);
      var t = new StringBuilder(256); GetWindowText(h, t, 256);
      if (IsWindowVisible(h) && t.ToString().StartsWith(prefix) && (pid == 0 || owner == pid)) { found = h; return false; }
      return true;
    }, IntPtr.Zero);
    return found;
  }
  public static uint Pid(IntPtr h) { uint pid; GetWindowThreadProcessId(h, out pid); return pid; }

  /// Resizes `h` so its client area is w x hgt (keeps its position; no activation).
  public static void SetClientSize(IntPtr h, int w, int hgt) {
    if (IsIconic(h)) { ShowWindow(h, 4); System.Threading.Thread.Sleep(300); }
    RECT wr, cr; GetWindowRect(h, out wr); GetClientRect(h, out cr);
    int fw = (wr.R - wr.L) - cr.R, fh = (wr.B - wr.T) - cr.B;
    SetWindowPos(h, IntPtr.Zero, 0, 0, w + fw, hgt + fh, 0x0002 | 0x0004 | 0x0010); // NOMOVE | NOZORDER | NOACTIVATE
  }
  public static Size Client(IntPtr h) { RECT r; GetClientRect(h, out r); return new Size(r.R, r.B); }

  /// Client-area capture (PW_CLIENTONLY | PW_RENDERFULLCONTENT).
  public static Bitmap Capture(IntPtr h) {
    var s = Client(h);
    var bmp = new Bitmap(s.Width, s.Height, PixelFormat.Format32bppArgb);
    using (var g = Graphics.FromImage(bmp)) { var hdc = g.GetHdc(); PrintWindow(h, hdc, 3); g.ReleaseHdc(hdc); }
    return bmp;
  }

  public static string Diff(Bitmap a, Bitmap b, int tolerance, string diffPath) {
    int w = Math.Min(a.Width, b.Width), hgt = Math.Min(a.Height, b.Height);
    var diff = new Bitmap(w, hgt, PixelFormat.Format32bppArgb);
    var ra = a.LockBits(new Rectangle(0, 0, w, hgt), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
    var rb = b.LockBits(new Rectangle(0, 0, w, hgt), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
    var rd = diff.LockBits(new Rectangle(0, 0, w, hgt), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
    int n = w * hgt; var pa = new int[n]; var pb = new int[n]; var pd = new int[n];
    for (int y = 0; y < hgt; y++) {
      Marshal.Copy(ra.Scan0 + y * ra.Stride, pa, y * w, w);
      Marshal.Copy(rb.Scan0 + y * rb.Stride, pb, y * w, w);
    }
    double[] sum = new double[3]; long within = 0; double[] signed = new double[3];
    for (int i = 0; i < n; i++) {
      int max = 0, d0 = 0, d1 = 0, d2 = 0;
      for (int c = 0; c < 3; c++) {
        int va = (pa[i] >> (16 - 8 * c)) & 255, vb = (pb[i] >> (16 - 8 * c)) & 255;
        int d = va - vb; signed[c] += d; int ad = Math.Abs(d); sum[c] += ad; if (ad > max) max = ad;
        if (c == 0) d0 = ad; else if (c == 1) d1 = ad; else d2 = ad;
      }
      if (max <= tolerance) within++;
      pd[i] = unchecked((int)0xFF000000) | (Math.Min(255, d0 * 4) << 16) | (Math.Min(255, d1 * 4) << 8) | Math.Min(255, d2 * 4);
    }
    for (int y = 0; y < hgt; y++) Marshal.Copy(pd, y * w, rd.Scan0 + y * rd.Stride, w);
    a.UnlockBits(ra); b.UnlockBits(rb); diff.UnlockBits(rd);
    diff.Save(diffPath, ImageFormat.Png); diff.Dispose();
    return string.Format("{0}x{1}: mean |diff| R {2:F2} G {3:F2} B {4:F2}; mean (rust - game) R {5:F2} G {6:F2} B {7:F2}; {8:F1}% of pixels within {9}",
      w, hgt, sum[0] / n, sum[1] / n, sum[2] / n, signed[0] / n, signed[1] / n, signed[2] / n, 100.0 * within / n, tolerance);
  }
}
'@
[Cmp]::PhysicalPixels()
$rust = [Cmp]::Find('Rust Vulkan', 0)
if ($rust -eq [IntPtr]::Zero) { throw 'the Rust debug window is not open' }
$game = [Cmp]::Find('Cleanroom', [Cmp]::Pid($rust))
if ($game -eq [IntPtr]::Zero) { $game = [Cmp]::Find('Minecraft', [Cmp]::Pid($rust)) }
if ($game -eq [IntPtr]::Zero) { throw 'the game window is not open' }
$size = [Cmp]::Client($game)
[Cmp]::SetClientSize($rust, $size.Width, $size.Height)
Start-Sleep -Milliseconds $SettleMs
$g = [Cmp]::Capture($game); $r = [Cmp]::Capture($rust)
$g.Save("$OutDir\cmp-game.png"); $r.Save("$OutDir\cmp-rust.png")
Write-Output ([Cmp]::Diff($r, $g, $Tolerance, "$OutDir\cmp-diff.png"))
Write-Output "wrote $OutDir\cmp-game.png, cmp-rust.png, cmp-diff.png"
$g.Dispose(); $r.Dispose()
