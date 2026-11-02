# Types chat commands into the running game (opens chat with T, types, Enter).
# Windows PowerShell 5.1: powershell.exe -File tools\game-cmd.ps1 "/gamerule doDaylightCycle false" "/time set 6000"
param([Parameter(ValueFromRemainingArguments)][string[]]$Commands)
$src = @"
using System; using System.Runtime.InteropServices; using System.Text;
public static class Win {
  delegate bool EnumProc(IntPtr h, IntPtr p);
  [DllImport("user32.dll")] static extern bool EnumWindows(EnumProc f, IntPtr p);
  [DllImport("user32.dll")] static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  public static IntPtr Find(string title) {
    IntPtr f = IntPtr.Zero;
    EnumWindows((h, p) => { var t = new StringBuilder(256); GetWindowText(h, t, 256);
      if (IsWindowVisible(h) && t.ToString() == title) { f = h; return false; } return true; }, IntPtr.Zero);
    return f;
  }
}
"@
Add-Type -TypeDefinition $src
$h = [Win]::Find('Cleanroom')
if ($h -eq [IntPtr]::Zero) { throw 'game window not found' }
[Win]::SetForegroundWindow($h) | Out-Null
Start-Sleep -Milliseconds 400
$ws = New-Object -ComObject WScript.Shell
foreach ($c in $Commands) {
    $ws.SendKeys('t'); Start-Sleep -Milliseconds 300
    # SendKeys treats + ^ % ~ ( ) { } as special; escape them.
    $esc = ($c -replace '([+^%~(){}])', '{$1}')
    $ws.SendKeys($esc); Start-Sleep -Milliseconds 200
    $ws.SendKeys('{ENTER}'); Start-Sleep -Milliseconds 500
}
Write-Output "sent: $($Commands -join ' | ')"
