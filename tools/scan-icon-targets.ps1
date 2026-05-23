# Scans the workspace for icon files in-scope for the NaviEaver icon refresh and
# emits a CSV mapping at tools/icon-sources/icon-map.csv with one row per target.
#
# The human edits the CSV next: fill source_type with `lucide`, `custom`, or
# `skip`, and source_name with the corresponding Lucide kebab-case name or the
# custom SVG basename under tools/icon-sources/custom/.
#
# Exclusions encoded here (must match the plan):
#   - vendor logos in plugins/org.jkiss.dbeaver.ext.*/icons/{*_icon.*,*_logo.*}
#   - the filter/sort glyph PNGs at plugins/org.jkiss.dbeaver.ui.editors.data/icons/filter/
#   - any *@2x.png variant (handled implicitly via its 1x counterpart)

$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
$PluginsDir = Join-Path $RepoRoot 'plugins'
$OutDir = Join-Path $RepoRoot 'tools\icon-sources'
$OutCsv = Join-Path $OutDir 'icon-map.csv'

if (-not (Test-Path $OutDir)) {
    New-Item -ItemType Directory -Force $OutDir | Out-Null
}

# Hard exclusions: the filter/sort + and ()+ glyphs the user requires unchanged.
$HardSkipFiles = @(
    'plugins\org.jkiss.dbeaver.ui.editors.data\icons\filter\filter-add.png',
    'plugins\org.jkiss.dbeaver.ui.editors.data\icons\filter\filter-group-add.png'
)

function Is-VendorLogo {
    param([string]$relPath)
    # Vendor logos sit inside ext.* plugins and use the *_icon.* / *_logo.* naming.
    if ($relPath -notlike 'plugins\org.jkiss.dbeaver.ext.*') { return $false }
    $name = Split-Path -Leaf $relPath
    # Allow generic shape PNGs (e.g. compile.png, tools.png) that aren't vendor branding.
    if ($name -match '(?i)_(icon|logo)(_big)?(@2x)?\.(png|svg|gif)$') { return $true }
    # A handful of vendor-branded files don't fit the naming convention - list them.
    $extraVendorBasenames = @(
        'exasol.png','exasol_pro.png','toad.png','toad@2x.png','toad_big.png','toad_big@2x.png'
    )
    if ($extraVendorBasenames -contains $name.ToLower()) { return $true }
    return $false
}

function Is-At2x {
    param([string]$relPath)
    return ($relPath -match '@2x\.png$')
}

function Is-FilterGlyph {
    param([string]$relPath)
    $norm = $relPath.Replace('/', '\')
    return ($HardSkipFiles -contains $norm)
}

Write-Host "Scanning $PluginsDir for icon targets..."

$allFiles = Get-ChildItem -Path $PluginsDir -Recurse -File -Include *.svg,*.png,*.gif |
    Where-Object { $_.FullName -match '\\icons\\' }

$totalScanned = $allFiles.Count
Write-Host "  scanned $totalScanned icon files under plugins/**/icons/"

$rows = New-Object System.Collections.ArrayList
$excVendor = 0
$exc2x = 0
$excGlyph = 0

foreach ($f in $allFiles) {
    $rel = $f.FullName.Substring($RepoRoot.Length + 1)
    if (Is-FilterGlyph $rel)  { $excGlyph++;  continue }
    if (Is-VendorLogo $rel)   { $excVendor++; continue }
    if (Is-At2x $rel)         { $exc2x++;     continue }

    # Normalise to forward slashes for the CSV (cross-platform friendly).
    $relPosix = $rel.Replace('\', '/')
    [void]$rows.Add([pscustomobject]@{
        target_path = $relPosix
        source_type = 'TODO'
        source_name = ''
        notes       = ''
    })
}

Write-Host ""
Write-Host "Exclusions:"
Write-Host ("  vendor logos:     {0}" -f $excVendor)
Write-Host ("  @2x.png variants: {0}" -f $exc2x)
Write-Host ("  filter glyphs:    {0}" -f $excGlyph)
Write-Host ("  in-scope targets: {0}" -f $rows.Count)
Write-Host ""

# Sort by path so the CSV is reviewable and diffs are stable.
$sorted = $rows | Sort-Object target_path

# Format breakdown of in-scope set, useful when deciding rasterizer needs.
$bySvg = ($sorted | Where-Object { $_.target_path -like '*.svg' }).Count
$byPng = ($sorted | Where-Object { $_.target_path -like '*.png' }).Count
$byGif = ($sorted | Where-Object { $_.target_path -like '*.gif' }).Count
Write-Host "In-scope formats:"
Write-Host ("  .svg: {0}" -f $bySvg)
Write-Host ("  .png: {0}" -f $byPng)
Write-Host ("  .gif: {0}" -f $byGif)
Write-Host ""

# Preserve existing curated rows if the CSV already exists: re-import, keep the
# user's source_type/source_name/notes for paths that still exist, and only
# emit TODO for new paths.
$preserved = @{}
if (Test-Path $OutCsv) {
    Write-Host "Existing $OutCsv found - preserving curated rows."
    $existing = Import-Csv $OutCsv
    foreach ($row in $existing) {
        if ($row.source_type -and $row.source_type -ne 'TODO') {
            $preserved[$row.target_path] = $row
        }
    }
    Write-Host ("  preserved {0} curated rows" -f $preserved.Count)
}

foreach ($r in $sorted) {
    if ($preserved.ContainsKey($r.target_path)) {
        $p = $preserved[$r.target_path]
        $r.source_type = $p.source_type
        $r.source_name = $p.source_name
        $r.notes       = $p.notes
    }
}

$sorted | Export-Csv -Path $OutCsv -NoTypeInformation -Encoding UTF8
Write-Host ("Wrote {0} rows to {1}" -f $sorted.Count, $OutCsv)
