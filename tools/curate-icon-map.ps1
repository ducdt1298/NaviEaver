# Auto-curate tools/icon-sources/icon-map.csv by matching target filenames to
# Lucide names. Any path the heuristic can't confidently map falls back to
# source_type=skip (the existing file stays untouched).
#
# Re-runnable: only rewrites rows with source_type IN (TODO, skip-auto). User-
# edited rows (lucide-manual, custom, skip) are preserved.

$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
$CsvPath = Join-Path $RepoRoot 'tools\icon-sources\icon-map.csv'
$LucideDir = Join-Path $RepoRoot 'tools\icon-sources\lucide'

if (-not (Test-Path $CsvPath)) { throw "Missing $CsvPath - run scan-icon-targets.ps1 first" }
if (-not (Test-Path $LucideDir)) { throw "Missing $LucideDir - vendor Lucide first" }

# Build a hashset of valid Lucide names for O(1) lookup.
$lucideNames = @{}
Get-ChildItem $LucideDir -Filter *.svg -File | ForEach-Object {
    $lucideNames[$_.BaseName] = $true
}
Write-Host "Loaded $($lucideNames.Count) Lucide icon names"

# Hand-tuned alias map: DBeaver basename (no extension, no _big/_small suffix) ->
# Lucide name. Add entries as needed. Order matters only for clarity.
$alias = @{
    # core actions
    'add' = 'plus'
    'remove' = 'minus'
    'delete' = 'trash-2'
    'cancel' = 'x'
    'close' = 'x'
    'ok' = 'check'
    'apply' = 'check'
    'save' = 'save'
    'save_as' = 'custom:save-as'
    'save_all' = 'save'
    'open' = 'folder-open'
    'edit' = 'pencil'
    'rename' = 'pencil-line'
    'copy' = 'copy'
    'cut' = 'scissors'
    'paste' = 'clipboard-paste'
    'refresh' = 'refresh-cw'
    'reload' = 'refresh-cw'
    'search' = 'search'
    'find' = 'search'
    'find_text' = 'search'
    'filter' = 'list-filter'
    'filter_off' = 'list-filter'
    'filter_apply' = 'list-filter'
    'filter_reset' = 'list-filter'
    'filter_value' = 'list-filter'
    'sort' = 'arrow-up-down'
    'sort_amount' = 'arrow-up-down'
    'sort_asc' = 'arrow-up'
    'sort_desc' = 'arrow-down'
    'sort_increase' = 'arrow-up'
    'sort_decrease' = 'arrow-down'
    'sort_inc' = 'arrow-up'
    'sort_dec' = 'arrow-down'
    'up' = 'arrow-up'
    'down' = 'arrow-down'
    'left' = 'arrow-left'
    'right' = 'arrow-right'
    'arrow_left' = 'arrow-left'
    'arrow_right' = 'arrow-right'
    'arrow_up' = 'arrow-up'
    'arrow_down' = 'arrow-down'
    'home' = 'house'
    'back' = 'arrow-left'
    'forward' = 'arrow-right'
    'settings' = 'settings'
    'preferences' = 'settings-2'
    'config' = 'settings'
    'configuration' = 'settings'
    'properties' = 'info'
    'properties_view' = 'info'
    'help' = 'circle-question-mark'
    'info' = 'info'
    'warning' = 'triangle-alert'
    'error' = 'circle-x'
    'success' = 'circle-check'
    'check' = 'check'
    'unchecked' = 'square'
    'checked' = 'square-check'
    'checkbox' = 'square'
    'lock' = 'lock'
    'unlock' = 'lock-open'
    'locked' = 'lock'
    'unlocked' = 'lock-open'
    'star' = 'star'
    'star_off' = 'star-off'
    'flag' = 'flag'
    'tag' = 'tag'
    'eye' = 'eye'
    'eye_off' = 'eye-off'
    'show' = 'eye'
    'hide' = 'eye-off'
    'visible' = 'eye'
    'invisible' = 'eye-off'
    'expand' = 'chevrons-down-up'
    'collapse' = 'chevrons-up-down'
    'expand_all' = 'chevrons-down-up'
    'collapse_all' = 'chevrons-up-down'
    'tree_expand' = 'chevron-right'
    'tree_collapse' = 'chevron-down'
    'plus' = 'plus'
    'minus' = 'minus'
    'menu' = 'menu'
    'more' = 'ellipsis'
    'ellipsis' = 'ellipsis'
    'dots' = 'ellipsis'
    'dots_horizontal' = 'ellipsis'
    'dots_vertical' = 'ellipsis-vertical'
    'import' = 'import'
    'export' = 'upload'
    'download' = 'download'
    'upload' = 'upload'
    'send' = 'send'
    'sync' = 'refresh-cw'
    'history' = 'history'
    'clock' = 'clock'
    'time' = 'clock'
    'calendar' = 'calendar'
    'calendar_picker' = 'calendar'
    'cal' = 'calendar'
    'date' = 'calendar'
    'play' = 'play'
    'pause' = 'pause'
    'stop' = 'square'
    'run' = 'play'
    'execute' = 'play'
    'execute_sql' = 'play'
    'rerun' = 'rotate-cw'
    'restart' = 'rotate-cw'
    'compile' = 'hammer'
    'build' = 'hammer'
    'debug' = 'bug'
    'breakpoint' = 'circle-dot'

    # files / folders
    'file' = 'file'
    'files' = 'files'
    'file_add' = 'file-plus'
    'file_new' = 'file-plus'
    'file_text' = 'file-text'
    'file_csv' = 'file-spreadsheet'
    'file_xml' = 'file-code'
    'file_json' = 'file-json'
    'file_zip' = 'file-archive'
    'folder' = 'folder'
    'folder_add' = 'folder-plus'
    'folder_new' = 'folder-plus'
    'folder_open' = 'folder-open'
    'project' = 'folder-git-2'
    'projects' = 'folder-git-2'
    'workspace' = 'folder-tree'

    # db / data
    'database' = 'database'
    'databases' = 'database'
    'database_add' = 'database'
    'database_connect' = 'plug-zap'
    'database_disconnect' = 'unplug'
    'database_refresh' = 'database-backup'
    'database_lock' = 'database'
    'database_unlock' = 'database'
    'database_navigator' = 'database'
    'database_browser' = 'database-search'
    'datasource' = 'database'
    'datasource_add' = 'database'
    'connection' = 'plug'
    'connect' = 'plug-zap'
    'disconnect' = 'unplug'
    'sql' = 'square-terminal'
    'sql_text' = 'square-terminal'
    'sql_run' = 'play'
    'sql_console' = 'square-terminal'
    'sql_editor' = 'square-terminal'
    'sql_script' = 'file-code'
    'sql_format' = 'align-left'
    'sql_validate' = 'circle-check'
    'sql_explain' = 'lightbulb'
    'sql_preview' = 'file-search'
    'table' = 'table'
    'tables' = 'table'
    'view' = 'eye'
    'views' = 'eye'
    'column' = 'columns-2'
    'columns' = 'columns-2'
    'row' = 'rows-2'
    'rows' = 'rows-2'
    'cell' = 'square'
    'cells' = 'grid-3x3'
    'grid' = 'grid-3x3'
    'list' = 'list'
    'card' = 'square'
    'cards' = 'layout-grid'
    'tree' = 'list-tree'
    'navigator' = 'list-tree'
    'json' = 'braces'
    'xml' = 'code-xml'
    'text' = 'type'
    'binary' = 'binary'
    'image' = 'image'
    'chart' = 'chart-column'
    'chart_bar' = 'chart-column'
    'chart_line' = 'chart-line'
    'chart_pie' = 'chart-pie'
    'chart_curve' = 'chart-spline'
    'panel' = 'panels-top-left'
    'tab' = 'panel-top'
    'tabs' = 'panels-top-left'
    'split' = 'split-square-horizontal'
    'merge' = 'merge'
    'compare' = 'arrow-left-right'
    'transform' = 'sparkles'
    'translate' = 'languages'
    'shuffle' = 'shuffle'
    'group' = 'group'
    'groups' = 'group'
    'ungroup' = 'group'

    # user / role
    'user' = 'user'
    'users' = 'users'
    'admin' = 'shield-user'
    'role' = 'shield-user'
    'roles' = 'shield-user'
    'permission' = 'shield-check'
    'permissions' = 'shield-check'
    'security' = 'shield'
    'password' = 'key'

    # tree-specific (model)
    'server' = 'server'
    'servers' = 'server'
    'cloud' = 'cloud'
    'web' = 'globe'
    'globe' = 'globe'
    'network' = 'network'
    'link' = 'link'
    'unlink' = 'unlink'

    # transactions / state
    'commit' = 'circle-check'
    'rollback' = 'undo-2'
    'transaction' = 'arrow-right-left'
    'autocommit' = 'check-check'
    'undo' = 'undo-2'
    'redo' = 'redo-2'

    # data row markers
    'row_added' = 'circle-plus'
    'row_modified' = 'circle-dot'
    'row_deleted' = 'circle-minus'
    'row_added_hl' = 'circle-plus'
    'row_modified_hl' = 'circle-dot'
    'row_deleted_hl' = 'circle-minus'
    'row_new' = 'circle-plus'
    'row_old' = 'circle'
    'row_dupl' = 'copy'

    # misc UI
    'notification' = 'bell'
    'bell' = 'bell'
    'pin' = 'pin'
    'unpin' = 'pin-off'
    'maximize' = 'maximize-2'
    'minimize' = 'minimize-2'
    'restore' = 'history'
    'fullscreen' = 'maximize'
    'zoom_in' = 'zoom-in'
    'zoom_out' = 'zoom-out'
    'zoom_fit' = 'maximize'
    'reset' = 'rotate-ccw'
    'clear' = 'eraser'
    'erase' = 'eraser'
    'wipe' = 'eraser'
    'mail' = 'mail'
    'envelope' = 'mail'
    'phone' = 'phone'
    'message' = 'message-square'
    'chat' = 'message-square'
    'comment' = 'message-square'
    'comments' = 'messages-square'
    'note' = 'sticky-note'
    'notes' = 'sticky-note'
    'pencil' = 'pencil'
    'brush' = 'brush'
    'palette' = 'palette'

    # connect/disconnect/relate
    'plus_minus' = 'plus-minus'
    'minus_minus' = 'minus'
    'arrow' = 'arrow-right'
    'go' = 'arrow-right'

    # navigation / branch
    'branch' = 'git-branch'
    'branches' = 'git-branch'
    'commit_local' = 'git-commit-horizontal'
    'commit_remote' = 'git-commit-horizontal'
    'git' = 'git-branch'

    # io
    'output' = 'square-arrow-out-up-right'
    'input' = 'square-arrow-in-down-left'
    'log' = 'scroll-text'
    'logs' = 'scroll-text'
    'console' = 'square-terminal'
    'terminal' = 'square-terminal'

    # tree entities (model/icons/tree/*.svg)
    'argument' = 'square-asterisk'
    'association' = 'arrow-left-right'
    'attribute' = 'hash'
    'class' = 'braces'
    'constraint' = 'shield-check'
    'data_file' = 'file-text'
    'data_type' = 'type'
    'database_category' = 'folder-tree'
    'database_shared' = 'database'
    'database_type' = 'database'
    'derived_column' = 'columns-3-cog'
    'event' = 'zap'
    'folder_admin' = 'folder-cog'
    'folder_constraint' = 'folder-lock'
    'folder_database' = 'folder'
    'folder_info' = 'folder-search'
    'folder_link' = 'folder-symlink'
    'folder_schema' = 'folder-tree'
    'folder_table' = 'folder'
    'folder_user' = 'folder-heart'
    'folder_view' = 'folder-open'
    'foreign_key' = 'key-round'
    'foreign_key_column' = 'link-2'
    'function' = 'square-function'
    'index' = 'list-ordered'
    'java_class' = 'braces'
    'java_interface' = 'braces'
    'job' = 'briefcase'
    'job_schedule' = 'calendar-clock'
    'page' = 'file'
    'partition' = 'rows-3'
    'procedure' = 'cog'
    'recycle_bin' = 'trash-2'
    'reference' = 'bookmark'
    'scheduler' = 'calendar-clock'
    'schema' = 'folder-tree'
    'schema_shared' = 'folder-tree'
    'schema_system' = 'folder-lock'
    'schema_util' = 'folder-cog'
    'script' = 'scroll'
    'script_folder' = 'folder-pen'
    'sequence' = 'list-ordered'
    'sessions' = 'users'
    'synonym' = 'repeat'
    'table_add' = 'table-properties'
    'table_alias' = 'table'
    'table_external' = 'table-of-contents'
    'table_index' = 'table-properties'
    'table_link' = 'link'
    'table_shared' = 'table'
    'tablespace' = 'archive'
    'task' = 'list-todo'
    'trigger' = 'zap'
    'unique_constraint' = 'key-round'
    'view_shared' = 'eye'

    # misc/* (ui-misc actions)
    'advanced_mode' = 'sliders-horizontal'
    'simple_mode' = 'sliders-vertical'
    'custom_mode' = 'settings-2'
    'align_to_center' = 'text-align-center'
    'align_to_left' = 'text-align-start'
    'align_to_right' = 'text-align-end'
    'arrow_top' = 'chevron-first'
    'arrow_bottom' = 'chevron-last'
    'arrow_left_all' = 'chevrons-left'
    'arrow_right_all' = 'chevrons-right'
    'arrow_reset' = 'rotate-ccw'
    'browser' = 'globe'
    'bullet_black' = 'circle'
    'bullet_green' = 'circle-check'
    'bullet_red' = 'circle-x'
    'bullet_star' = 'star'
    'checked_null' = 'square-dashed'
    'clean' = 'eraser'
    'clock_play' = 'timer'
    'clock_stop' = 'timer-off'
    'compile_log' = 'scroll-text'
    'config_table' = 'table-properties'
    'confirm' = 'circle-check-big'
    'cursor' = 'mouse-pointer-2'
    'dots_button' = 'ellipsis'
    'drop_down' = 'chevron-down'
    'edit_column' = 'pencil'
    'edit_database' = 'pencil'
    'edit_table' = 'pencil'
    'filter_add' = 'list-filter-plus'
    'filter_all' = 'list-filter'
    'filter_clipboard' = 'clipboard-list'
    'filter_config' = 'settings-2'
    'filter_connected' = 'list-filter'
    'filter_connections' = 'list-filter'
    'filter_containers' = 'list-filter'
    'filter_input' = 'list-filter'
    'filter_objects' = 'list-filter'
    'filter_save' = 'save'
    'fit_window' = 'maximize-2'
    'group_add' = 'users'
    'group_attributes' = 'group'
    'hide_all_details' = 'chevron-up'
    'show_all_details' = 'chevron-down'
    'show_main_details' = 'chevron-right'
    'jar' = 'archive'
    'layout' = 'layout-template'
    'link2' = 'link-2'
    'notification-close' = 'x'
    'notification-close-active' = 'x'
    'object_add' = 'circle-plus'
    'object_refresh' = 'refresh-cw'
    'object_remove' = 'circle-minus'
    'ok_mark' = 'check'
    'original_size' = 'maximize'
    'pages' = 'files'
    'present_checked' = 'square-check'
    'present_checked_null' = 'square-dashed'
    'present_unchecked' = 'square'
    'print' = 'printer'
    'qm' = 'circle-question-mark'
    'rotate' = 'rotate-cw'
    'rotate_left' = 'rotate-ccw'
    'rotate_right' = 'rotate-cw'
    'ruler_position' = 'ruler'
    'separator_h' = 'minus'
    'separator_v' = 'separator-horizontal'
    'sort_config' = 'sliders-horizontal'
    'sort_unknown' = 'arrow-up-down'
    'sources' = 'file-code'
    'textfield' = 'text-cursor-input'
    'tools' = 'wrench'
    'zoom' = 'zoom-in'

    # sql/* (sql editor actions)
    'accept' = 'check'
    'details' = 'list'
    'dup_allowed' = 'copy-plus'
    'dup_restricted' = 'copy-x'
    'page_data_grid' = 'grid-3x3'
    'page_data_grid_locked' = 'lock'
    'page_error' = 'file-question-mark'
    'page_explain_plan' = 'list-tree'
    'page_output' = 'file-output'
    'page_output_alert' = 'file-question-mark'
    'panel_customize' = 'sliders-horizontal'
    'parameter' = 'square-asterisk'
    'readonly' = 'lock'
    'reconnect' = 'refresh-cw'
    'resultset_count' = 'hash'
    'resultset_fetch_all' = 'chevrons-down'
    'resultset_fetch_page' = 'chevron-down'
    'resultset_first' = 'chevrons-up'
    'resultset_last' = 'chevrons-down'
    'resultset_next' = 'chevron-down'
    'resultset_previous' = 'chevron-up'
    'resultset_refresh' = 'refresh-cw'
    'revert' = 'undo-2'
    'row_add' = 'plus'
    'row_copy' = 'copy'
    'row_delete' = 'minus'
    'row_edit' = 'pencil'
    'save_to_database' = 'database'
    'sql_analyse' = 'lightbulb'
    'sql_cancel' = 'circle-x'
    'sql_copy' = 'copy'
    'sql_exec' = 'play'
    'sql_exec_native' = 'play'
    'sql_exec_new' = 'circle-play'
    'sql_inspector' = 'file-search'
    'sql_move' = 'move'
    'sql_multiple_results_per_tab_false' = 'panel-top'
    'sql_multiple_results_per_tab_true' = 'panels-top-left'
    'sql_plan' = 'list-tree'
    'sql_script_create' = 'file-plus'
    'sql_script_exec' = 'play'
    'sql_script_exec_new' = 'circle-play'
    'sql_script_recent' = 'history'
    'sql_table' = 'table'
    'table_export' = 'upload'
    'table_import' = 'download'
    'toggle_outline' = 'list-tree'
    'txn_auto' = 'check-check'
    'txn_log' = 'scroll-text'
    'txn_manual' = 'hand'
    'variable2' = 'variable'

    # types/* (data type icons)
    'abc' = 'case-sensitive'
    'any' = 'asterisk'
    'array' = 'brackets'
    'boolean' = 'toggle-left'
    'datetime' = 'calendar-clock'
    'document' = 'file-text'
    'lob' = 'binary'
    'number' = 'hash'
    'object' = 'braces'
    'rowid' = 'file-scan'
    'string' = 'type'
    'struct' = 'blocks'
    'sum' = 'sigma'
    'unknown' = 'circle-question-mark'
    'uuid' = 'file-scan'

    # ERD / diagram (must visually differ from Data and Properties tabs)
    'erd' = 'network'
    'erd_folder' = 'folder-tree'
    'select' = 'mouse-pointer-2'
    'layout_save' = 'bookmark'
    'arrangeall' = 'layout-grid'
    'arrangeselected' = 'layout-template'
    'layer_grid' = 'grid-3x3'

    # Root-level UI icons (non-brand, non-vendor)
    'associations' = 'arrow-left-right'
    'bookmark_folder' = 'bookmark'
    'bufferpool' = 'memory-stick'
    'classes' = 'braces'
    'clone' = 'copy-plus'
    'connections' = 'plug-zap'
    'create' = 'circle-plus'
    'custom' = 'wand-sparkles'
    'dashboard' = 'gauge'
    'dashboard_folder' = 'folder'
    'database_debug' = 'bug'
    'debug_config' = 'bug'
    'driver_manager' = 'settings'
    'excel' = 'file-spreadsheet'
    'folder_group' = 'users-round'
    'job_log' = 'scroll-text'
    'link_to_editor' = 'link'
    'manage_database' = 'database'
    'meta_key_na' = 'key-round'
    'meta_key_ok' = 'key-round'
    'meta_key_virt' = 'key'
    'meta_table_na' = 'table'
    'namespace' = 'tags'
    'nickname' = 'user-pen'
    'ovr_abstract' = 'italic'
    'ovr_final' = 'lock'
    'page_stack' = 'layers'
    'panel_aggregate' = 'calculator'
    'panel_grouping' = 'group'
    'panel_metadata' = 'info'
    'panel_references' = 'arrow-left-right'
    'panel_value' = 'square-equal'
    'parameter_db' = 'database'
    'picture' = 'image'
    'picture_save' = 'image-down'
    'progress_view' = 'loader-circle'
    'project_add' = 'folder-plus'
    'pull' = 'arrow-down-to-line'
    'push' = 'arrow-up-from-line'
    'readonly_resources' = 'lock'
    'repl_start' = 'play'
    'repl_stop' = 'square'
    'scheduled_program' = 'calendar-clock'
    'scripts' = 'file-code'
    'sql-generate' = 'wand-sparkles'
    'storage_group' = 'archive'
    'sync_connection' = 'refresh-cw'
    'task_create' = 'list-plus'
    'task_edit' = 'list-todo'
    'task_list' = 'list-todo'
    'templates_view' = 'file-text'
    'udf' = 'square-function'
    'udt' = 'braces'
    'wrapper' = 'box'
    'idp' = 'key-round'

    # file/* (file actions)
    'auto_save' = 'save'
    'load' = 'folder-open'
    'open_external' = 'external-link'
    'save_external' = 'save'
    'saveall' = 'save-all'

    # status/* (status badges)
    'error_tiny' = 'circle-alert'
    'question' = 'circle-question-mark'
    'question_small' = 'circle-question-mark'
    'warning_tiny' = 'triangle-alert'

    # buttons/*
    'target_error' = 'crosshair'
    'tunnel' = 'cable'
    'tunnel2' = 'cable'

    # formats/*
    'csv' = 'file-spreadsheet'
    'html' = 'code-xml'
    'markdown' = 'file-text'

    # eclipse/* fallbacks for standard Eclipse actions
    'new_object' = 'file-plus'
    'last_edit_location' = 'history'
    'quick_search' = 'search'

    # connection/* - generic DB connection icon (not vendor branding)
    'database_icon' = 'database'
    'database_icon_big' = 'database'
}

# Suffix strip patterns: drop these before lookup, in order.
$suffixStrips = @('_big', '_small', '_white', '_dark', '_hover', '_disabled', '_hl', '_24', '_16', '_32')

function Resolve-Mapping {
    param([string]$targetPath)

    # animations: keep as-is, they're frame sequences
    if ($targetPath -like '*/animation/*' -or $targetPath -like '*/animations/*') {
        return @{ type = 'skip'; name = 'animation-frame' }
    }
    # data row badges: leave for now (overlay icons)
    if ($targetPath -like '*/overlay/*' -or $targetPath -like '*/overlays/*') {
        return @{ type = 'skip'; name = 'overlay' }
    }

    $base = [System.IO.Path]::GetFileNameWithoutExtension($targetPath).ToLower()

    # @2x stripping (defensive - scanner should have filtered these)
    $base = $base -replace '@2x$', ''

    # Try exact match first
    $tries = New-Object System.Collections.ArrayList
    [void]$tries.Add($base)

    # Strip known suffixes iteratively
    $stripped = $base
    foreach ($s in $suffixStrips) {
        if ($stripped.EndsWith($s)) {
            $stripped = $stripped.Substring(0, $stripped.Length - $s.Length)
            [void]$tries.Add($stripped)
        }
    }

    foreach ($t in $tries) {
        if ($alias.ContainsKey($t)) {
            $cand = $alias[$t]
            # 'custom:<name>' prefix routes to a hand-drawn SVG under tools/icon-sources/custom/
            if ($cand -like 'custom:*') {
                return @{ type = 'custom'; name = $cand.Substring(7) }
            }
            if ($lucideNames.ContainsKey($cand)) {
                return @{ type = 'lucide'; name = $cand }
            }
        }
        if ($lucideNames.ContainsKey($t)) {
            return @{ type = 'lucide'; name = $t }
        }
        # try hyphen variant
        $hy = $t -replace '_', '-'
        if ($hy -ne $t -and $lucideNames.ContainsKey($hy)) {
            return @{ type = 'lucide'; name = $hy }
        }
    }

    return @{ type = 'skip'; name = 'no-match' }
}

$rows = Import-Csv $CsvPath
$auto = 0
$lucid = 0
$skipped = 0
$preserved = 0

foreach ($r in $rows) {
    # Preserve user-edited rows. An auto-curated row has notes starting with 'auto'
    # (either 'auto' for a lucide match or 'auto:no-match'/'auto:animation-frame'
    # for a skip). Anything else is treated as user input and left alone.
    $isAuto = ($r.notes -eq 'auto') -or ($r.notes -like 'auto:*')
    if ($r.source_type -and $r.source_type -ne 'TODO' -and -not $isAuto) {
        $preserved++
        continue
    }
    $m = Resolve-Mapping -targetPath $r.target_path
    if ($m.type -eq 'lucide') {
        $r.source_type = 'lucide'
        $r.source_name = $m.name
        $r.notes = 'auto'
        $lucid++
    } elseif ($m.type -eq 'custom') {
        $r.source_type = 'custom'
        $r.source_name = $m.name
        $r.notes = 'auto'
        $lucid++
    } else {
        $r.source_type = 'skip'
        $r.source_name = ''
        $r.notes = "auto:$($m.name)"
        $skipped++
    }
    $auto++
}

Write-Host ("Mapped:    {0} rows" -f $lucid)
Write-Host ("Skipped:   {0} rows (no Lucide match - file left untouched)" -f $skipped)
Write-Host ("Preserved: {0} rows (user-edited)" -f $preserved)

$rows | Export-Csv -Path $CsvPath -NoTypeInformation -Encoding UTF8
Write-Host "Updated $CsvPath"
