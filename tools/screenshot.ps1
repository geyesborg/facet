# Captures every visible top-level window of the running game (Minecraft + the Rust debug view)
# into $OutDir as PNGs. Run with Windows PowerShell 5.1: powershell.exe -File tools\screenshot.ps1
param([string]$OutDir = $env:TEMP)
Add-Type -ReferencedAssemblies System.Drawing -TypeDefinition @'
using System; using System.Collections.Generic; using System.Drawing; using System.Runtime.InteropServices; using System.Text;
public static class Shot {
  delegate bool EnumProc(IntPtr h, IntPtr p);
  [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc f, IntPtr p);
  [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] static extern bool PrintWindow(IntPtr h, IntPtr hdc, uint f);
  [DllImport("user32.dll")] static extern bool IsIconic(IntPtr h);
  [DllImport("user32.dll")] static extern bool ShowWindow(IntPtr h, int cmd);
  [DllImport("user32.dll")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
  public static void PhysicalPixels() { SetThreadDpiAwarenessContext(new IntPtr(-4)); }
  [StructLayout(LayoutKind.Sequential)] public struct RECT { public int L, T, R, B; }
  public static uint FindPid(string titlePrefix) {
    uint found = 0;
    EnumWindows((h, p) => {
      var title = new StringBuilder(256); GetWindowText(h, title, 256);
      if (IsWindowVisible(h) && title.ToString().StartsWith(titlePrefix)) { GetWindowThreadProcessId(h, out found); return false; }
      return true;
    }, IntPtr.Zero);
    return found;
  }
  public static List<string> Capture(uint pid, string dir) {
    var saved = new List<string>();
    EnumWindows((h, p) => {
      uint owner; GetWindowThreadProcessId(h, out owner);
      if (owner != pid || !IsWindowVisible(h)) return true;
      // Minimized windows have no size to capture; restore without taking focus (SW_SHOWNOACTIVATE).
      if (IsIconic(h)) { ShowWindow(h, 4); System.Threading.Thread.Sleep(500); }
      var title = new StringBuilder(256); GetWindowText(h, title, 256);
      RECT r; GetWindowRect(h, out r);
      int w = r.R - r.L, hgt = r.B - r.T;
      if (w < 100 || hgt < 100 || title.Length == 0) return true;
      string name = title.ToString().StartsWith("Rust Vulkan") ? "rv-debug.png" : "rv-game.png";
      using (var bmp = new Bitmap(w, hgt)) {
        using (var g = Graphics.FromImage(bmp)) { var hdc = g.GetHdc(); PrintWindow(h, hdc, 2); g.ReleaseHdc(hdc); }
        string path = System.IO.Path.Combine(dir, name);
        bmp.Save(path, System.Drawing.Imaging.ImageFormat.Png);
        saved.Add(path + " <- " + title);
      }
      return true;
    }, IntPtr.Zero);
    return saved;
  }
}
'@
# Cleanroom relaunches the game in a child JVM; find it through the debug window it owns.
[Shot]::PhysicalPixels()
$gamePid = [Shot]::FindPid('Rust Vulkan')
if ($gamePid -eq 0) { $gamePid = [Shot]::FindPid('Cleanroom') }
if ($gamePid -eq 0) { throw 'game (with the Rust debug window or SDL game window) is not running' }
[Shot]::Capture($gamePid, $OutDir)
