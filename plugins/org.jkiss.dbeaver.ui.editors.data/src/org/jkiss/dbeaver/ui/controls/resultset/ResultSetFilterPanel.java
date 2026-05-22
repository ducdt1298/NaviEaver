/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.jkiss.dbeaver.ui.controls.resultset;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.fieldassist.IContentProposal;
import org.eclipse.jface.fieldassist.IContentProposalProvider;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.*;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPAdaptable;
import org.jkiss.dbeaver.model.DBPDataKind;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.data.DBDAttributeBinding;
import org.jkiss.dbeaver.model.data.DBDAttributeConstraint;
import org.jkiss.dbeaver.model.data.DBDDataFilter;
import org.jkiss.dbeaver.model.sql.SQLUtils;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPEvaluationContext;
import org.jkiss.dbeaver.model.sql.format.SQLFormatUtils;
import org.jkiss.dbeaver.model.struct.DBSDataContainer;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.runtime.ui.UIServiceSQL;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIIcon;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.dialogs.BaseDialog;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Navicat-style filter panel.
 * <p>
 * Round 3 Phase 12 rewrite: the legacy SQL-WHERE TextViewer + history popup + content assist
 * has been replaced with an inline per-condition editor that lets users compose filters by
 * picking a column, an operator and a value — no SQL typing required.
 * <p>
 * The class keeps the package-private/public surface that {@link ResultSetViewer} expects:
 * {@link #enableFilters(boolean)}, {@link #setFilterValue(String)}, {@link #getEditControl()},
 * {@link #getFilterText()}, {@link #addFiltersHistory(String)},
 * {@link #updateActiveQueryDisplayText(String)} and {@link #getAdapter(Class)}. Most are
 * partial no-ops now (the history layer is gone), but their signatures are preserved so
 * existing call sites compile.
 */
class ResultSetFilterPanel extends Composite implements IContentProposalProvider, DBPAdaptable {

    private static final Log log = Log.getLog(ResultSetFilterPanel.class);

    // Navicat-style operator list. Order matters — DEFAULT_OPERATOR_INDEX points at "contains".
    private static final String[] OPERATORS = {
        "=",
        "!=",
        "<",
        "<=",
        ">",
        ">=",
        "contains",
        "contains (case insensitive)",
        "does not contain",
        "does not contain (case insensitive)",
        "begin with",
        "does not begin with",
        "end with",
        "does not end with",
        "is null",
        "is not null",
        "is empty",
        "is not empty",
        "is between",
        "is not between",
        "is in list",
        "is not in list",
        "[Custom]"
    };
    private static final int DEFAULT_OPERATOR_INDEX = 6; // "contains"
    private static final String[] CONNECTORS = {"and", "or"};

    // Navicat-style grouping: each row's depth (count of enclosing `(`) translates to a
    // horizontalIndent so nested conditions visually nest. 16 px ≈ one combo character —
    // generous enough to read at-a-glance, tight enough to keep the panel compact.
    private static final int INDENT_PX = 16;

    // Fixed width of the content zone (enabled + column + operator + value + connector).
    // Locking this width keeps the trailing [+] [()+] [✕] cluster at the same X across every
    // row regardless of depth or kind. Depth indent is rendered as a GridLayout.marginLeft
    // INSIDE this fixed-width box (children get squeezed slightly for deeply nested rows).
    private static final int CONTENT_WIDTH_PX = 540;

    // Default fixed height of the conditions area when the user toggles Filter on.
    // The area scrolls vertically when content exceeds this height; the user can also drag
    // the Sash at the bottom of the panel to grow / shrink it (down to the MIN below).
    private static final int DEFAULT_FILTER_HEIGHT_PX = 200;
    private static final int MIN_FILTER_HEIGHT_PX = 80;

    /**
     * A row in the condition list is one of three kinds. GROUP_OPEN / GROUP_CLOSE render
     * a `(` / `)` marker with no column/op/value widgets — they exist purely to bracket the
     * CONDITION rows between them for the WHERE-clause builder.
     */
    private enum RowKind { CONDITION, GROUP_OPEN, GROUP_CLOSE }

    @NotNull
    private final ResultSetViewer viewer;

    private final ToolItem filterToggle;
    private final ToolItem sortToggle;
    private final ToolBar headerToolbar;

    private final Composite conditionsArea;
    private final ScrolledComposite rowsScroll;
    private final Composite rowsHost;
    private final Composite footerRow;
    private final Sash resizeSash;
    private final Button applyBtn;
    private final Button moveUpBtn;
    private final Button moveDownBtn;

    private final Composite sortArea;
    private final Composite sortRowsHost;
    private final List<SortRow> sortRows = new ArrayList<>();
    private boolean sortVisible = false;
    @Nullable
    private SortRow selectedSortRow;

    private final List<ConditionRow> conditionRows = new ArrayList<>();
    private boolean conditionsVisible = false;
    @Nullable
    private ConditionRow selectedRow;
    private org.eclipse.swt.graphics.Color selectionBg;
    private org.eclipse.swt.graphics.Color defaultBg;
    private org.eclipse.swt.graphics.Color parenColor;

    private void selectRow(@NotNull ConditionRow row) {
        if (selectedRow == row) {
            return;
        }
        if (selectedRow != null && !selectedRow.rowComposite.isDisposed()) {
            selectedRow.applyBackground(defaultBg);
        }
        selectedRow = row;
        selectedRow.applyBackground(selectionBg);
    }

    /**
     * Legacy field name kept to satisfy {@code rsv.getFiltersPanel().filtersText} references from
     * other classes in the package — we expose the inline "selected condition value" widget as the
     * legacy edit control. Never null after construction.
     */
    @NotNull
    final Control filtersText;

    ResultSetFilterPanel(@NotNull ResultSetViewer rsv, @NotNull Composite parent, boolean compactMode) {
        super(parent, SWT.NONE);
        this.viewer = rsv;

        // Round 3 audit: tight margins — Navicat-style compact panel.
        GridLayout layout = new GridLayout(1, false);
        layout.marginHeight = 1;
        layout.marginWidth = 2;
        layout.verticalSpacing = 1;
        setLayout(layout);

        // Round 3 audit v2: header now hosts just ONE prominent Filter toggle icon — the
        // breadcrumb (table name) is shown elsewhere by the entity editor, and clear / refresh
        // are reachable from the bottom toolbar and the row-level [✕] / Reset buttons.
        // SWT.RIGHT on the ToolBar so the "Filter" caption renders to the right of the icon
        // rather than wrapping underneath it.
        headerToolbar = new ToolBar(this, SWT.FLAT | SWT.HORIZONTAL | SWT.RIGHT);
        headerToolbar.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));
        filterToggle = new ToolItem(headerToolbar, SWT.CHECK);
        filterToggle.setImage(DBeaverIcons.getImage(UIIcon.FILTER));
        filterToggle.setText("Filter");
        filterToggle.setToolTipText("Show / hide the filter conditions");
        filterToggle.addSelectionListener(SelectionListener.widgetSelectedAdapter(
            e -> setConditionsVisible(filterToggle.getSelection())));

        sortToggle = new ToolItem(headerToolbar, SWT.CHECK);
        sortToggle.setImage(DBeaverIcons.getImage(UIIcon.SORT));
        sortToggle.setText("Sort");
        sortToggle.setToolTipText("Show / hide the sort conditions");
        sortToggle.addSelectionListener(SelectionListener.widgetSelectedAdapter(
            e -> setSortVisible(sortToggle.getSelection())));

        // Conditions area — hidden by default. Toggling the Filter button shows it with a
        // fixed initial height (the user can drag the Sash at the bottom to resize).
        conditionsArea = new Composite(this, SWT.NONE);
        GridData condGd = new GridData(SWT.FILL, SWT.FILL, true, true);
        condGd.exclude = true;
        condGd.heightHint = DEFAULT_FILTER_HEIGHT_PX;
        conditionsArea.setLayoutData(condGd);
        conditionsArea.setVisible(false);
        GridLayout condLayout = new GridLayout(1, false);
        condLayout.marginHeight = 2;
        condLayout.marginWidth = 2;
        condLayout.verticalSpacing = 2;
        conditionsArea.setLayout(condLayout);

        // Wrap rows in a ScrolledComposite — vertical scroll when many rows, horizontal scroll
        // when deeply nested groups push content beyond the viewport. White background for the
        // scrollable panel (matches the DDL preview / Navicat look-and-feel).
        org.eclipse.swt.graphics.Color white = getDisplay().getSystemColor(SWT.COLOR_WHITE);
        rowsScroll = new ScrolledComposite(conditionsArea, SWT.H_SCROLL | SWT.V_SCROLL);
        rowsScroll.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        rowsScroll.setExpandHorizontal(true);
        rowsScroll.setExpandVertical(true);
        rowsScroll.setBackground(white);

        rowsHost = new Composite(rowsScroll, SWT.NONE);
        rowsHost.setBackgroundMode(SWT.INHERIT_DEFAULT);
        rowsHost.setBackground(white);
        // One column — each condition/marker row is hosted as a single Composite child
        // whose horizontalIndent encodes its group depth.
        GridLayout rowsLayout = new GridLayout(1, false);
        rowsLayout.marginHeight = 0;
        rowsLayout.marginWidth = 0;
        rowsLayout.verticalSpacing = 1;
        rowsLayout.horizontalSpacing = 0;
        rowsHost.setLayout(rowsLayout);
        rowsScroll.setContent(rowsHost);

        // Footer — left-aligned cluster: [↑] [↓] [✓ Apply]
        // Reset has been removed: the per-row ✕ button + the "is null/not null" operators
        // cover the same use case, so a dedicated Reset just adds visual noise.
        footerRow = new Composite(conditionsArea, SWT.NONE);
        footerRow.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        GridLayout footerLayout = new GridLayout(4, false);
        footerLayout.marginWidth = 0;
        footerLayout.marginHeight = 0;
        footerLayout.horizontalSpacing = 4;
        footerLayout.verticalSpacing = 0;
        footerLayout.marginTop = 2;
        footerRow.setLayout(footerLayout);

        GridData mvUpGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
        mvUpGd.widthHint = 22;
        mvUpGd.heightHint = 22;
        moveUpBtn = new Button(footerRow, SWT.PUSH);
        moveUpBtn.setImage(DBeaverIcons.getImage(UIIcon.ARROW_UP));
        moveUpBtn.setLayoutData(mvUpGd);
        moveUpBtn.setToolTipText("Move the focused condition up");
        moveUpBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> moveSelected(-1)));

        GridData mvDownGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
        mvDownGd.widthHint = 22;
        mvDownGd.heightHint = 22;
        moveDownBtn = new Button(footerRow, SWT.PUSH);
        moveDownBtn.setImage(DBeaverIcons.getImage(UIIcon.ARROW_DOWN));
        moveDownBtn.setLayoutData(mvDownGd);
        moveDownBtn.setToolTipText("Move the focused condition down");
        moveDownBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> moveSelected(1)));

        // Apply — icon + text, primary action.
        applyBtn = new Button(footerRow, SWT.PUSH);
        applyBtn.setImage(DBeaverIcons.getImage(UIIcon.OK_MARK));
        applyBtn.setText("Apply");
        applyBtn.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false));
        applyBtn.setToolTipText("Apply all enabled conditions to the result set");
        applyBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> applyConditions()));

        // SQL preview — opens a read-only dialog with the generated WHERE clause.
        Button showSqlBtn = new Button(footerRow, SWT.PUSH);
        showSqlBtn.setImage(DBeaverIcons.getImage(UIIcon.SQL_PREVIEW));
        showSqlBtn.setText("SQL");
        showSqlBtn.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false));
        showSqlBtn.setToolTipText("Show the generated WHERE clause SQL");
        showSqlBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> showFilterSqlDialog()));


        // Highlight color for the focused condition row. Matches the #e6f0f7 Tree/Table
        // selection accent set in e4-dbeaver_prefstyle.css so the row blends with the rest
        // of the Navicat-toned workbench instead of using the system tooltip yellow.
        selectionBg = new org.eclipse.swt.graphics.Color(getDisplay(), new org.eclipse.swt.graphics.RGB(230, 240, 247));
        parenColor = new org.eclipse.swt.graphics.Color(getDisplay(), new org.eclipse.swt.graphics.RGB(44, 127, 184));
        addDisposeListener(e -> {
            if (selectionBg != null && !selectionBg.isDisposed()) {
                selectionBg.dispose();
            }
            if (parenColor != null && !parenColor.isDisposed()) {
                parenColor.dispose();
            }
        });
        defaultBg = null; // null = inherit container background

        // ----- Sort area (mirrors the filter area, hidden by default) ------------------------
        sortArea = new Composite(this, SWT.NONE);
        GridData sortGd = new GridData(GridData.FILL_HORIZONTAL);
        sortGd.exclude = true;
        sortArea.setLayoutData(sortGd);
        sortArea.setVisible(false);
        GridLayout sortLayout = new GridLayout(1, false);
        sortLayout.marginHeight = 2;
        sortLayout.marginWidth = 2;
        sortLayout.verticalSpacing = 2;
        sortArea.setLayout(sortLayout);

        sortRowsHost = new Composite(sortArea, SWT.NONE);
        sortRowsHost.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        GridLayout sortRowsLayout = new GridLayout(5, false);
        sortRowsLayout.marginHeight = 0;
        sortRowsLayout.marginWidth = 0;
        sortRowsLayout.verticalSpacing = 1;
        sortRowsLayout.horizontalSpacing = 2;
        sortRowsHost.setLayout(sortRowsLayout);

        // Sort footer — single Apply button (icon + text). Move up/down is implicit via the
        // per-row position, and Reset is replaced by the per-row ✕ + the Sort toggle.
        Composite sortFooter = new Composite(sortArea, SWT.NONE);
        sortFooter.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        GridLayout sortFooterLayout = new GridLayout(3, false);
        sortFooterLayout.marginWidth = 0;
        sortFooterLayout.marginHeight = 0;
        sortFooterLayout.horizontalSpacing = 4;
        sortFooterLayout.verticalSpacing = 0;
        sortFooterLayout.marginTop = 2;
        sortFooter.setLayout(sortFooterLayout);

        GridData sortUpGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
        sortUpGd.widthHint = 22;
        sortUpGd.heightHint = 22;
        Button sortMoveUpBtn = new Button(sortFooter, SWT.PUSH);
        sortMoveUpBtn.setImage(DBeaverIcons.getImage(UIIcon.ARROW_UP));
        sortMoveUpBtn.setLayoutData(sortUpGd);
        sortMoveUpBtn.setToolTipText("Move the focused sort column up");
        sortMoveUpBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> moveSortSelected(-1)));

        GridData sortDownGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
        sortDownGd.widthHint = 22;
        sortDownGd.heightHint = 22;
        Button sortMoveDownBtn = new Button(sortFooter, SWT.PUSH);
        sortMoveDownBtn.setImage(DBeaverIcons.getImage(UIIcon.ARROW_DOWN));
        sortMoveDownBtn.setLayoutData(sortDownGd);
        sortMoveDownBtn.setToolTipText("Move the focused sort column down");
        sortMoveDownBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> moveSortSelected(1)));

        Button sortApplyBtn = new Button(sortFooter, SWT.PUSH);
        sortApplyBtn.setImage(DBeaverIcons.getImage(UIIcon.OK_MARK));
        sortApplyBtn.setText("Apply");
        sortApplyBtn.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false));
        sortApplyBtn.setToolTipText("Apply the sort columns to the result set");
        sortApplyBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> applySort()));

        // Drag-resize handle at the bottom of the panel — user can shrink/grow the filter area.
        // Hidden by default (same as conditionsArea); toggled together with the filter visibility.
        resizeSash = new Sash(this, SWT.HORIZONTAL);
        GridData sashGd = new GridData(SWT.FILL, SWT.TOP, true, false);
        sashGd.heightHint = 5;
        sashGd.exclude = true;
        resizeSash.setLayoutData(sashGd);
        resizeSash.setVisible(false);
        resizeSash.setCursor(getDisplay().getSystemCursor(SWT.CURSOR_SIZENS));
        resizeSash.addListener(SWT.Selection, e -> {
            int delta = e.y - resizeSash.getBounds().y;
            if (delta == 0) {
                return;
            }
            GridData cg = (GridData) conditionsArea.getLayoutData();
            int newHeight = cg.heightHint + delta;
            if (newHeight < MIN_FILTER_HEIGHT_PX) {
                newHeight = MIN_FILTER_HEIGHT_PX;
            }
            if (newHeight != cg.heightHint) {
                cg.heightHint = newHeight;
                layout(true, true);
                if (getParent() != null) {
                    getParent().layout(true, true);
                }
            }
        });

        // Always have at least one row so the user has somewhere to type.
        addConditionRow(null);
        addSortRow(null);

        // Legacy edit-control alias — exposed via getEditControl/filtersText for other code paths.
        // ToolItem is not a Control so we use the parent ToolBar instead.
        filtersText = headerToolbar;
    }

    private void setConditionsVisible(boolean visible) {
        conditionsVisible = visible;
        ((GridData) conditionsArea.getLayoutData()).exclude = !visible;
        conditionsArea.setVisible(visible);
        filterToggle.setSelection(visible);
        updateSashVisibility();
        getParent().getParent().layout(true, true);
    }

    private void updateSashVisibility() {
        boolean show = conditionsVisible || sortVisible;
        GridData sashGd = (GridData) resizeSash.getLayoutData();
        if (sashGd.exclude == show) {
            sashGd.exclude = !show;
            resizeSash.setVisible(show);
        }
    }

    private void moveSelected(int delta) {
        if (selectedRow == null) {
            return;
        }
        int idx = conditionRows.indexOf(selectedRow);
        int newIdx = idx + delta;
        if (idx < 0 || newIdx < 0 || newIdx >= conditionRows.size()) {
            return;
        }
        ConditionRow moving = selectedRow;
        conditionRows.remove(idx);
        conditionRows.add(newIdx, moving);
        restackRows();
        rebuildRowsLayout();
    }

    /**
     * Re-stack the per-row composites in {@link #rowsHost} so their visual order matches
     * {@link #conditionRows} list order. Moving each row to the bottom in list order is the
     * simplest way to re-stack without disposing & re-creating widgets.
     */
    private void restackRows() {
        for (ConditionRow r : conditionRows) {
            r.rowComposite.moveBelow(null);
        }
    }

    private void addConditionRow(@Nullable ConditionRow after) {
        insertRow(after, RowKind.CONDITION);
    }

    private ConditionRow insertRow(@Nullable ConditionRow after, @NotNull RowKind kind) {
        ConditionRow row = new ConditionRow(rowsHost, kind);
        int insertIndex = after == null ? conditionRows.size() : conditionRows.indexOf(after) + 1;
        conditionRows.add(insertIndex, row);
        // `new Composite(rowsHost)` appends physically at the end — restack so visual order
        // matches list order, otherwise a row inserted into the middle of a group renders below `)`.
        restackRows();
        rebuildRowsLayout();
        return row;
    }

    /**
     * Wrap a single CONDITION row in a new `( … )` group. Inserts a GROUP_OPEN immediately
     * before the row and a GROUP_CLOSE immediately after. Depth is recalculated as a side
     * effect of {@link #rebuildRowsLayout}.
     */
    private void wrapInGroup(@NotNull ConditionRow target) {
        if (target.kind != RowKind.CONDITION) {
            return;
        }
        int idx = conditionRows.indexOf(target);
        if (idx < 0) {
            return;
        }
        ConditionRow open = new ConditionRow(rowsHost, RowKind.GROUP_OPEN);
        ConditionRow close = new ConditionRow(rowsHost, RowKind.GROUP_CLOSE);
        open.pairedClose = close;
        close.pairedOpen = open;
        conditionRows.add(idx, open);
        conditionRows.add(idx + 2, close); // target shifted to idx+1 after open insertion
        restackRows();
        rebuildRowsLayout();
    }

    private void removeConditionRow(@NotNull ConditionRow row) {
        if (selectedRow == row) {
            // Stale-reference guard — without this, the next selectRow() call would
            // hit applyBackground on the disposed row's widgets and NPE.
            selectedRow = null;
        }
        switch (row.kind) {
            case CONDITION: {
                int remainingConditions = countConditions() - 1;
                if (remainingConditions <= 0) {
                    // Keep at least one CONDITION row visible; just blank instead of removing.
                    row.reset();
                    return;
                }
                conditionRows.remove(row);
                row.dispose();
                break;
            }
            case GROUP_OPEN: {
                ConditionRow close = row.pairedClose;
                conditionRows.remove(row);
                row.dispose();
                if (close != null) {
                    conditionRows.remove(close);
                    close.dispose();
                }
                break;
            }
            case GROUP_CLOSE: {
                ConditionRow open = row.pairedOpen;
                conditionRows.remove(row);
                row.dispose();
                if (open != null) {
                    conditionRows.remove(open);
                    open.dispose();
                }
                break;
            }
        }
        rebuildRowsLayout();
    }

    private int countConditions() {
        int n = 0;
        for (ConditionRow r : conditionRows) {
            if (r.kind == RowKind.CONDITION) n++;
        }
        return n;
    }

    /**
     * Recalculate per-row depth (from group nesting), apply indent, and update which
     * widgets are visible per row (add/group buttons on the last CONDITION, connectors
     * elided next to parens, etc.).
     */
    private void rebuildRowsLayout() {
        int n = conditionRows.size();
        // 1. Depth recalculation: scan once, track open-paren count. Indent applies INSIDE
        //    contentComposite (via the GridLayout.marginLeft), keeping the trailing button
        //    cluster pinned at a constant X across every row.
        int depth = 0;
        for (ConditionRow row : conditionRows) {
            switch (row.kind) {
                case GROUP_OPEN:
                    row.depth = depth;
                    depth++;
                    break;
                case GROUP_CLOSE:
                    depth = Math.max(0, depth - 1);
                    row.depth = depth;
                    break;
                case CONDITION:
                    row.depth = depth;
                    break;
            }
            GridLayout layout = (GridLayout) row.contentComposite.getLayout();
            layout.marginLeft = row.depth * INDENT_PX;
        }
        // 2. Visibility — connector elision + remove-button gating.
        boolean canRemove = countConditions() > 1 || hasAnyGroupMarker();
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            boolean isLast = (i == n - 1);
            boolean nextIsClose = (i + 1 < n && conditionRows.get(i + 1).kind == RowKind.GROUP_CLOSE);
            row.updateRoleVisibility(isLast, nextIsClose, canRemove);
        }
        rowsHost.layout(true, true);
        // 3. Update the ScrolledComposite minSize so scrollbars appear when content overflows.
        //    The viewport height is fixed by conditionsArea.heightHint (resizable via the Sash);
        //    rowsScroll fills that vertically and scrolls when rows pile up beyond.
        Point pref = rowsHost.computeSize(SWT.DEFAULT, SWT.DEFAULT);
        rowsScroll.setMinSize(pref);
        getParent().getParent().layout(true, true);
    }

    private boolean hasAnyGroupMarker() {
        for (ConditionRow r : conditionRows) {
            if (r.kind != RowKind.CONDITION) return true;
        }
        return false;
    }

    private void showFilterSqlDialog() {
        new FilterSqlPreviewDialog(getShell()).open();
    }

    /**
     * Build the full SELECT preview that mirrors what the data filter would run.
     * Falls back to "&lt;table&gt;" when the container has no name, and to the bare WHERE clause
     * when there's no data source to format against.
     */
    @NotNull
    private String buildFullPreviewSQL() {
        String where = buildWhereClause();
        DBSDataContainer container = viewer.getDataContainer();
        DBPDataSource ds = viewer.getDataSource();
        String tableName = container != null
            ? DBUtils.getObjectFullName(container, DBPEvaluationContext.DML)
            : "<table>";
        StringBuilder raw = new StringBuilder("SELECT *\nFROM ").append(tableName);
        if (!CommonUtils.isEmpty(where)) {
            raw.append("\nWHERE ").append(where);
        }
        if (ds != null) {
            try {
                return SQLFormatUtils.formatSQL(ds, raw.toString());
            } catch (Throwable e) {
                log.debug("Could not format preview SQL", e);
            }
        }
        return raw.toString();
    }

    /**
     * Build a WHERE clause from the enabled rows and push it onto the viewer's data filter.
     * Uses {@code DBDDataFilter.setWhere(raw)} so we don't have to map every Navicat operator
     * back onto a {@code DBDAttributeConstraint} individually.
     */
    private void applyConditions() {
        if (!viewer.supportsDataFilter()) {
            return;
        }
        String where = buildWhereClause();
        DBDDataFilter newFilter = new DBDDataFilter(viewer.getModel().getDataFilter());
        // Clear per-attribute criteria so the raw WHERE we just built is the only filter.
        newFilter.getConstraints().forEach(c -> c.setCriteria(null));
        newFilter.setWhere(CommonUtils.isEmpty(where) ? null : where);
        viewer.setDataFilter(newFilter, true);
    }

    @NotNull
    private String buildWhereClause() {
        DBPDataSource dataSource = viewer.getDataSource();
        int n = conditionRows.size();
        // Pre-pass 1: pair GROUP_OPEN with GROUP_CLOSE so we can later check group activity.
        int[] pair = new int[n];
        Arrays.fill(pair, -1);
        Deque<Integer> stack = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            if (row.kind == RowKind.GROUP_OPEN) {
                stack.push(i);
            } else if (row.kind == RowKind.GROUP_CLOSE && !stack.isEmpty()) {
                int o = stack.pop();
                pair[o] = i;
                pair[i] = o;
            }
        }
        // Pre-pass 2: compute fragment + activity for each CONDITION row.
        boolean[] conditionActive = new boolean[n];
        String[] fragments = new String[n];
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            if (row.kind != RowKind.CONDITION) continue;
            if (row.enabled == null || !row.enabled.getSelection() || row.selectedAttr() == null) continue;
            String frag = row.buildFragment(dataSource);
            if (CommonUtils.isEmpty(frag)) continue;
            conditionActive[i] = true;
            fragments[i] = frag;
        }
        // Pre-pass 3: a group is "active" iff it contains at least one active CONDITION
        // anywhere between its OPEN and CLOSE (including nested groups). Empty groups are
        // skipped — without this we'd emit "()" with dangling AND/OR around them.
        boolean[] markerActive = new boolean[n];
        for (int o = 0; o < n; o++) {
            if (conditionRows.get(o).kind != RowKind.GROUP_OPEN) continue;
            int c = pair[o];
            if (c < 0) continue; // unpaired — shouldn't happen but defensive
            for (int i = o + 1; i < c; i++) {
                if (conditionActive[i]) {
                    markerActive[o] = true;
                    markerActive[c] = true;
                    break;
                }
            }
        }
        // Emit. justOpened lets us elide the connector immediately after `(`.
        StringBuilder sb = new StringBuilder();
        String pendingConnector = null;
        boolean justOpened = false;
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            switch (row.kind) {
                case GROUP_OPEN:
                    if (!markerActive[i]) continue;
                    if (pendingConnector != null && !justOpened) {
                        sb.append(' ').append(pendingConnector).append(' ');
                    }
                    sb.append('(');
                    pendingConnector = null;
                    justOpened = true;
                    break;
                case GROUP_CLOSE:
                    if (!markerActive[i]) continue;
                    sb.append(')');
                    pendingConnector = row.connector == null ? null : row.connector.getText();
                    justOpened = false;
                    break;
                case CONDITION:
                    if (!conditionActive[i]) continue;
                    if (pendingConnector != null && !justOpened) {
                        sb.append(' ').append(pendingConnector).append(' ');
                    }
                    sb.append(fragments[i]);
                    pendingConnector = row.connector.getText();
                    justOpened = false;
                    break;
            }
        }
        return sb.toString();
    }

    @NotNull
    private List<DBDAttributeBinding> getVisibleAttributes() {
        return viewer.getModel().getVisibleAttributes();
    }

    // ----- Public/package surface kept for ResultSetViewer call sites ----------------------

    void enableFilters(boolean enable) {
        if (isDisposed()) {
            return;
        }
        boolean canFilter = enable && viewer.supportsDataFilter();
        filterToggle.setEnabled(canFilter);
        applyBtn.setEnabled(canFilter);
        moveUpBtn.setEnabled(canFilter);
        moveDownBtn.setEnabled(canFilter);
        // Refresh the column dropdowns in case the model changed underneath us.
        // No-op for GROUP_OPEN / GROUP_CLOSE marker rows — their refreshColumns guards on null.
        for (ConditionRow row : conditionRows) {
            row.refreshColumns();
        }
    }

    void setFilterValue(@NotNull String whereCondition) {
        // No-op: the new panel builds WHERE from the inline rows, not from an external string.
    }

    void addFiltersHistory(@NotNull String whereCondition) {
        // No-op: history is no longer surfaced in the UI.
    }

    @NotNull
    Control getEditControl() {
        return headerToolbar;
    }

    @NotNull
    public String getFilterText() {
        return buildWhereClause();
    }

    public void updateActiveQueryDisplayText(@NotNull String displayName) {
        // No-op: the breadcrumb label was removed in the audit-3 slim pass.
    }

    @Override
    public IContentProposal[] getProposals(String contents, int position) {
        // No SQL editing anymore — no content assist.
        return new IContentProposal[0];
    }

    @Override
    public <T> T getAdapter(@NotNull Class<T> adapter) {
        return null;
    }

    // ----- Inner class --------------------------------------------------------------------

    /**
     * A row in the condition list. Three kinds exist:
     * <ul>
     *   <li>{@link RowKind#CONDITION} — full editor (enable, column, operator, value, connector, +, (), ✕)</li>
     *   <li>{@link RowKind#GROUP_OPEN} — opens a `( …` group; renders `(` label + connector + ✕</li>
     *   <li>{@link RowKind#GROUP_CLOSE} — closes the group; renders `)` label + connector + ✕</li>
     * </ul>
     * Each row owns a single {@link #rowComposite} so {@link #rebuildRowsLayout} can drive
     * indentation via {@code horizontalIndent}.
     */
    private class ConditionRow {

        final RowKind kind;
        int depth = 0;
        @Nullable
        ConditionRow pairedClose;   // GROUP_OPEN → its GROUP_CLOSE
        @Nullable
        ConditionRow pairedOpen;    // GROUP_CLOSE → its GROUP_OPEN

        final Composite rowComposite;
        // Content (left zone): all editor widgets. Indented per group depth.
        final Composite contentComposite;
        // Trailing (right zone): the 3 row buttons. Right-anchored so columns align across rows.
        final Composite trailingComposite;

        // CONDITION-only widgets — null on marker rows.
        @Nullable private final Button enabled;
        @Nullable private final Combo column;
        @Nullable private final Combo operator;
        @Nullable private final Text value;

        // Marker-only widget — null on CONDITION rows.
        @Nullable private final Label parenLabel;

        // Connector exists on CONDITION + GROUP_CLOSE (the close row owns the connector that
        // joins the whole group to whatever follows it). GROUP_OPEN has none.
        @Nullable private final Combo connector;

        // Trailing buttons — always created on every kind so cells line up; visibility toggled
        // by {@link #updateRoleVisibility}.
        private final Button addBtn;
        private final Button groupBtn;
        private final Button removeBtn;

        ConditionRow(@NotNull Composite parent, @NotNull RowKind kind) {
            this.kind = kind;
            rowComposite = new Composite(parent, SWT.NONE);
            rowComposite.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
            // 2-zone layout: content (grabs space, indent applied here) + trailing buttons (anchored right).
            GridLayout rowLayout = new GridLayout(2, false);
            rowLayout.marginHeight = 0;
            rowLayout.marginWidth = 0;
            rowLayout.horizontalSpacing = 4;
            rowLayout.verticalSpacing = 0;
            rowComposite.setLayout(rowLayout);

            // --- LEFT ZONE: content composite ---
            // Fixed widthHint (no grab) so the trailing button cluster sits at a constant X
            // across every row, rather than being shoved against the panel's right edge.
            // Per-row depth indent is applied via contentComposite's INTERNAL GridLayout.marginLeft
            // (in rebuildRowsLayout) — that shifts content inside the fixed-width box without
            // changing the box's outer width.
            contentComposite = new Composite(rowComposite, SWT.NONE);
            GridData contentGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
            contentGd.widthHint = CONTENT_WIDTH_PX;
            contentComposite.setLayoutData(contentGd);
            GridLayout contentLayout;
            switch (kind) {
                case CONDITION:    contentLayout = new GridLayout(5, false); break;
                case GROUP_OPEN:   contentLayout = new GridLayout(1, false); break;
                case GROUP_CLOSE:  contentLayout = new GridLayout(2, false); break;
                default:           throw new IllegalStateException("unknown kind: " + kind);
            }
            contentLayout.marginHeight = 0;
            contentLayout.marginWidth = 0;
            contentLayout.horizontalSpacing = 2;
            contentLayout.verticalSpacing = 0;
            contentComposite.setLayout(contentLayout);

            if (kind == RowKind.CONDITION) {
                enabled = new Button(contentComposite, SWT.CHECK);
                enabled.setSelection(true);
                enabled.setLayoutData(new GridData(GridData.VERTICAL_ALIGN_CENTER));

                column = new Combo(contentComposite, SWT.READ_ONLY | SWT.DROP_DOWN);
                GridData columnGd = new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING);
                columnGd.widthHint = 120;
                column.setLayoutData(columnGd);
                refreshColumns();

                operator = new Combo(contentComposite, SWT.READ_ONLY | SWT.DROP_DOWN);
                for (String op : OPERATORS) {
                    operator.add(op);
                }
                operator.select(DEFAULT_OPERATOR_INDEX);
                GridData operatorGd = new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING);
                operatorGd.widthHint = 140;
                operator.setLayoutData(operatorGd);
                operator.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> updateValueEnablement()));

                value = new Text(contentComposite, SWT.BORDER);
                value.setMessage("<?>");
                GridData valueGd = new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING);
                valueGd.widthHint = 180;
                value.setLayoutData(valueGd);

                parenLabel = null;
            } else {
                enabled = null;
                column = null;
                operator = null;
                value = null;

                // `(` / `)` rendered as a bold colored Label.
                parenLabel = new Label(contentComposite, SWT.NONE);
                parenLabel.setText(kind == RowKind.GROUP_OPEN ? "(" : ")");
                org.eclipse.swt.graphics.FontData[] fd = parenLabel.getFont().getFontData();
                for (org.eclipse.swt.graphics.FontData f : fd) {
                    f.setHeight(f.getHeight() + 3);
                    f.setStyle(SWT.BOLD);
                }
                final org.eclipse.swt.graphics.Font bigFont = new org.eclipse.swt.graphics.Font(parenLabel.getDisplay(), fd);
                parenLabel.setFont(bigFont);
                parenLabel.addDisposeListener(e -> bigFont.dispose());
                parenLabel.setForeground(parenColor);
                GridData parenGd = new GridData(SWT.BEGINNING, SWT.CENTER, false, false);
                parenGd.widthHint = 14;
                parenLabel.setLayoutData(parenGd);
            }

            // Connector: CONDITION + GROUP_CLOSE only. GROUP_OPEN has no connector.
            if (kind == RowKind.GROUP_OPEN) {
                connector = null;
            } else {
                connector = new Combo(contentComposite, SWT.READ_ONLY | SWT.DROP_DOWN);
                for (String c : CONNECTORS) {
                    connector.add(c);
                }
                connector.select(0);
                GridData connectorGd = new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING);
                connectorGd.widthHint = 60;
                connector.setLayoutData(connectorGd);
            }

            // --- RIGHT ZONE: trailing buttons (always 3 cells, visibility toggled per kind) ---
            // No grab / no END alignment — sits immediately to the right of contentComposite,
            // whose fixed width pins this cluster at the same X across every row.
            trailingComposite = new Composite(rowComposite, SWT.NONE);
            trailingComposite.setLayoutData(new GridData(SWT.LEFT, SWT.CENTER, false, false));
            GridLayout trailingLayout = new GridLayout(3, false);
            trailingLayout.marginHeight = 0;
            trailingLayout.marginWidth = 0;
            trailingLayout.horizontalSpacing = 2;
            trailingLayout.verticalSpacing = 0;
            trailingComposite.setLayout(trailingLayout);

            GridData addGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
            addGd.widthHint = 22;
            addGd.heightHint = 22;
            addBtn = new Button(trailingComposite, SWT.PUSH);
            addBtn.setImage(DBeaverIcons.getImage(UIIcon.ADD));
            addBtn.setLayoutData(addGd);
            addBtn.setToolTipText(kind == RowKind.GROUP_CLOSE
                ? "Add a condition after this group"
                : "Add another condition");
            addBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> addConditionRow(this)));

            GridData groupGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
            groupGd.widthHint = 22;
            groupGd.heightHint = 22;
            groupBtn = new Button(trailingComposite, SWT.PUSH);
            groupBtn.setImage(DBeaverIcons.getImage(UIIcon.GROUP_ADD));
            groupBtn.setLayoutData(groupGd);
            groupBtn.setToolTipText("Wrap this condition in a new (…) group");
            groupBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> wrapInGroup(this)));

            GridData removeGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
            removeGd.widthHint = 22;
            removeGd.heightHint = 22;
            removeBtn = new Button(trailingComposite, SWT.PUSH);
            removeBtn.setImage(DBeaverIcons.getImage(UIIcon.CLOSE));
            removeBtn.setLayoutData(removeGd);
            removeBtn.setToolTipText(kind == RowKind.CONDITION ? "Remove this condition" : "Remove this (…) group");
            removeBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> removeConditionRow(this)));

            if (kind == RowKind.CONDITION) {
                // Track which row is "selected" for the footer ↑/↓ buttons. Markers are not
                // selectable — they have no listeners — so the focus highlight only lands on
                // editable rows.
                org.eclipse.swt.widgets.Listener selectMe = e -> selectRow(this);
                enabled.addListener(SWT.Selection, selectMe);
                column.addListener(SWT.Selection, selectMe);
                column.addListener(SWT.FocusIn, selectMe);
                operator.addListener(SWT.Selection, selectMe);
                operator.addListener(SWT.FocusIn, selectMe);
                value.addListener(SWT.FocusIn, selectMe);
                connector.addListener(SWT.Selection, selectMe);
                connector.addListener(SWT.FocusIn, selectMe);
            }
        }

        void applyBackground(@Nullable org.eclipse.swt.graphics.Color bg) {
            // Combos render best with their default background, so highlight only the editable
            // checkbox + value text; the selection still reads as a horizontal band.
            if (enabled != null && !enabled.isDisposed()) enabled.setBackground(bg);
            if (value != null && !value.isDisposed()) value.setBackground(bg);
        }

        private void updateValueEnablement() {
            if (operator == null || value == null) return;
            String op = operator.getText();
            boolean needsValue = !op.equals("is null")
                && !op.equals("is not null")
                && !op.equals("is empty")
                && !op.equals("is not empty");
            value.setEnabled(needsValue);
            if (!needsValue) {
                value.setText("");
            }
            // Provide a hint about expected input format for the multi-value operators.
            if (op.equals("is between") || op.equals("is not between")) {
                value.setMessage("low,high");
            } else if (op.equals("is in list") || op.equals("is not in list")) {
                value.setMessage("v1,v2,v3");
            } else if (op.equals("[Custom]")) {
                value.setMessage("raw SQL after column name, e.g. >= NOW()");
            } else {
                value.setMessage("<?>");
            }
        }

        void refreshColumns() {
            if (column == null) return;
            String previous = column.getText();
            column.removeAll();
            for (DBDAttributeBinding attr : getVisibleAttributes()) {
                column.add(attr.getName());
            }
            if (column.getItemCount() == 0) {
                column.add("");
            }
            int idx = column.indexOf(previous);
            column.select(idx >= 0 ? idx : 0);
        }

        @Nullable
        DBDAttributeBinding selectedAttr() {
            if (column == null) return null;
            int idx = column.getSelectionIndex();
            List<DBDAttributeBinding> attrs = getVisibleAttributes();
            return idx >= 0 && idx < attrs.size() ? attrs.get(idx) : null;
        }

        @NotNull
        String buildFragment(@Nullable DBPDataSource dataSource) {
            if (kind != RowKind.CONDITION || operator == null || value == null) {
                return "";
            }
            DBDAttributeBinding attr = selectedAttr();
            if (attr == null) {
                return "";
            }
            String columnName = dataSource == null
                ? attr.getName()
                : DBUtils.getQuotedIdentifier(dataSource, attr.getName());
            String op = operator.getText();
            String rawValue = value.getText();
            // Zero-arg operators
            switch (op) {
                case "is null":
                    return columnName + " IS NULL";
                case "is not null":
                    return columnName + " IS NOT NULL";
                case "is empty":
                    return "(" + columnName + " = '' OR " + columnName + " IS NULL)";
                case "is not empty":
                    return "(" + columnName + " <> '' AND " + columnName + " IS NOT NULL)";
            }
            if (CommonUtils.isEmpty(rawValue)) {
                return "";
            }
            switch (op) {
                case "=":
                    return columnName + " = " + quoteValue(rawValue, attr, dataSource);
                case "!=":
                    return columnName + " <> " + quoteValue(rawValue, attr, dataSource);
                case ">":
                    return columnName + " > " + quoteValue(rawValue, attr, dataSource);
                case ">=":
                    return columnName + " >= " + quoteValue(rawValue, attr, dataSource);
                case "<":
                    return columnName + " < " + quoteValue(rawValue, attr, dataSource);
                case "<=":
                    return columnName + " <= " + quoteValue(rawValue, attr, dataSource);
                case "contains":
                    return columnName + " LIKE " + quoteLiteral(dataSource, "%" + rawValue + "%");
                case "contains (case insensitive)":
                    return "LOWER(" + columnName + ") LIKE LOWER(" + quoteLiteral(dataSource, "%" + rawValue + "%") + ")";
                case "does not contain":
                    return columnName + " NOT LIKE " + quoteLiteral(dataSource, "%" + rawValue + "%");
                case "does not contain (case insensitive)":
                    return "LOWER(" + columnName + ") NOT LIKE LOWER(" + quoteLiteral(dataSource, "%" + rawValue + "%") + ")";
                case "begin with":
                    return columnName + " LIKE " + quoteLiteral(dataSource, rawValue + "%");
                case "does not begin with":
                    return columnName + " NOT LIKE " + quoteLiteral(dataSource, rawValue + "%");
                case "end with":
                    return columnName + " LIKE " + quoteLiteral(dataSource, "%" + rawValue);
                case "does not end with":
                    return columnName + " NOT LIKE " + quoteLiteral(dataSource, "%" + rawValue);
                case "is between":
                    return betweenClause(columnName, attr, dataSource, rawValue, false);
                case "is not between":
                    return betweenClause(columnName, attr, dataSource, rawValue, true);
                case "is in list":
                    return inListClause(columnName, attr, dataSource, rawValue, false);
                case "is not in list":
                    return inListClause(columnName, attr, dataSource, rawValue, true);
                case "[Custom]":
                    // Raw fragment appended after the column name, e.g. ">= NOW()" → "col >= NOW()".
                    return columnName + " " + rawValue;
                default:
                    return "";
            }
        }

        @NotNull
        private String betweenClause(
            @NotNull String columnName,
            @NotNull DBDAttributeBinding attr,
            @Nullable DBPDataSource dataSource,
            @NotNull String rawValue,
            boolean negate
        ) {
            String[] parts = rawValue.split(",", 2);
            if (parts.length != 2) {
                return "";
            }
            String low = quoteValue(parts[0].trim(), attr, dataSource);
            String high = quoteValue(parts[1].trim(), attr, dataSource);
            return columnName + (negate ? " NOT BETWEEN " : " BETWEEN ") + low + " AND " + high;
        }

        @NotNull
        private String inListClause(
            @NotNull String columnName,
            @NotNull DBDAttributeBinding attr,
            @Nullable DBPDataSource dataSource,
            @NotNull String rawValue,
            boolean negate
        ) {
            String[] parts = rawValue.split(",");
            StringBuilder list = new StringBuilder();
            for (String p : parts) {
                String trimmed = p.trim();
                if (trimmed.isEmpty()) continue;
                if (list.length() > 0) list.append(", ");
                list.append(quoteValue(trimmed, attr, dataSource));
            }
            if (list.length() == 0) {
                return "";
            }
            return columnName + (negate ? " NOT IN (" : " IN (") + list + ")";
        }

        @NotNull
        private String quoteValue(@NotNull String raw, @NotNull DBDAttributeBinding attr, @Nullable DBPDataSource dataSource) {
            DBPDataKind kind = attr.getDataKind();
            if (kind == DBPDataKind.NUMERIC || kind == DBPDataKind.BOOLEAN) {
                return raw;
            }
            return quoteLiteral(dataSource, raw);
        }

        @NotNull
        private String quoteLiteral(@Nullable DBPDataSource dataSource, @NotNull String value) {
            if (dataSource != null) {
                return "'" + SQLUtils.escapeString(dataSource, value) + "'";
            }
            return "'" + value.replace("'", "''") + "'";
        }

        void moveBelow(@Nullable org.eclipse.swt.widgets.Control before) {
            rowComposite.moveBelow(before);
        }

        /**
         * Toggle visibility of trailing buttons + connector based on the row's kind/position.
         * The three trailing buttons always exist physically (so cells line up across rows);
         * only their visibility flips here.
         *
         * @param isLastInList true when this is the very last row in the panel (connector is hidden)
         * @param nextIsClose  true when the next row is a GROUP_CLOSE — the group's `)` owns the
         *                     connector that joins it to whatever follows, so the row before `)` mustn't emit its own
         * @param canRemove    true when at least one row can be removed without leaving the panel empty
         */
        void updateRoleVisibility(boolean isLastInList, boolean nextIsClose, boolean canRemove) {
            switch (kind) {
                case CONDITION:
                    addBtn.setVisible(true);
                    groupBtn.setVisible(true);
                    removeBtn.setVisible(canRemove && countConditions() > 1);
                    break;
                case GROUP_OPEN:
                    // No buttons on `(` — the group is removed via `)`'s ✕ (cascade).
                    addBtn.setVisible(false);
                    groupBtn.setVisible(false);
                    removeBtn.setVisible(false);
                    break;
                case GROUP_CLOSE:
                    // `)` row exposes [+] (insert after group) and [✕] (remove group); no nested wrap.
                    addBtn.setVisible(true);
                    groupBtn.setVisible(false);
                    removeBtn.setVisible(true);
                    break;
            }
            if (connector != null) {
                boolean showConnector;
                if (isLastInList) {
                    showConnector = false;
                } else if (nextIsClose) {
                    showConnector = false;
                } else {
                    showConnector = true;
                }
                connector.setVisible(showConnector);
            }
        }

        void reset() {
            if (enabled != null) enabled.setSelection(true);
            if (column != null && column.getItemCount() > 0) {
                column.select(0);
            }
            if (operator != null) operator.select(DEFAULT_OPERATOR_INDEX);
            if (value != null) value.setText("");
            connector.select(0);
        }

        void dispose() {
            // rowComposite.dispose() recursively disposes children.
            rowComposite.dispose();
        }
    }

    // ================================================================================
    // Sort panel
    // ================================================================================

    private void setSortVisible(boolean visible) {
        sortVisible = visible;
        ((GridData) sortArea.getLayoutData()).exclude = !visible;
        sortArea.setVisible(visible);
        sortToggle.setSelection(visible);
        if (visible) {
            // Seed sort rows from the current data filter so the panel reflects the live sort order.
            syncSortRowsFromFilter();
        }
        updateSashVisibility();
        getParent().getParent().layout(true, true);
    }

    private void syncSortRowsFromFilter() {
        if (!viewer.supportsDataFilter()) {
            return;
        }
        DBDDataFilter filter = viewer.getModel().getDataFilter();
        // Collect attribute constraints that already have a sort position.
        List<DBDAttributeConstraint> sorted = new ArrayList<>();
        for (DBDAttributeConstraint c : filter.getConstraints()) {
            if (c.getOrderPosition() > 0) {
                sorted.add(c);
            }
        }
        sorted.sort((a, b) -> Integer.compare(a.getOrderPosition(), b.getOrderPosition()));
        // Wipe existing rows and rebuild.
        for (SortRow r : sortRows) {
            r.dispose();
        }
        sortRows.clear();
        selectedSortRow = null;
        if (sorted.isEmpty()) {
            addSortRow(null);
        } else {
            for (DBDAttributeConstraint c : sorted) {
                SortRow row = new SortRow(sortRowsHost);
                row.selectAttribute(c.getAttribute());
                row.descending.select(c.isOrderDescending() ? 1 : 0);
                sortRows.add(row);
            }
            rebuildSortRowsLayout();
        }
    }

    private void addSortRow(@Nullable SortRow after) {
        SortRow row = new SortRow(sortRowsHost);
        int insertIndex = after == null ? sortRows.size() : sortRows.indexOf(after) + 1;
        sortRows.add(insertIndex, row);
        rebuildSortRowsLayout();
    }

    private void removeSortRow(@NotNull SortRow row) {
        if (sortRows.size() <= 1) {
            row.reset();
            return;
        }
        if (selectedSortRow == row) {
            // Stale-reference guard — same fix as removeConditionRow.
            selectedSortRow = null;
        }
        sortRows.remove(row);
        row.dispose();
        rebuildSortRowsLayout();
    }

    private void rebuildSortRowsLayout() {
        for (int i = 0; i < sortRows.size(); i++) {
            sortRows.get(i).updateRoleVisibility(i == sortRows.size() - 1, sortRows.size() > 1);
        }
        sortRowsHost.layout(true, true);
        getParent().getParent().layout(true, true);
    }

    private void moveSortSelected(int delta) {
        if (selectedSortRow == null) {
            return;
        }
        int idx = sortRows.indexOf(selectedSortRow);
        int newIdx = idx + delta;
        if (idx < 0 || newIdx < 0 || newIdx >= sortRows.size()) {
            return;
        }
        SortRow moving = selectedSortRow;
        sortRows.remove(idx);
        sortRows.add(newIdx, moving);
        for (SortRow r : sortRows) {
            r.moveBelow(null);
        }
        rebuildSortRowsLayout();
    }

    private void selectSortRow(@NotNull SortRow row) {
        if (selectedSortRow == row) return;
        if (selectedSortRow != null && !selectedSortRow.enabled.isDisposed()) {
            selectedSortRow.applyBackground(defaultBg);
        }
        selectedSortRow = row;
        selectedSortRow.applyBackground(selectionBg);
    }

    private void applySort() {
        if (!viewer.supportsDataFilter()) {
            return;
        }
        DBDDataFilter newFilter = new DBDDataFilter(viewer.getModel().getDataFilter());
        // Clear existing sort positions, then re-assign based on the panel order.
        for (DBDAttributeConstraint c : newFilter.getConstraints()) {
            c.setOrderPosition(0);
            c.setOrderDescending(false);
        }
        int pos = 1;
        for (SortRow row : sortRows) {
            if (!row.enabled.getSelection()) continue;
            DBDAttributeBinding attr = row.selectedAttr();
            if (attr == null) continue;
            DBDAttributeConstraint c = newFilter.getConstraint(attr);
            if (c == null) continue;
            c.setOrderPosition(pos++);
            c.setOrderDescending(row.descending.getSelectionIndex() == 1);
        }
        viewer.setDataFilter(newFilter, true);
    }

    private class SortRow {
        private final Button enabled;
        private final Combo column;
        private final Combo descending;
        private final Button addBtn;
        private final Button removeBtn;

        SortRow(@NotNull Composite parent) {
            enabled = new Button(parent, SWT.CHECK);
            enabled.setSelection(true);
            enabled.setLayoutData(new GridData(GridData.VERTICAL_ALIGN_CENTER));

            column = new Combo(parent, SWT.READ_ONLY | SWT.DROP_DOWN);
            column.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));
            refreshColumns();

            descending = new Combo(parent, SWT.READ_ONLY | SWT.DROP_DOWN);
            descending.add("ASC");
            descending.add("DESC");
            descending.select(0);
            descending.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));

            GridData addGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
            addGd.widthHint = 22;
            addGd.heightHint = 22;
            addBtn = new Button(parent, SWT.PUSH);
            addBtn.setImage(DBeaverIcons.getImage(UIIcon.ADD));
            addBtn.setLayoutData(addGd);
            addBtn.setToolTipText("Add another sort column");
            addBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> addSortRow(this)));

            GridData rmGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
            rmGd.widthHint = 22;
            rmGd.heightHint = 22;
            removeBtn = new Button(parent, SWT.PUSH);
            removeBtn.setImage(DBeaverIcons.getImage(UIIcon.CLOSE));
            removeBtn.setLayoutData(rmGd);
            removeBtn.setToolTipText("Remove this sort column");
            removeBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> removeSortRow(this)));

            // Wire focus/click → selection so the footer ↑/↓ buttons know which row to move.
            org.eclipse.swt.events.FocusAdapter focus = new org.eclipse.swt.events.FocusAdapter() {
                @Override
                public void focusGained(org.eclipse.swt.events.FocusEvent e) {
                    selectSortRow(SortRow.this);
                }
            };
            enabled.addFocusListener(focus);
            column.addFocusListener(focus);
            descending.addFocusListener(focus);
        }

        @Nullable
        DBDAttributeBinding selectedAttr() {
            int idx = column.getSelectionIndex();
            if (idx < 0) return null;
            List<DBDAttributeBinding> attrs = getVisibleAttributes();
            return idx < attrs.size() ? attrs.get(idx) : null;
        }

        void selectAttribute(@Nullable org.jkiss.dbeaver.model.struct.DBSAttributeBase attr) {
            if (attr == null) return;
            List<DBDAttributeBinding> attrs = getVisibleAttributes();
            for (int i = 0; i < attrs.size(); i++) {
                if (attrs.get(i).getName().equals(attr.getName())) {
                    column.select(i);
                    return;
                }
            }
        }

        void refreshColumns() {
            String previous = column.getText();
            column.removeAll();
            for (DBDAttributeBinding attr : getVisibleAttributes()) {
                column.add(attr.getName());
            }
            if (!CommonUtils.isEmpty(previous)) {
                int prev = column.indexOf(previous);
                if (prev >= 0) {
                    column.select(prev);
                }
            }
            if (column.getSelectionIndex() < 0 && column.getItemCount() > 0) {
                column.select(0);
            }
        }

        void reset() {
            enabled.setSelection(true);
            if (column.getItemCount() > 0) column.select(0);
            descending.select(0);
        }

        void updateRoleVisibility(boolean isLast, boolean canRemove) {
            // Keep both cells reserved (same as ConditionRow) so the GridLayout doesn't
            // shift its column widths when buttons toggle on/off — just hide the widget.
            addBtn.setVisible(isLast);
            removeBtn.setVisible(canRemove);
        }

        void moveBelow(@Nullable Control before) {
            enabled.moveBelow(before);
            column.moveBelow(enabled);
            descending.moveBelow(column);
            addBtn.moveBelow(descending);
            removeBtn.moveBelow(addBtn);
        }

        void applyBackground(@Nullable org.eclipse.swt.graphics.Color bg) {
            enabled.setBackground(bg);
            column.setBackground(bg);
            descending.setBackground(bg);
        }

        void dispose() {
            enabled.dispose();
            column.dispose();
            descending.dispose();
            addBtn.dispose();
            removeBtn.dispose();
        }
    }

    /**
     * Read-only dialog that previews the full SELECT statement the filter would generate.
     * Uses {@link UIServiceSQL#createSQLPanel} for syntax-highlighted rendering on a white
     * background (same look as the DDL panel); falls back to a plain {@link StyledText} if
     * the SQL service is unavailable. The shown text is formatted via {@link SQLFormatUtils}
     * so multi-condition WHERE clauses break onto readable lines.
     */
    private class FilterSqlPreviewDialog extends BaseDialog {
        private static final int COPY_ID = IDialogConstants.CLIENT_ID + 1;
        private String previewSql = "";

        FilterSqlPreviewDialog(@NotNull Shell parent) {
            super(parent, "Filter SQL preview", UIIcon.SQL_PREVIEW);
        }

        @Override
        protected Composite createDialogArea(Composite parent) {
            Composite area = super.createDialogArea(parent);
            GridData areaGd = (GridData) area.getLayoutData();
            areaGd.widthHint = 720;
            areaGd.heightHint = 360;

            previewSql = buildFullPreviewSQL();
            String displayText = previewSql.isEmpty() ? "-- (no conditions enabled)" : previewSql;

            Composite sqlHost = new Composite(area, SWT.NONE);
            sqlHost.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
            sqlHost.setLayout(new org.eclipse.swt.layout.FillLayout());

            // Try the syntax-highlighted SQL viewer first (same look as the DDL panel —
            // white background, keywords colored). Fall back to plain StyledText if the
            // SQL UI service isn't registered in this runtime.
            UIServiceSQL serviceSQL = DBWorkbench.getService(UIServiceSQL.class);
            Object sqlPanel = null;
            if (serviceSQL != null) {
                try {
                    sqlPanel = serviceSQL.createSQLPanel(
                        viewer.getSite(),
                        sqlHost,
                        viewer,
                        "Filter SQL preview",
                        true,
                        displayText
                    );
                } catch (DBException e) {
                    log.debug("UIServiceSQL.createSQLPanel failed in filter preview dialog", e);
                    sqlPanel = null;
                }
            }
            if (sqlPanel == null) {
                org.eclipse.swt.custom.StyledText fallback = new org.eclipse.swt.custom.StyledText(
                    sqlHost, SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL | SWT.BORDER);
                fallback.setText(displayText);
                fallback.setBackground(fallback.getDisplay().getSystemColor(SWT.COLOR_WHITE));
            }
            return area;
        }

        @Override
        protected void createButtonsForButtonBar(Composite parent) {
            createButton(parent, COPY_ID, "Copy", false);
            createButton(parent, IDialogConstants.CLOSE_ID, IDialogConstants.CLOSE_LABEL, true);
        }

        @Override
        protected void buttonPressed(int buttonId) {
            if (buttonId == COPY_ID) {
                UIUtils.setClipboardContents(getShell().getDisplay(), TextTransfer.getInstance(), previewSql);
                return;
            }
            if (buttonId == IDialogConstants.CLOSE_ID) {
                close();
                return;
            }
            super.buttonPressed(buttonId);
        }
    }

}
