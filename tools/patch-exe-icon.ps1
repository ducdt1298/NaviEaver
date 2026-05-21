# Embeds a multi-resolution .ico into a Win32 PE executable's resource section.
#
# Tycho's launcher branding doesn't reliably overwrite the Eclipse leaf icon in
# product/community/target/.../navieaver.exe — Explorer keeps showing the stock
# Eclipse icon. This script post-processes the exe via BeginUpdateResource /
# UpdateResource / EndUpdateResource, replacing the RT_ICON and RT_GROUP_ICON
# entries with the new NaviEaver mark.
#
# Usage:
#   ./patch-exe-icon.ps1 -ExePath ...\navieaver.exe -IcoPath ...\navieaver.ico

param(
    [Parameter(Mandatory)][string]$ExePath,
    [Parameter(Mandatory)][string]$IcoPath
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path $ExePath)) { throw "ExePath not found: $ExePath" }
if (-not (Test-Path $IcoPath)) { throw "IcoPath not found: $IcoPath" }

Add-Type @"
using System;
using System.Runtime.InteropServices;
public class Win32ResUpdate {
    [DllImport("kernel32.dll", SetLastError=true, CharSet=CharSet.Unicode)]
    public static extern IntPtr BeginUpdateResourceW(string pFileName, [MarshalAs(UnmanagedType.Bool)] bool bDeleteExistingResources);

    [DllImport("kernel32.dll", SetLastError=true, CharSet=CharSet.Unicode)]
    [return: MarshalAs(UnmanagedType.Bool)]
    public static extern bool UpdateResourceW(IntPtr hUpdate, IntPtr lpType, IntPtr lpName, ushort wLanguage, byte[] lpData, uint cbData);

    [DllImport("kernel32.dll", SetLastError=true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    public static extern bool EndUpdateResourceW(IntPtr hUpdate, [MarshalAs(UnmanagedType.Bool)] bool fDiscard);
}
"@

$RT_ICON = [IntPtr]3
$RT_GROUP_ICON = [IntPtr]14
$LANG_NEUTRAL = [uint16]0

# Read and parse the .ico file (it's an ICONDIR + ICONDIRENTRY[] + image data).
$icoBytes = [System.IO.File]::ReadAllBytes($IcoPath)
if ($icoBytes.Length -lt 6) { throw "ICO file too small to parse" }

$reserved = [System.BitConverter]::ToUInt16($icoBytes, 0)
$type     = [System.BitConverter]::ToUInt16($icoBytes, 2)
$count    = [System.BitConverter]::ToUInt16($icoBytes, 4)
if ($reserved -ne 0 -or $type -ne 1 -or $count -lt 1) {
    throw "Not a valid .ico (reserved=$reserved type=$type count=$count)"
}
Write-Host "ICO contains $count icon entries"

$icons = New-Object System.Collections.ArrayList
for ($i = 0; $i -lt $count; $i++) {
    $entryOffset = 6 + (16 * $i)
    $w          = $icoBytes[$entryOffset]
    $h          = $icoBytes[$entryOffset + 1]
    $colorCount = $icoBytes[$entryOffset + 2]
    $planes     = [System.BitConverter]::ToUInt16($icoBytes, $entryOffset + 4)
    $bitCount   = [System.BitConverter]::ToUInt16($icoBytes, $entryOffset + 6)
    $dataSize   = [System.BitConverter]::ToUInt32($icoBytes, $entryOffset + 8)
    $dataOffset = [System.BitConverter]::ToUInt32($icoBytes, $entryOffset + 12)
    $imageData  = New-Object byte[] $dataSize
    [System.Array]::Copy($icoBytes, $dataOffset, $imageData, 0, $dataSize)
    $displayW = if ($w -eq 0) { 256 } else { [int]$w }
    $displayH = if ($h -eq 0) { 256 } else { [int]$h }
    Write-Host "  entry $($i+1): ${displayW}x${displayH}, $bitCount bpp, $dataSize bytes"
    [void]$icons.Add(@{
        Width = $w; Height = $h; ColorCount = $colorCount;
        Planes = $planes; BitCount = $bitCount;
        DataSize = $dataSize; Data = $imageData
    })
}

# Build the RT_GROUP_ICON payload — same as ICONDIR but each entry replaces the
# 4-byte offset with a 2-byte resource ID.
$grpMs = New-Object System.IO.MemoryStream
$grpBw = New-Object System.IO.BinaryWriter($grpMs)
$grpBw.Write([uint16]0)
$grpBw.Write([uint16]1)
$grpBw.Write([uint16]$count)
for ($i = 0; $i -lt $count; $i++) {
    $icon = $icons[$i]
    $grpBw.Write([byte]$icon.Width)
    $grpBw.Write([byte]$icon.Height)
    $grpBw.Write([byte]$icon.ColorCount)
    $grpBw.Write([byte]0)
    $grpBw.Write([uint16]$icon.Planes)
    $grpBw.Write([uint16]$icon.BitCount)
    $grpBw.Write([uint32]$icon.DataSize)
    $grpBw.Write([uint16]($i + 1))
}
$grpBytes = $grpMs.ToArray()
$grpBw.Dispose()

Write-Host "Patching $ExePath ..."
$h = [Win32ResUpdate]::BeginUpdateResourceW($ExePath, $false)
if ($h -eq [IntPtr]::Zero) {
    throw "BeginUpdateResource failed: $([System.ComponentModel.Win32Exception]::new([System.Runtime.InteropServices.Marshal]::GetLastWin32Error()).Message)"
}

try {
    for ($i = 0; $i -lt $count; $i++) {
        $icon = $icons[$i]
        $ok = [Win32ResUpdate]::UpdateResourceW($h, $RT_ICON, [IntPtr]($i + 1), $LANG_NEUTRAL, $icon.Data, $icon.DataSize)
        if (-not $ok) {
            throw "UpdateResource RT_ICON id $($i+1) failed: $([System.ComponentModel.Win32Exception]::new([System.Runtime.InteropServices.Marshal]::GetLastWin32Error()).Message)"
        }
    }
    $ok = [Win32ResUpdate]::UpdateResourceW($h, $RT_GROUP_ICON, [IntPtr]1, $LANG_NEUTRAL, $grpBytes, [uint32]$grpBytes.Length)
    if (-not $ok) {
        throw "UpdateResource RT_GROUP_ICON failed: $([System.ComponentModel.Win32Exception]::new([System.Runtime.InteropServices.Marshal]::GetLastWin32Error()).Message)"
    }
    $ok = [Win32ResUpdate]::EndUpdateResourceW($h, $false)
    if (-not $ok) {
        throw "EndUpdateResource failed: $([System.ComponentModel.Win32Exception]::new([System.Runtime.InteropServices.Marshal]::GetLastWin32Error()).Message)"
    }
    Write-Host "Done - $ExePath now uses the NaviEaver icon."
} catch {
    [void][Win32ResUpdate]::EndUpdateResourceW($h, $true)
    throw
}

# Notify Windows Shell so Explorer drops its cached old icon for this file.
# Without this the resource update is correct on disk but Explorer keeps showing
# the previous icon until its cache evicts (can take a long time, or never).
Add-Type @"
using System;
using System.Runtime.InteropServices;
public class NaviShellNotify {
    [DllImport("shell32.dll", CharSet=CharSet.Unicode)]
    public static extern void SHChangeNotify(uint wEventId, uint uFlags, IntPtr dwItem1, IntPtr dwItem2);
}
"@ -ErrorAction SilentlyContinue
try {
    $ptr = [System.Runtime.InteropServices.Marshal]::StringToHGlobalUni($ExePath)
    # SHCNE_UPDATEITEM = 0x2000, SHCNF_PATHW = 0x0005
    [NaviShellNotify]::SHChangeNotify(0x2000, 0x0005, $ptr, [IntPtr]::Zero)
    # SHCNE_ASSOCCHANGED = 0x08000000 — re-evaluate file associations globally.
    [NaviShellNotify]::SHChangeNotify(0x08000000, 0, [IntPtr]::Zero, [IntPtr]::Zero)
    [System.Runtime.InteropServices.Marshal]::FreeHGlobal($ptr)
    Write-Host "Shell notified - Explorer should pick up the new icon."
} catch {
    Write-Host "Could not notify shell: $($_.Exception.Message)"
}
