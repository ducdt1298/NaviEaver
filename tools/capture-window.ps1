# Captures a screenshot of the running NaviEaver workbench window for verification.
param([string]$TitleLike = 'NaviEaver*', [string]$OutPath = 'C:\Users\duc01\Desktop\NaviEaver\dbeaver-build-logs\navieaver-window.png')

Add-Type -AssemblyName System.Drawing
Add-Type -AssemblyName System.Windows.Forms
Add-Type @"
using System;
using System.Runtime.InteropServices;
public class Win32 {
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr hWnd, out RECT lpRect);
    [StructLayout(LayoutKind.Sequential)] public struct RECT { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
}
"@

$proc = Get-Process -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowTitle -like $TitleLike } | Select-Object -First 1
if (-not $proc) { Write-Output "No window matching '$TitleLike'"; exit 1 }

[void][Win32]::ShowWindow($proc.MainWindowHandle, 9)   # SW_RESTORE
[void][Win32]::SetForegroundWindow($proc.MainWindowHandle)
Start-Sleep -Milliseconds 800

$rect = New-Object Win32+RECT
[void][Win32]::GetWindowRect($proc.MainWindowHandle, [ref]$rect)
$w = $rect.Right - $rect.Left
$h = $rect.Bottom - $rect.Top
if ($w -le 0 -or $h -le 0) { Write-Output "Window has zero size"; exit 1 }

$bmp = [System.Drawing.Bitmap]::new($w, $h, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.CopyFromScreen($rect.Left, $rect.Top, 0, 0, [System.Drawing.Size]::new($w, $h))
$g.Dispose()
$dir = Split-Path -Parent $OutPath
if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force $dir | Out-Null }
$bmp.Save($OutPath, [System.Drawing.Imaging.ImageFormat]::Png)
$bmp.Dispose()
Write-Output "Captured ${w}x${h} window of '$($proc.MainWindowTitle)' to $OutPath"
