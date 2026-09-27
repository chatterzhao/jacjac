# 读**记事本自己的文本** ✓✓ —— "让记事本自己报告内容"那条判据的判据器。
#
# 2026-09-26 加 ✓。为什么不用剪贴板 ✗：剪贴板要"先选中再复制"✓，而选中/复制本身
# 依赖焦点 ✓ —— 焦点正是当时查不清的东西 ✓，于是"读剪贴板"会把两件事混在一起 ✓。
# 这个脚本直接问记事本的编辑控件要文本 ✓（`WM_GETTEXT` ✓），**不依赖焦点、不依赖剪贴板** ✓。
#
# 用法（在**桌面会话**里跑 ✓，比如计划任务 `/it`）：
#     powershell -NoProfile -ExecutionPolicy Bypass -File nptext.ps1
# 结果写到 `%USERPROFILE%\ac180\h\notepad-text.txt` ✓（每行一个记事本窗口 ✓）。
#
# ⚠️ 它顺手把**最小化**的记事本恢复出来 ✓ —— 实测过：记事本最小化时
#（RECT=-32000,-32000 ✓）它永远轮不到前台 ✓，注入自然落不到它身上 ✓。
$outDir = Join-Path $env:USERPROFILE 'ac180\h'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$out = Join-Path $outDir 'notepad-text.txt'

$code = @'
using System; using System.Text; using System.Runtime.InteropServices;
public class NpRead {
  public delegate bool EnumProc(IntPtr h, IntPtr p);
  [DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr p);
  [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
  [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern int GetWindowTextW(IntPtr h, StringBuilder s, int n);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern IntPtr FindWindowExW(IntPtr parent, IntPtr after, string cls, string win);
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern IntPtr SendMessageTimeoutW(IntPtr h, uint msg, IntPtr wp, StringBuilder lp, uint flags, uint timeout, out IntPtr res);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int cmd);
  [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr h);
}
'@
Add-Type -TypeDefinition $code -ErrorAction Stop

$np = @(Get-Process notepad -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
$lines = New-Object System.Collections.Generic.List[string]
$cb = [NpRead+EnumProc]{
  param($h, $p)
  $pid2 = 0
  [void][NpRead]::GetWindowThreadProcessId($h, [ref]$pid2)
  if (($np -contains $pid2) -and [NpRead]::IsWindowVisible($h)) {
    $t = New-Object System.Text.StringBuilder 256
    [void][NpRead]::GetWindowTextW($h, $t, 256)
    if ($t.ToString().Length -gt 0) {
      if ([NpRead]::IsIconic($h)) { [void][NpRead]::ShowWindow($h, 9); Start-Sleep -Milliseconds 300 }   # SW_RESTORE
      $edit = [NpRead]::FindWindowExW($h, [IntPtr]::Zero, 'Edit', $null)
      if ($edit -ne [IntPtr]::Zero) {
        $sb = New-Object System.Text.StringBuilder 8192
        $res = [IntPtr]::Zero
        [void][NpRead]::SendMessageTimeoutW($edit, 0x000D, [IntPtr]8192, $sb, 2, 2000, [ref]$res)   # WM_GETTEXT
        $lines.Add("HWND=$h PID=$pid2 TEXT_LEN=$($sb.ToString().Length) TEXT=[$($sb.ToString())]")
      } else {
        $lines.Add("HWND=$h PID=$pid2 NO_EDIT_CHILD")
      }
    }
  }
  return $true
}
[void][NpRead]::EnumWindows($cb, [IntPtr]::Zero)
if ($lines.Count -eq 0) { $lines.Add('NO_NOTEPAD_WINDOW') }
$lines | Set-Content -Path $out -Encoding UTF8
Get-Content $out
