# Captures a screenshot of a running NaviEaver window for verification.
#
# Uses PrintWindow, not CopyFromScreen. CopyFromScreen grabs whatever pixels sit at the
# window's screen coordinates, so any other window on top ends up in the capture - which
# silently produced screenshots of unrelated applications. PrintWindow asks the window
# itself to render into a bitmap, so it works even when the window is occluded or behind
# another app, and it cannot capture anything else by accident.
#
# This machine has three monitors and only the portrait one is free for tooling; the other
# two are the user's working screens and must be left alone. -MoveToPortrait parks the window
# on the portrait display first, so nothing an agent launches lands on top of the user's work.
#
#   tools/capture-window.ps1                                  # first NaviEaver* window
#   tools/capture-window.ps1 -TitleLike 'Product Config*'     # a dialog
#   tools/capture-window.ps1 -MoveToPortrait                  # park it on the free monitor first
#   tools/capture-window.ps1 -List                            # just list candidate windows

param(
    [string]$TitleLike = 'NaviEaver*',
    [string]$OutPath = 'C:\Users\duc01\Desktop\NaviEaver\dbeaver-build-logs\navieaver-window.png',
    [switch]$List,
    [switch]$MoveToPortrait
)

Add-Type -AssemblyName System.Drawing

Add-Type @"
using System;
using System.Runtime.InteropServices;
public class CapWin32 {
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr hWnd, out RECT lpRect);
    [StructLayout(LayoutKind.Sequential)] public struct RECT { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr hWnd, IntPtr hdcBlt, uint nFlags);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
    [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr hWnd, IntPtr after, int x, int y, int cx, int cy, uint flags);
}
"@

$candidates = Get-Process -ErrorAction SilentlyContinue |
    Where-Object { $_.MainWindowHandle -ne 0 -and $_.MainWindowTitle -ne '' }

if ($List) {
    $candidates | Select-Object Id, ProcessName, MainWindowTitle | Format-Table -AutoSize
    exit 0
}

$proc = $candidates | Where-Object { $_.MainWindowTitle -like $TitleLike } | Select-Object -First 1
if (-not $proc) {
    Write-Output "No window matching '$TitleLike'. Run with -List to see what is open."
    exit 1
}

$hWnd = $proc.MainWindowHandle

# A minimised window has nothing to render; restore it, but do not steal focus.
if ([CapWin32]::IsIconic($hWnd)) {
    [void][CapWin32]::ShowWindow($hWnd, 9)   # SW_RESTORE
    Start-Sleep -Milliseconds 600
}

if ($MoveToPortrait) {
    Add-Type -AssemblyName System.Windows.Forms
    $target = [System.Windows.Forms.Screen]::AllScreens |
        Where-Object { $_.Bounds.Height -gt $_.Bounds.Width } | Select-Object -First 1
    if ($target) {
        $b = $target.WorkingArea
        # SWP_NOZORDER (0x4) | SWP_NOACTIVATE (0x10): move it without raising or focusing it.
        [void][CapWin32]::SetWindowPos($hWnd, [IntPtr]::Zero, $b.X, $b.Y, $b.Width, $b.Height, 0x14)
        Start-Sleep -Milliseconds 700
        Write-Output "Moved to $($target.DeviceName) ($($b.Width)x$($b.Height))"
    } else {
        Write-Output "No portrait monitor found; leaving the window where it is."
    }
}

$rect = New-Object CapWin32+RECT
[void][CapWin32]::GetWindowRect($hWnd, [ref]$rect)
$w = $rect.Right - $rect.Left
$h = $rect.Bottom - $rect.Top
if ($w -le 0 -or $h -le 0) { Write-Output "Window has zero size"; exit 1 }

$bmp = [System.Drawing.Bitmap]::new($w, $h, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$hdc = $g.GetHdc()
# 2 = PW_RENDERFULLCONTENT, needed for hardware-composited surfaces such as SWT/Chromium.
$ok = [CapWin32]::PrintWindow($hWnd, $hdc, 2)
$g.ReleaseHdc($hdc)
$g.Dispose()

if (-not $ok) {
    $bmp.Dispose()
    Write-Output "PrintWindow failed for '$($proc.MainWindowTitle)'"
    exit 1
}

$dir = Split-Path -Parent $OutPath
if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force $dir | Out-Null }
$bmp.Save($OutPath, [System.Drawing.Imaging.ImageFormat]::Png)
$bmp.Dispose()
Write-Output "Captured ${w}x${h} window of '$($proc.MainWindowTitle)' to $OutPath"
