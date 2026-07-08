# Generates the NaviEaver icon set from tools/icon-sources/icon-map.csv.
#
# Per CSV row:
#   source_type=lucide      -> copy Lucide source, recolor to brand stroke, write
#   source_type=custom      -> read tools/icon-sources/custom/{source_name}.svg, recolor, write
#   source_type=skip        -> no-op (leave existing target file untouched)
#
# When target is .svg the recoloured SVG is written directly.
# When target is .png or .gif, the SVG is rasterised via WPF (which parses SVG
# path data natively). A second 32x32 PNG variant is written if a sibling
# {name}@2x.png exists.
#
# After all rows: emits tools/icon-sources/contact-sheet.html so a reviewer can
# eyeball the whole set on one page, and validates that DBIcon/UIIcon literal
# references still resolve to files on disk.

$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
$CsvPath = Join-Path $RepoRoot 'tools\icon-sources\icon-map.csv'
$LucideDir = Join-Path $RepoRoot 'tools\icon-sources\lucide'
$CustomDir = Join-Path $RepoRoot 'tools\icon-sources\custom'
$ContactSheet = Join-Path $RepoRoot 'tools\icon-sources\contact-sheet.html'

# Brand stroke (NaviEaver). Darkened a notch from #0f9d8f for a slightly bolder icon tone.
$BrandStroke = '#0c8478'

if (-not (Test-Path $CsvPath)) { throw "Missing $CsvPath - run scan-icon-targets.ps1 first" }
if (-not (Test-Path $LucideDir)) { throw "Missing $LucideDir - vendor Lucide first" }
if (-not (Test-Path $CustomDir)) { New-Item -ItemType Directory -Force $CustomDir | Out-Null }

# Load WPF assemblies for SVG path rasterisation.
Add-Type -AssemblyName PresentationCore
Add-Type -AssemblyName PresentationFramework
Add-Type -AssemblyName WindowsBase
Add-Type -AssemblyName System.Xaml

function Get-SourceSvg {
    param([string]$sourceType, [string]$sourceName)
    switch ($sourceType) {
        'lucide' {
            $p = Join-Path $LucideDir "$sourceName.svg"
            if (-not (Test-Path $p)) { throw "Lucide source not found: $p" }
            return (Get-Content $p -Raw)
        }
        'custom' {
            $p = Join-Path $CustomDir "$sourceName.svg"
            if (-not (Test-Path $p)) { throw "Custom source not found: $p" }
            return (Get-Content $p -Raw)
        }
        default { throw "Unsupported source_type for Get-SourceSvg: $sourceType" }
    }
}

function ConvertTo-BrandedSvg {
    param([string]$svgContent, [string]$brand)
    # 1. Recolour: currentColor -> brand stroke.
    $out = $svgContent -replace 'currentColor', $brand
    # 2. Normalise rendered size to 16x16 (the SWT default for toolbar/tree icons).
    #    DBeaver's original SVGs declare width="16" height="16" with viewBox="0 0 16 16".
    #    Lucide ships at width="24" height="24" viewBox="0 0 24 24"; if we keep the 24
    #    attributes, Batik renders the path at 24px and breaks the surrounding layout.
    #    Force width/height to 16 while leaving viewBox at "0 0 24 24" so Batik scales
    #    the geometry down naturally. Scope the replacement to the root <svg> tag only -
    #    a global regex would corrupt <rect width="18"> children.
    $evaluator = {
        param($m)
        $s = $m.Value
        # Negative lookbehind on '-' so compound attributes like 'stroke-width'
        # and 'stroke-height' are NOT matched - we only want the bare width/height.
        $s = $s -replace '(?<!-)width="\d+"',  'width="16"'
        $s = $s -replace '(?<!-)height="\d+"', 'height="16"'
        return $s
    }
    $out = [regex]::Replace($out, '<svg[^>]*>', $evaluator, [System.Text.RegularExpressions.RegexOptions]::Singleline)
    return $out
}

# WPF rasteriser: parses the SVG (light parse of <path>, <rect>, <circle>, <line>,
# <polyline>, <polygon>) and renders to a PNG/GIF bitmap.
function Get-SvgGeometry {
    param([System.Xml.XmlElement]$node)
    switch ($node.LocalName) {
        'path' {
            $d = $node.GetAttribute('d')
            if (-not $d) { return $null }
            return [System.Windows.Media.Geometry]::Parse($d)
        }
        'rect' {
            $x = [double]($node.GetAttribute('x'))
            $y = [double]($node.GetAttribute('y'))
            $w = [double]($node.GetAttribute('width'))
            $h = [double]($node.GetAttribute('height'))
            $rx = $node.GetAttribute('rx')
            $r = if ($rx) { [double]$rx } else { 0.0 }
            $rect = New-Object System.Windows.Rect($x, $y, $w, $h)
            return New-Object System.Windows.Media.RectangleGeometry($rect, $r, $r)
        }
        'circle' {
            $cx = [double]($node.GetAttribute('cx'))
            $cy = [double]($node.GetAttribute('cy'))
            $r  = [double]($node.GetAttribute('r'))
            $center = New-Object System.Windows.Point($cx, $cy)
            return New-Object System.Windows.Media.EllipseGeometry($center, $r, $r)
        }
        'ellipse' {
            $cx = [double]($node.GetAttribute('cx'))
            $cy = [double]($node.GetAttribute('cy'))
            $rx = [double]($node.GetAttribute('rx'))
            $ry = [double]($node.GetAttribute('ry'))
            $center = New-Object System.Windows.Point($cx, $cy)
            return New-Object System.Windows.Media.EllipseGeometry($center, $rx, $ry)
        }
        'line' {
            $x1 = [double]($node.GetAttribute('x1'))
            $y1 = [double]($node.GetAttribute('y1'))
            $x2 = [double]($node.GetAttribute('x2'))
            $y2 = [double]($node.GetAttribute('y2'))
            $p1 = New-Object System.Windows.Point($x1, $y1)
            $p2 = New-Object System.Windows.Point($x2, $y2)
            return New-Object System.Windows.Media.LineGeometry($p1, $p2)
        }
        { $_ -in 'polyline','polygon' } {
            $pts = $node.GetAttribute('points')
            if (-not $pts) { return $null }
            $closed = ($node.LocalName -eq 'polygon')
            $sg = New-Object System.Windows.Media.StreamGeometry
            $ctx = $sg.Open()
            try {
                $tokens = $pts -split '[\s,]+' | Where-Object { $_ -ne '' }
                $first = $true
                for ($i = 0; $i -lt $tokens.Count; $i += 2) {
                    if ($i + 1 -ge $tokens.Count) { break }
                    $p = New-Object System.Windows.Point([double]$tokens[$i], [double]$tokens[$i + 1])
                    if ($first) {
                        $ctx.BeginFigure($p, $false, $closed)
                        $first = $false
                    } else {
                        $ctx.LineTo($p, $true, $false)
                    }
                }
            } finally { $ctx.Close() }
            $sg.Freeze()
            return $sg
        }
        default { return $null }
    }
}

function ConvertSvg-ToBitmap {
    param([string]$svgContent, [int]$size, [string]$brand)
    [xml]$xml = $svgContent
    $svg = $xml.DocumentElement
    $vb = $svg.GetAttribute('viewBox')
    if (-not $vb) { $vb = '0 0 24 24' }
    $parts = $vb -split '\s+'
    $vbX = [double]$parts[0]; $vbY = [double]$parts[1]
    $vbW = [double]$parts[2]; $vbH = [double]$parts[3]

    $stroke = $svg.GetAttribute('stroke')
    if (-not $stroke -or $stroke -eq 'currentColor') { $stroke = $brand }
    $fill = $svg.GetAttribute('fill')
    if (-not $fill) { $fill = 'none' }
    $sw = $svg.GetAttribute('stroke-width')
    $strokeWidth = if ($sw) { [double]$sw } else { 2.0 }
    $lineCap = $svg.GetAttribute('stroke-linecap')
    $lineJoin = $svg.GetAttribute('stroke-linejoin')

    $brushConv = [System.Windows.Media.BrushConverter]::new()
    $strokeBrush = $brushConv.ConvertFromString($stroke)
    $fillBrush = if ($fill -eq 'none') { $null } else { $brushConv.ConvertFromString($fill) }

    $pen = New-Object System.Windows.Media.Pen($strokeBrush, $strokeWidth)
    if ($lineCap -eq 'round') {
        $pen.StartLineCap = [System.Windows.Media.PenLineCap]::Round
        $pen.EndLineCap   = [System.Windows.Media.PenLineCap]::Round
    }
    if ($lineJoin -eq 'round') {
        $pen.LineJoin = [System.Windows.Media.PenLineJoin]::Round
    }
    $pen.Freeze()

    $visual = New-Object System.Windows.Media.DrawingVisual
    $dc = $visual.RenderOpen()
    try {
        # Scale viewBox -> size
        $scale = [double]$size / [double]$vbW
        $tx = New-Object System.Windows.Media.TransformGroup
        $tx.Children.Add((New-Object System.Windows.Media.TranslateTransform(-$vbX, -$vbY)))
        $tx.Children.Add((New-Object System.Windows.Media.ScaleTransform($scale, $scale)))
        $dc.PushTransform($tx)
        foreach ($child in $svg.ChildNodes) {
            if ($child.NodeType -ne [System.Xml.XmlNodeType]::Element) { continue }
            $geo = Get-SvgGeometry -node $child
            if ($null -eq $geo) { continue }
            # per-element overrides
            $elStroke = $child.GetAttribute('stroke')
            $elFill   = $child.GetAttribute('fill')
            $useFill  = $fillBrush
            if ($elFill) {
                $useFill = if ($elFill -eq 'none') { $null } elseif ($elFill -eq 'currentColor') { $strokeBrush } else { $brushConv.ConvertFromString($elFill) }
            }
            $usePen = $pen
            if ($elStroke -and $elStroke -ne 'currentColor') {
                $b = $brushConv.ConvertFromString($elStroke)
                $usePen = New-Object System.Windows.Media.Pen($b, $strokeWidth)
                if ($lineCap -eq 'round') {
                    $usePen.StartLineCap = [System.Windows.Media.PenLineCap]::Round
                    $usePen.EndLineCap   = [System.Windows.Media.PenLineCap]::Round
                }
                if ($lineJoin -eq 'round') {
                    $usePen.LineJoin = [System.Windows.Media.PenLineJoin]::Round
                }
                $usePen.Freeze()
            }
            $dc.DrawGeometry($useFill, $usePen, $geo)
        }
        $dc.Pop()
    } finally { $dc.Close() }

    $rtb = New-Object System.Windows.Media.Imaging.RenderTargetBitmap($size, $size, 96, 96, [System.Windows.Media.PixelFormats]::Pbgra32)
    $rtb.Render($visual)
    return $rtb
}

function Save-BitmapPng {
    param([System.Windows.Media.Imaging.BitmapSource]$bitmap, [string]$path)
    $dir = Split-Path -Parent $path
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force $dir | Out-Null }
    $enc = New-Object System.Windows.Media.Imaging.PngBitmapEncoder
    $enc.Frames.Add([System.Windows.Media.Imaging.BitmapFrame]::Create($bitmap))
    $fs = [System.IO.File]::Create($path)
    try { $enc.Save($fs) } finally { $fs.Dispose() }
}

function Save-BitmapGif {
    param([System.Windows.Media.Imaging.BitmapSource]$bitmap, [string]$path)
    $dir = Split-Path -Parent $path
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force $dir | Out-Null }
    $enc = New-Object System.Windows.Media.Imaging.GifBitmapEncoder
    $enc.Frames.Add([System.Windows.Media.Imaging.BitmapFrame]::Create($bitmap))
    $fs = [System.IO.File]::Create($path)
    try { $enc.Save($fs) } finally { $fs.Dispose() }
}

# ---- main ----

$rows = Import-Csv $CsvPath
$wrote = 0
$skipped = 0
$failed = 0
$writtenPaths = New-Object System.Collections.ArrayList

foreach ($row in $rows) {
    $target = Join-Path $RepoRoot ($row.target_path -replace '/', '\')
    switch ($row.source_type) {
        'skip' { $skipped++; continue }
        'lucide' {
            try {
                $svg = Get-SourceSvg -sourceType 'lucide' -sourceName $row.source_name
                $branded = ConvertTo-BrandedSvg -svgContent $svg -brand $BrandStroke
                $ext = [System.IO.Path]::GetExtension($target).ToLower()
                if ($ext -eq '.svg') {
                    $dir = Split-Path -Parent $target
                    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force $dir | Out-Null }
                    [System.IO.File]::WriteAllText($target, $branded, [System.Text.UTF8Encoding]::new($false))
                } elseif ($ext -eq '.png') {
                    $bmp = ConvertSvg-ToBitmap -svgContent $branded -size 16 -brand $BrandStroke
                    Save-BitmapPng -bitmap $bmp -path $target
                    # @2x variant
                    $base = [System.IO.Path]::GetFileNameWithoutExtension($target)
                    $atx = Join-Path (Split-Path -Parent $target) "$base@2x.png"
                    if (Test-Path $atx) {
                        $bmp2 = ConvertSvg-ToBitmap -svgContent $branded -size 32 -brand $BrandStroke
                        Save-BitmapPng -bitmap $bmp2 -path $atx
                        [void]$writtenPaths.Add($atx)
                    }
                } elseif ($ext -eq '.gif') {
                    $bmp = ConvertSvg-ToBitmap -svgContent $branded -size 16 -brand $BrandStroke
                    Save-BitmapGif -bitmap $bmp -path $target
                } else {
                    Write-Warning "Unknown ext for $target"
                    $failed++; continue
                }
                [void]$writtenPaths.Add($target)
                $wrote++
            } catch {
                Write-Warning "Failed $($row.target_path): $_"
                $failed++
            }
        }
        'custom' {
            try {
                $svg = Get-SourceSvg -sourceType 'custom' -sourceName $row.source_name
                $branded = ConvertTo-BrandedSvg -svgContent $svg -brand $BrandStroke
                $ext = [System.IO.Path]::GetExtension($target).ToLower()
                if ($ext -eq '.svg') {
                    $dir = Split-Path -Parent $target
                    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Force $dir | Out-Null }
                    [System.IO.File]::WriteAllText($target, $branded, [System.Text.UTF8Encoding]::new($false))
                } elseif ($ext -eq '.png') {
                    $bmp = ConvertSvg-ToBitmap -svgContent $branded -size 16 -brand $BrandStroke
                    Save-BitmapPng -bitmap $bmp -path $target
                    $base = [System.IO.Path]::GetFileNameWithoutExtension($target)
                    $atx = Join-Path (Split-Path -Parent $target) "$base@2x.png"
                    if (Test-Path $atx) {
                        $bmp2 = ConvertSvg-ToBitmap -svgContent $branded -size 32 -brand $BrandStroke
                        Save-BitmapPng -bitmap $bmp2 -path $atx
                        [void]$writtenPaths.Add($atx)
                    }
                } elseif ($ext -eq '.gif') {
                    $bmp = ConvertSvg-ToBitmap -svgContent $branded -size 16 -brand $BrandStroke
                    Save-BitmapGif -bitmap $bmp -path $target
                }
                [void]$writtenPaths.Add($target)
                $wrote++
            } catch {
                Write-Warning "Failed $($row.target_path): $_"
                $failed++
            }
        }
        default {
            Write-Warning "Unknown source_type for $($row.target_path): $($row.source_type)"
            $failed++
        }
    }
}

Write-Host ""
Write-Host ("Wrote:   {0} icon files" -f $wrote)
Write-Host ("Skipped: {0} rows (left untouched)" -f $skipped)
Write-Host ("Failed:  {0}" -f $failed)
Write-Host ""

# Contact sheet
Write-Host "Generating contact sheet..."
$sb = New-Object System.Text.StringBuilder
[void]$sb.AppendLine('<!doctype html><html><head><meta charset="utf-8"><title>NaviEaver icon contact sheet</title>')
[void]$sb.AppendLine('<style>')
[void]$sb.AppendLine('body{font-family:Segoe UI,sans-serif;background:#f5f7f8;color:#1f3347;margin:24px}')
[void]$sb.AppendLine('h1{font-weight:600;margin-bottom:4px}')
[void]$sb.AppendLine('.meta{color:#4a6b7a;margin-bottom:24px}')
[void]$sb.AppendLine('.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(280px,1fr));gap:12px}')
[void]$sb.AppendLine('.cell{background:#fff;border:1px solid #d5dadd;border-radius:8px;padding:10px;display:flex;align-items:center;gap:10px;font-size:11px}')
[void]$sb.AppendLine('.cell img{flex-shrink:0;width:32px;height:32px;background:#fafbfc;border:1px solid #eef0f2;border-radius:4px;padding:2px}')
[void]$sb.AppendLine('.cell .name{font-family:Consolas,monospace;color:#1f3347;word-break:break-all;line-height:1.4}')
[void]$sb.AppendLine('.cell .src{color:#4a6b7a;font-size:10px;margin-top:2px}')
[void]$sb.AppendLine('</style></head><body>')
[void]$sb.AppendLine("<h1>NaviEaver icon contact sheet</h1>")
[void]$sb.AppendLine("<div class=`"meta`">$wrote replaced &middot; $skipped skipped &middot; $failed failed &middot; brand stroke $BrandStroke</div>")
[void]$sb.AppendLine('<div class="grid">')
foreach ($row in ($rows | Where-Object source_type -in 'lucide','custom' | Sort-Object target_path)) {
    $rel = $row.target_path
    $name = Split-Path -Leaf $rel
    $src = "$($row.source_type):$($row.source_name)"
    $imgRel = '..\..\' + ($rel -replace '/', '\')
    [void]$sb.AppendLine("<div class=`"cell`"><img src=`"$($imgRel.Replace('\','/'))`" alt=`"$name`"><div><div class=`"name`">$rel</div><div class=`"src`">$src</div></div></div>")
}
[void]$sb.AppendLine('</div></body></html>')
[System.IO.File]::WriteAllText($ContactSheet, $sb.ToString(), [System.Text.UTF8Encoding]::new($false))
Write-Host "  wrote $ContactSheet"

# Validation: every DBIcon/UIIcon literal must still point at an on-disk file.
Write-Host ""
Write-Host "Validating live icon references..."
$missing = 0
$enumFiles = @(
    (Join-Path $RepoRoot 'plugins\org.jkiss.dbeaver.model\src\org\jkiss\dbeaver\model\DBIcon.java'),
    (Join-Path $RepoRoot 'plugins\org.jkiss.dbeaver.ui\src\org\jkiss\dbeaver\ui\UIIcon.java')
)
foreach ($ef in $enumFiles) {
    if (-not (Test-Path $ef)) { continue }
    $bundle = if ($ef -like '*DBIcon.java') { 'org.jkiss.dbeaver.model' } else { 'org.jkiss.dbeaver.ui' }
    $matches = Select-String -Path $ef -Pattern '"([\w\-/]+\.(?:svg|png|gif))"' -AllMatches
    foreach ($m in $matches.Matches) {
        $sub = $m.Groups[1].Value
        $full = Join-Path $RepoRoot ("plugins\$bundle\icons\" + ($sub -replace '/', '\'))
        if (-not (Test-Path $full)) {
            Write-Warning "MISSING $bundle/icons/$sub (declared in $(Split-Path -Leaf $ef))"
            $missing++
        }
    }
}
if ($missing -eq 0) {
    Write-Host "  all icon enum literals resolve to files on disk"
} else {
    Write-Host ("  {0} missing references" -f $missing) -ForegroundColor Yellow
}

Write-Host ""
Write-Host "Done."
