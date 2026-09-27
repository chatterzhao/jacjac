# **同一上下文里的裸调 `SendInput` 对照实验** ✓✓ —— 用来分清"是环境还是我们"。
#
# 2026-09-26 加 ✓。动机：执行端的注入"返回值是满的、系统里却毫无动静" ✗，
# 候选成因一大堆且**长得一样**（UIPI / 桌面 / 窗口站 / 结构写歪 / 参数不对 ✓）。
# 这个脚本用**完全相同的进程上下文**（计划任务 / `/it` / 会话 3 ✓）裸调一次 `SendInput` ✓：
#   · 光标**动了** ✓ → 环境没问题 ✗，问题在**执行端那条调用链** ✓（2026-09-26 实测就是这个结论 ✓）
#   · 光标**没动** ✗ → 环境层面被挡住了 ✓，再去查窗口站/桌面 ✓
#
# 用法：计划任务 `/it` 跑 ✓，然后看 `%USERPROFILE%\ac180\h\injecttest.txt` ✓。
# 判据是**系统给的事实**（`GetCursorPos` ✓），不是"SendInput 说它成功了" ✗。
$outDir = Join-Path $env:USERPROFILE 'ac180\h'
New-Item -ItemType Directory -Force -Path $outDir | Out-Null
$out = Join-Path $outDir 'injecttest.txt'

$code = @'
using System; using System.Text; using System.Runtime.InteropServices;
public class InjTest {
  [StructLayout(LayoutKind.Sequential)] public struct MOUSEINPUT { public int dx, dy; public uint mouseData, dwFlags, time; public IntPtr dwExtraInfo; }
  [StructLayout(LayoutKind.Sequential)] public struct INPUT { public uint type; public MOUSEINPUT mi; }
  [StructLayout(LayoutKind.Sequential)] public struct POINT { public int X, Y; }
  [DllImport("user32.dll", SetLastError=true)] public static extern uint SendInput(uint n, INPUT[] p, int size);
  [DllImport("user32.dll")] public static extern bool GetCursorPos(out POINT p);
  [DllImport("user32.dll")] public static extern IntPtr GetProcessWindowStation();
  [DllImport("user32.dll")] public static extern IntPtr GetThreadDesktop(uint tid);
  [DllImport("kernel32.dll")] public static extern uint GetCurrentThreadId();
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern bool GetUserObjectInformationW(IntPtr h, int idx, StringBuilder s, int n, out uint need);
  public static string Name(IntPtr h) { var sb = new StringBuilder(128); uint n; return GetUserObjectInformationW(h, 2, sb, 256, out n) ? sb.ToString() : "?"; }
  public static uint Move(int x, int y, int sw, int sh) {
    var a = new INPUT[1];
    a[0].type = 0;                                   // INPUT_MOUSE
    a[0].mi.dx = (int)((long)x * 65535 / sw);
    a[0].mi.dy = (int)((long)y * 65535 / sh);
    a[0].mi.dwFlags = 0x0001 | 0x8000;               // MOVE | ABSOLUTE
    return SendInput(1, a, Marshal.SizeOf(typeof(INPUT)));
  }
}
'@
Add-Type -TypeDefinition $code -ErrorAction Stop

Add-Type -AssemblyName System.Windows.Forms -ErrorAction SilentlyContinue
$w = [int][System.Windows.Forms.Screen]::PrimaryScreen.Bounds.Width
$h = [int][System.Windows.Forms.Screen]::PrimaryScreen.Bounds.Height

$lines = New-Object System.Collections.Generic.List[string]
$lines.Add("INPUT_SIZE=" + [System.Runtime.InteropServices.Marshal]::SizeOf([type]'InjTest+INPUT'))
$lines.Add("WINSTATION=" + [InjTest]::Name([InjTest]::GetProcessWindowStation()))
$lines.Add("THREAD_DESKTOP=" + [InjTest]::Name([InjTest]::GetThreadDesktop([InjTest]::GetCurrentThreadId())))
$p1 = New-Object InjTest+POINT; [void][InjTest]::GetCursorPos([ref]$p1)
$lines.Add("CURSOR_BEFORE=$($p1.X),$($p1.Y)")
$sent = [InjTest]::Move([int]($w / 2), [int]($h / 2), $w, $h)
$err = [System.Runtime.InteropServices.Marshal]::GetLastWin32Error()
Start-Sleep -Milliseconds 500
$p2 = New-Object InjTest+POINT; [void][InjTest]::GetCursorPos([ref]$p2)
$lines.Add("SENDINPUT_RETURNED=$sent LASTERROR=$err")
$lines.Add("CURSOR_AFTER=$($p2.X),$($p2.Y)")
$lines.Add("MOVED=" + (($p1.X -ne $p2.X) -or ($p1.Y -ne $p2.Y)))
$lines | Set-Content -Path $out -Encoding UTF8
Get-Content $out
