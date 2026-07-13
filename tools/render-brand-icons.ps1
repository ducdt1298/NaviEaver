# Renders the NaviEaver brand mark to every raster format the product needs.
#
# Geometry is duplicated from product/community/icons/navieaver-master.svg.
# If you change the SVG, mirror the changes in Draw-Mark below and re-run.
#
# Outputs:
#   product/community/icons/navieaver.ico                                       (multi-res 16..256)
#   product/community/icons/navieaver.icns                                      (single 256 PNG inside an .icns container)
#   product/community/icons/navieaver.xpm                                       (32x32 indexed Linux fallback)
#   product/community/icons/navieaver.png                                       (256 PNG — Linux launcher window icon, referenced from feature build.properties)
#   plugins/org.jkiss.dbeaver.ui.app.standalone/icons/navieaver{16,32,48,64,256}.png
#   plugins/org.jkiss.dbeaver.ui.app.standalone/icons/navieaver_about.png       (128x128 hero)
#   plugins/org.jkiss.dbeaver.ui.app.standalone/splash.png                      (rebuilt, brand baked in)

Add-Type -AssemblyName System.Drawing

$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
$LauncherIconDir = Join-Path $RepoRoot 'product\community\icons'
$AppIconDir = Join-Path $RepoRoot 'plugins\org.jkiss.dbeaver.ui.app.standalone\icons'
$AppRoot = Join-Path $RepoRoot 'plugins\org.jkiss.dbeaver.ui.app.standalone'
# NaviEaver: the shared UI bundle needs its own logo (used by the notification popup + system tray,
# replacing dbeaver_logo_*). Matches DBeaver logo sizes: medium 48, small 16, small@2x 32.
$UiIconDir = Join-Path $RepoRoot 'plugins\org.jkiss.dbeaver.ui\icons'

function Add-RoundedRect {
    param(
        [System.Drawing.Drawing2D.GraphicsPath]$path,
        [float]$x, [float]$y, [float]$w, [float]$h, [float]$r
    )
    if ($r -le 0) {
        $path.AddRectangle([System.Drawing.RectangleF]::new($x, $y, $w, $h))
        return
    }
    $d = $r * 2
    $path.AddArc($x,            $y,            $d, $d, 180, 90)
    $path.AddArc($x + $w - $d,  $y,            $d, $d, 270, 90)
    $path.AddArc($x + $w - $d,  $y + $h - $d,  $d, $d,   0, 90)
    $path.AddArc($x,            $y + $h - $d,  $d, $d,  90, 90)
    $path.CloseFigure()
}

function Draw-Mark {
    param([System.Drawing.Graphics]$g, [int]$size)

    # Master is 256-unit; scale uniformly.
    $g.Clear([System.Drawing.Color]::Transparent)
    [float]$s = [float]$size / 256.0

    # Background tile (rounded square, teal gradient).
    $bgRect = [System.Drawing.RectangleF]::new(0.0, 0.0, [float]$size, [float]$size)
    $bgPath = [System.Drawing.Drawing2D.GraphicsPath]::new()
    Add-RoundedRect -path $bgPath -x 0 -y 0 -w $size -h $size -r ([float](40 * $s))
    $bgBrush = [System.Drawing.Drawing2D.LinearGradientBrush]::new(
        $bgRect,
        [System.Drawing.Color]::FromArgb(255, 0x3a, 0xa6, 0xb9),
        [System.Drawing.Color]::FromArgb(255, 0x1f, 0x7a, 0x8c),
        45.0)
    $g.FillPath($bgBrush, $bgPath)
    $bgBrush.Dispose(); $bgPath.Dispose()

    # White "N" letterform — build coords first to keep the constructor calls flat.
    $coords = @(
        @(64, 54),  @(96, 54),  @(160, 158), @(160, 54),  @(192, 54),
        @(192, 202),@(160, 202),@(96, 98),   @(96, 202),  @(64, 202)
    )
    $points = New-Object System.Drawing.PointF[] $coords.Count
    for ($i = 0; $i -lt $coords.Count; $i++) {
        $points[$i] = [System.Drawing.PointF]::new([float]($coords[$i][0] * $s), [float]($coords[$i][1] * $s))
    }
    $nPath = [System.Drawing.Drawing2D.GraphicsPath]::new()
    $nPath.AddPolygon($points)
    $g.FillPath([System.Drawing.Brushes]::White, $nPath)
    $nPath.Dispose()

    # Accent "data row" bar near the bottom — drop at very small sizes.
    if ($size -ge 32) {
        $barPath = [System.Drawing.Drawing2D.GraphicsPath]::new()
        Add-RoundedRect -path $barPath -x ([float](64 * $s)) -y ([float](218 * $s)) -w ([float](128 * $s)) -h ([float](8 * $s)) -r ([float](3 * $s))
        $barBrush = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb(255, 0x7e, 0xd8, 0xe3))
        $g.FillPath($barBrush, $barPath)
        $barBrush.Dispose(); $barPath.Dispose()
    }
}

function Render-Mark {
    param([int]$size)
    $bmp = [System.Drawing.Bitmap]::new($size, $size, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    Draw-Mark -g $g -size $size
    $g.Dispose()
    return $bmp
}

function Save-Png {
    param([System.Drawing.Bitmap]$bmp, [string]$path)
    $dir = Split-Path -Parent $path
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force $dir | Out-Null }
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    Write-Host "  wrote $path"
}

function Get-PngBytes {
    param([System.Drawing.Bitmap]$bmp)
    $ms = [System.IO.MemoryStream]::new()
    $bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
    return ,$ms.ToArray()
}

function Write-MultiResIco {
    param([string]$path, [System.Drawing.Bitmap[]]$bitmaps)
    $fs = [System.IO.File]::Create($path)
    $bw = [System.IO.BinaryWriter]::new($fs)
    try {
        $bw.Write([uint16]0)
        $bw.Write([uint16]1)
        $bw.Write([uint16]$bitmaps.Count)
        $pngs = New-Object System.Collections.ArrayList
        foreach ($bmp in $bitmaps) {
            $bytes = Get-PngBytes -bmp $bmp
            [void]$pngs.Add($bytes)
        }
        $offset = 6 + (16 * $bitmaps.Count)
        for ($i = 0; $i -lt $bitmaps.Count; $i++) {
            $bmp = $bitmaps[$i]
            $png = [byte[]]$pngs[$i]
            $w = if ($bmp.Width  -ge 256) { [byte]0 } else { [byte]$bmp.Width }
            $h = if ($bmp.Height -ge 256) { [byte]0 } else { [byte]$bmp.Height }
            $bw.Write([byte]$w)
            $bw.Write([byte]$h)
            $bw.Write([byte]0)
            $bw.Write([byte]0)
            $bw.Write([uint16]1)
            $bw.Write([uint16]32)
            $bw.Write([uint32]$png.Length)
            $bw.Write([uint32]$offset)
            $offset += $png.Length
        }
        for ($i = 0; $i -lt $pngs.Count; $i++) {
            $png = [byte[]]$pngs[$i]
            $bw.Write($png)
        }
    } finally {
        $bw.Dispose(); $fs.Dispose()
    }
    Write-Host "  wrote $path"
}

function Write-BigEndianUInt32 {
    param([System.IO.BinaryWriter]$bw, [uint32]$value)
    $b = [System.BitConverter]::GetBytes($value)
    $bw.Write([byte]$b[3])
    $bw.Write([byte]$b[2])
    $bw.Write([byte]$b[1])
    $bw.Write([byte]$b[0])
}

function Write-Icns {
    param([string]$path, [System.Drawing.Bitmap]$bmp256)
    # Minimal Apple .icns container with a single ic08 (256x256 PNG) chunk.
    $png = Get-PngBytes -bmp $bmp256
    $chunkLen = [uint32](8 + $png.Length)
    $totalLen = [uint32](8 + $chunkLen)
    $fs = [System.IO.File]::Create($path)
    $bw = [System.IO.BinaryWriter]::new($fs)
    try {
        $bw.Write([System.Text.Encoding]::ASCII.GetBytes('icns'))
        Write-BigEndianUInt32 -bw $bw -value $totalLen
        $bw.Write([System.Text.Encoding]::ASCII.GetBytes('ic08'))
        Write-BigEndianUInt32 -bw $bw -value $chunkLen
        $bw.Write($png)
    } finally {
        $bw.Dispose(); $fs.Dispose()
    }
    Write-Host "  wrote $path"
}

function Write-Xpm {
    param([string]$path, [System.Drawing.Bitmap]$bmp)
    # XPM is largely vestigial on modern Linux launchers, but the .product file references it.
    # 2 chars-per-pixel supports up to ~3,600 unique colours, well past anything a 32-pixel mark needs.
    $w = $bmp.Width; $h = $bmp.Height
    $palette = [ordered]@{}
    $chars = '.+@#$%&*=-:;><{}[]|/?!~^abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789'
    $charsArr = $chars.ToCharArray()
    $maxColours = $charsArr.Length * $charsArr.Length
    $nextIdx = 0

    function Get-Symbol([int]$idx) {
        $first = [int][System.Math]::Floor($idx / $charsArr.Length)
        $second = $idx % $charsArr.Length
        return '' + $charsArr[$first] + $charsArr[$second]
    }

    $rows = New-Object string[] $h
    for ($y = 0; $y -lt $h; $y++) {
        $sb = [System.Text.StringBuilder]::new()
        for ($x = 0; $x -lt $w; $x++) {
            $c = $bmp.GetPixel($x, $y)
            $key = if ($c.A -lt 16) { 'none' } else { '#{0:X2}{1:X2}{2:X2}' -f $c.R, $c.G, $c.B }
            if (-not $palette.Contains($key)) {
                if ($nextIdx -ge $maxColours) { throw "XPM palette overflow at ${w}x${h}" }
                $palette[$key] = Get-Symbol $nextIdx
                $nextIdx++
            }
            [void]$sb.Append([string]$palette[$key])
        }
        $rows[$y] = $sb.ToString()
    }

    $colourCount = $palette.Keys.Count
    $lines = New-Object System.Collections.ArrayList
    [void]$lines.Add('/* XPM */')
    [void]$lines.Add('static char *navieaver[] = {')
    [void]$lines.Add("`"$w $h $colourCount 2`",")
    foreach ($key in $palette.Keys) {
        $colour = if ($key -eq 'none') { 'None' } else { $key }
        $sym = [string]$palette[$key]
        [void]$lines.Add("`"$sym c $colour`",")
    }
    for ($y = 0; $y -lt $h; $y++) {
        $suffix = if ($y -eq $h - 1) { '"' } else { '",' }
        [void]$lines.Add('"' + $rows[$y] + $suffix)
    }
    [void]$lines.Add('};')
    [System.IO.File]::WriteAllLines($path, $lines, [System.Text.UTF8Encoding]::new($false))
    Write-Host "  wrote $path"
}

function Write-Splash {
    param([string]$path)
    # The product .product file expects splash.png at 600x300 (Eclipse convention).
    #
    # Layout zones (do not disturb):
    #   - DBeaverSplashHandler paints version overlay at (130,110), two compact dark lines —
    #     keep the band y=100..145 light so the dark text stays legible.
    #   - startupMessageRect = (60,270,270,21): "Loading..." text from the runtime.
    #   - startupProgressRect = (3,291,594,6): the runtime progress bar.
    $w = 600; $h = 300
    $bmp = [System.Drawing.Bitmap]::new($w, $h, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
    $g.PixelOffsetMode = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
    $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
    $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::ClearTypeGridFit

    # --- 1. Diagonal gradient backdrop --------------------------------------
    # Cool, near-white top-left fading into a soft teal-mint bottom-right.
    $bgRect = [System.Drawing.RectangleF]::new(0.0, 0.0, [float]$w, [float]$h)
    $bgGrad = [System.Drawing.Drawing2D.LinearGradientBrush]::new(
        $bgRect,
        [System.Drawing.Color]::FromArgb(255, 0xff, 0xff, 0xff),
        [System.Drawing.Color]::FromArgb(255, 0xcf, 0xe4, 0xea),
        18.0)
    $g.FillRectangle($bgGrad, $bgRect)
    $bgGrad.Dispose()

    # --- 2. Decorative "data card" panel on the right -----------------------
    # A faint translucent rounded panel suggesting a database table — Navicat vibe.
    $panelRect = [System.Drawing.RectangleF]::new(420.0, 18.0, 162.0, 230.0)
    $panelPath = [System.Drawing.Drawing2D.GraphicsPath]::new()
    Add-RoundedRect -path $panelPath -x 420 -y 18 -w 162 -h 230 -r 10
    $panelBrush = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb(28, 0x1f, 0x7a, 0x8c))
    $g.FillPath($panelBrush, $panelPath)
    $panelBrush.Dispose()
    # Panel header strip.
    $headerPath = [System.Drawing.Drawing2D.GraphicsPath]::new()
    Add-RoundedRect -path $headerPath -x 420 -y 18 -w 162 -h 26 -r 10
    $headerBrush = [System.Drawing.Drawing2D.LinearGradientBrush]::new(
        [System.Drawing.RectangleF]::new(420.0, 18.0, 162.0, 26.0),
        [System.Drawing.Color]::FromArgb(220, 0x3a, 0xa6, 0xb9),
        [System.Drawing.Color]::FromArgb(220, 0x1f, 0x7a, 0x8c),
        0.0)
    $g.FillPath($headerBrush, $headerPath)
    $headerBrush.Dispose(); $headerPath.Dispose()
    # Three macOS-style dots in the header (charming, neutral).
    $dotColors = @(
        [System.Drawing.Color]::FromArgb(220, 0xff, 0xff, 0xff)
    )
    for ($i = 0; $i -lt 3; $i++) {
        $cx = 432 + ($i * 12)
        $dot = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb(180, 0xff, 0xff, 0xff))
        $g.FillEllipse($dot, $cx, 27, 6, 6)
        $dot.Dispose()
    }
    # Faux "table rows" — alternating soft stripes.
    $rowColor = [System.Drawing.Color]::FromArgb(38, 0x1f, 0x7a, 0x8c)
    $rowBrush = [System.Drawing.SolidBrush]::new($rowColor)
    for ($i = 0; $i -lt 8; $i++) {
        $y = 56 + ($i * 22)
        $g.FillRectangle($rowBrush, 432, $y, 138, 1)
    }
    $rowBrush.Dispose()
    # A few faint "value bars" inside the panel for visual rhythm.
    $valBrush = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb(60, 0x3a, 0xa6, 0xb9))
    $valWidths = 72, 96, 54, 84, 108, 66, 90, 78
    for ($i = 0; $i -lt $valWidths.Length; $i++) {
        $y = 62 + ($i * 22)
        $g.FillRectangle($valBrush, 432, $y, $valWidths[$i], 6)
    }
    $valBrush.Dispose()
    $panelPath.Dispose()

    # --- 3. Soft halo behind the brand mark ---------------------------------
    # Outer radial-ish glow drawn as a series of concentric translucent ellipses.
    for ($r = 70; $r -ge 36; $r -= 4) {
        $alpha = [int](6 + (70 - $r) * 0.8)
        if ($alpha -lt 4) { $alpha = 4 }
        if ($alpha -gt 28) { $alpha = 28 }
        $halo = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb($alpha, 0x3a, 0xa6, 0xb9))
        $cx = 70; $cy = 68
        $g.FillEllipse($halo, $cx - $r, $cy - $r, $r * 2, $r * 2)
        $halo.Dispose()
    }

    # --- 4. Brand mark (drop shadow + mark) ---------------------------------
    $markSize = 84
    $mark = Render-Mark -size $markSize
    # Drop shadow.
    $shadow = [System.Drawing.Bitmap]::new($markSize, $markSize, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $sg = [System.Drawing.Graphics]::FromImage($shadow)
    $sg.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $sg.Clear([System.Drawing.Color]::Transparent)
    $shadowPath = [System.Drawing.Drawing2D.GraphicsPath]::new()
    Add-RoundedRect -path $shadowPath -x 0 -y 0 -w $markSize -h $markSize -r ([float]($markSize * 40.0 / 256.0))
    $shBrush = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb(70, 0x10, 0x2a, 0x33))
    $sg.FillPath($shBrush, $shadowPath)
    $shBrush.Dispose(); $shadowPath.Dispose(); $sg.Dispose()
    # Draw the shadow slightly offset (no real blur in GDI+, but the halo above carries the soft edge).
    $g.DrawImage($shadow, [System.Drawing.Rectangle]::new(31, 32, $markSize, $markSize))
    $shadow.Dispose()
    $g.DrawImage($mark, [System.Drawing.Rectangle]::new(28, 26, $markSize, $markSize))
    $mark.Dispose()

    # --- 5. Wordmark + subtitle ---------------------------------------------
    $titleFont = [System.Drawing.Font]::new('Segoe UI', 30.0, [System.Drawing.FontStyle]::Bold)
    $subtitleFont = [System.Drawing.Font]::new('Segoe UI', 11.5, [System.Drawing.FontStyle]::Regular)
    $titleBrush = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb(255, 0x1f, 0x33, 0x47))
    $subBrush = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb(255, 0x4a, 0x6b, 0x7a))
    $g.DrawString('NaviEaver', $titleFont, $titleBrush, 126.0, 28.0)
    $g.DrawString('Powered by DBeaver', $subtitleFont, $subBrush, 129.0, 76.0)

    # NOTE: version + author credit are NOT baked in here — DBeaverSplashHandler paints
    # them at runtime over y≈100..140 via the `versionInfoCoord` rect in plugin.xml so we
    # can bump the version string in code without re-rendering this PNG.

    # --- 6. Credit chip near the bottom-left, above the loading-message band.
    $chipFont = [System.Drawing.Font]::new('Segoe UI', 8.0, [System.Drawing.FontStyle]::Regular)
    $chipBrush = [System.Drawing.SolidBrush]::new([System.Drawing.Color]::FromArgb(180, 0x4a, 0x6b, 0x7a))
    $chipText = [char]0x00A9 + ' NaviEaver ' + [char]0x00B7 + ' Customized by ducdt1298'
    $g.DrawString($chipText, $chipFont, $chipBrush, 30.0, 244.0)
    $chipFont.Dispose(); $chipBrush.Dispose()

    # --- 7. Two-tone gradient accent rule above the runtime progress strip --
    $accentRect = [System.Drawing.RectangleF]::new(0.0, 283.0, [float]$w, 4.0)
    $accentGrad = [System.Drawing.Drawing2D.LinearGradientBrush]::new(
        $accentRect,
        [System.Drawing.Color]::FromArgb(255, 0x1f, 0x7a, 0x8c),
        [System.Drawing.Color]::FromArgb(255, 0x7e, 0xd8, 0xe3),
        0.0)
    $g.FillRectangle($accentGrad, $accentRect)
    $accentGrad.Dispose()

    $titleFont.Dispose(); $subtitleFont.Dispose()
    $titleBrush.Dispose(); $subBrush.Dispose()
    $g.Dispose()
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    Write-Host "  wrote $path"
}

# ---- run ----

Write-Host 'Rendering NaviEaver brand assets...'

# PNG window-icon set.
$windowSizes = 16, 32, 48, 64, 256
$windowBitmaps = @{}
foreach ($sz in $windowSizes) {
    $bmp = Render-Mark -size $sz
    $windowBitmaps[$sz] = $bmp
    Save-Png -bmp $bmp -path (Join-Path $AppIconDir "navieaver$sz.png")
}

# About-dialog hero (128 PNG).
$aboutBmp = Render-Mark -size 128
Save-Png -bmp $aboutBmp -path (Join-Path $AppIconDir 'navieaver_about.png')
$aboutBmp.Dispose()

# NaviEaver logo for the shared org.jkiss.dbeaver.ui bundle (UIIcon.NAVIEAVER_LOGO / _SMALL) —
# used by notification pop-ups and the system tray. Sizes mirror the old dbeaver_logo_* assets.
Save-Png -bmp $windowBitmaps[48] -path (Join-Path $UiIconDir 'navieaver_logo_medium.png')
Save-Png -bmp $windowBitmaps[16] -path (Join-Path $UiIconDir 'navieaver_logo_small.png')
Save-Png -bmp $windowBitmaps[32] -path (Join-Path $UiIconDir 'navieaver_logo_small@2x.png')

# Linux launcher window icon — feature build.properties references this exact path.
$linuxBmp = Render-Mark -size 256
Save-Png -bmp $linuxBmp -path (Join-Path $LauncherIconDir 'navieaver.png')
$linuxBmp.Dispose()

# Launcher .ico — full multi-res set (24 and 128 included for crisp scaling).
$icoSizes = 16, 24, 32, 48, 64, 128, 256
$icoBitmaps = New-Object System.Collections.ArrayList
foreach ($sz in $icoSizes) {
    if ($windowBitmaps.ContainsKey($sz)) {
        [void]$icoBitmaps.Add($windowBitmaps[$sz])
    } else {
        [void]$icoBitmaps.Add((Render-Mark -size $sz))
    }
}
Write-MultiResIco -path (Join-Path $LauncherIconDir 'navieaver.ico') -bitmaps ([System.Drawing.Bitmap[]]$icoBitmaps.ToArray([System.Drawing.Bitmap]))

# macOS .icns.
$icnsBmp = if ($windowBitmaps.ContainsKey(256)) { $windowBitmaps[256] } else { Render-Mark -size 256 }
Write-Icns -path (Join-Path $LauncherIconDir 'navieaver.icns') -bmp256 $icnsBmp

# Linux .xpm — 32x32 is the historical standard for Eclipse RCP launchers.
$xpmBmp = if ($windowBitmaps.ContainsKey(32)) { $windowBitmaps[32] } else { Render-Mark -size 32 }
Write-Xpm -path (Join-Path $LauncherIconDir 'navieaver.xpm') -bmp $xpmBmp

# Splash.
Write-Splash -path (Join-Path $AppRoot 'splash.png')

# Cleanup.
foreach ($bmp in $windowBitmaps.Values) { $bmp.Dispose() }
foreach ($bmp in $icoBitmaps) { try { $bmp.Dispose() } catch {} }

Write-Host 'Done.'
