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
import org.eclipse.swt.graphics.Rectangle;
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

    // Default fixed height of the conditions area when the user toggles Filter on.
    // The area scrolls vertically when content exceeds this height; the user can also drag
    // the Sash at the bottom of the panel to grow / shrink it (down to the MIN below).
    private static final int DEFAULT_FILTER_HEIGHT_PX = 135;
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
    // Thin Composite acting as a drag handle. MouseDown opens an SWT.Tracker for the actual
    // resize (XOR rubber-band, native, universally visible) — see openSashTracker().
    private final Composite resizeSash;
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

    // Right-click context menu shared by every condition row; contextRow tracks the row
    // the user right-clicked on so each MenuItem handler operates on the right target.
    @Nullable private Menu rowMenu;
    @Nullable private ConditionRow contextRow;
    private MenuItem mInsert;
    private MenuItem mDelete;
    private MenuItem mDeleteBracket;
    private MenuItem mDeleteBracketAndConditions;
    private MenuItem mClearAll;
    private MenuItem mGroupWithBracket;
    private MenuItem mToggleNegator;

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

        // White background at the root. INHERIT_DEFAULT (NOT INHERIT_FORCE) so widgets that
        // intentionally set their own colour (like the resize Sash with a gray divider)
        // keep that colour — INHERIT_FORCE would override sash.setBackground(gray) and make
        // the sash invisible against the white surroundings.
        // For widgets that don't explicitly setBackground (margins, gaps, ToolBar's blank
        // area), INHERIT_DEFAULT propagates the white from `this`.
        org.eclipse.swt.graphics.Color rootWhite = getDisplay().getSystemColor(SWT.COLOR_WHITE);
        setBackground(rootWhite);
        setBackgroundMode(SWT.INHERIT_DEFAULT);
        // The editor-wide CSS rule `#org-eclipse-e4-ui-compatibility-editor Composite`
        // forces #f8f8f8 on every Composite inside the editor — it overrides Java
        // setBackground(white). Tag this panel with an id so e4-dbeaver_prefstyle.css can
        // scope a #ffffff override to just this subtree.
        setData("org.eclipse.e4.ui.css.id", "navieaver-filter-panel");

        // Round 3 audit v2: header now hosts just ONE prominent Filter toggle icon — the
        // breadcrumb (table name) is shown elsewhere by the entity editor, and clear / refresh
        // are reachable from the bottom toolbar and the row-level [✕] / Reset buttons.
        // SWT.RIGHT on the ToolBar so the "Filter" caption renders to the right of the icon
        // rather than wrapping underneath it.
        headerToolbar = new ToolBar(this, SWT.FLAT | SWT.HORIZONTAL | SWT.RIGHT);
        headerToolbar.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));
        headerToolbar.setBackground(rootWhite);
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
        // grabExcessVerticalSpace=FALSE so the rendered height === heightHint exactly. With
        // grab=true the area would silently swallow extra space, decoupling heightHint from
        // actual height and breaking the Sash drag math (delta against heightHint would have
        // no visible effect).
        org.eclipse.swt.graphics.Color whiteEarly = getDisplay().getSystemColor(SWT.COLOR_WHITE);
        conditionsArea = new Composite(this, SWT.NONE);
        conditionsArea.setBackgroundMode(SWT.INHERIT_FORCE);
        conditionsArea.setBackground(whiteEarly);
        GridData condGd = new GridData(SWT.FILL, SWT.FILL, true, false);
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
        // INHERIT_FORCE so every descendant Composite (rowComposite + any sub-composites) gets
        // the white background — INHERIT_DEFAULT only cascades one level on some platforms.
        rowsHost.setBackgroundMode(SWT.INHERIT_FORCE);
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

        // Build the shared right-click context menu BEFORE the first row is created so the
        // ConditionRow constructor can attach it via attachContextMenu().
        createRowMenu();

        // Footer — left-aligned cluster: [↑] [↓] [✓ Apply]
        // Reset has been removed: the per-row ✕ button + the "is null/not null" operators
        // cover the same use case, so a dedicated Reset just adds visual noise.
        footerRow = new Composite(conditionsArea, SWT.NONE);
        footerRow.setBackground(whiteEarly);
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
        selectionBg = new org.eclipse.swt.graphics.Color(getDisplay(), new org.eclipse.swt.graphics.RGB(204, 232, 255));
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

        // Drag-resize handle at the bottom of the panel. Pattern follows ResizeableComposite:
        // a thin Composite (SIZENS cursor) catches MouseDown and opens an SWT.Tracker.
        // The Tracker draws a stippled XOR rubber-band that follows the cursor natively across
        // platforms and only fires layout ONCE when the user releases — guarantees both visible
        // feedback during drag AND zero layout-thrash lag. The bg is set both in Java (defensive
        // explicit color, survives if e4 CSS engine doesn't pick up the id) and CSS (same color,
        // for theme integration); INHERIT_DEFAULT on the parent panel honours the explicit bg.
        resizeSash = new Composite(this, SWT.NO_FOCUS);
        resizeSash.setData("org.eclipse.e4.ui.css.id", "navieaver-filter-panel-drag-handle");
        // Triple-layer defense to guarantee the divider is visible:
        //  1. Java setBackground — survives e4 CSS engine quirks
        //  2. PaintListener — explicitly fills the client area on every paint, can't be
        //     overridden by parent INHERIT_FORCE/DEFAULT cascade or theme reapplication
        //  3. CSS rule #navieaver-filter-panel-drag-handle in e4-dbeaver_prefstyle.css
        resizeSash.setBackground(getDisplay().getSystemColor(SWT.COLOR_WIDGET_NORMAL_SHADOW));
        resizeSash.addPaintListener(e -> {
            org.eclipse.swt.graphics.Rectangle r = resizeSash.getClientArea();
            e.gc.setBackground(getDisplay().getSystemColor(SWT.COLOR_WIDGET_NORMAL_SHADOW));
            e.gc.fillRectangle(r);
        });
        GridData sashGd = new GridData(SWT.FILL, SWT.TOP, true, false);
        sashGd.heightHint = 2;
        sashGd.exclude = true;
        resizeSash.setLayoutData(sashGd);
        resizeSash.setVisible(false);
        resizeSash.setCursor(getDisplay().getSystemCursor(SWT.CURSOR_SIZENS));
        resizeSash.addListener(SWT.MouseDown, e -> {
            if (e.button != 1) return;
            openSashTracker();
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
        sashGd.exclude = !show;
        resizeSash.setVisible(show);
        if (show) {
            // Force the divider to repaint right after it becomes visible — without this the
            // initial paint can fire before the bounds are set, leaving a transparent strip.
            resizeSash.redraw();
        }
    }

    /**
     * Open an SWT.Tracker that draws a stippled XOR rectangle following the cursor; only
     * applies layout when the user releases the mouse (no per-event layout = zero lag).
     * Pattern mirrors {@code ResizeableComposite#update}.
     * <p>
     * The Tracker is parented to {@code mainPanel} (filter panel's grandparent), NOT to the
     * filter panel itself — Tracker only paints inside its parent's bounds, so a filter-panel
     * parent would clip the outline at the filter's bottom edge the moment the user dragged
     * down into the table-grid area. Using mainPanel lets the outline span the whole viewer.
     */
    private void openSashTracker() {
        Composite wrapper = getParent();
        if (wrapper == null || wrapper.isDisposed()) return;
        Composite mainPanel = wrapper.getParent();
        if (mainPanel == null || mainPanel.isDisposed()) return;

        // conditionsArea bounds are in `this` (filter panel) coords. Translate to mainPanel
        // coords via the display so the initial outline is drawn at the correct screen location.
        Rectangle condInThis = conditionsArea.getBounds();
        Point topLeftDisp = this.toDisplay(condInThis.x, condInThis.y);
        Point topLeftMain = mainPanel.toControl(topLeftDisp);
        Rectangle initial = new Rectangle(topLeftMain.x, topLeftMain.y, condInThis.width, condInThis.height);

        Tracker tracker = new Tracker(mainPanel, SWT.RESIZE | SWT.DOWN);
        tracker.setStippled(true);
        tracker.setRectangles(new Rectangle[]{initial});
        // Enforce MIN_FILTER_HEIGHT_PX during the drag by clamping the tracker's rectangle.
        tracker.addListener(SWT.Resize, ev -> {
            Rectangle[] rs = tracker.getRectangles();
            if (rs.length == 0) return;
            Rectangle r = rs[0];
            if (r.height < MIN_FILTER_HEIGHT_PX) {
                r.height = MIN_FILTER_HEIGHT_PX;
                tracker.setRectangles(new Rectangle[]{r});
            }
        });

        try {
            if (!tracker.open()) {
                return;  // user pressed Esc, no change
            }
            Rectangle result = tracker.getRectangles()[0];
            int newHeight = Math.max(result.height, MIN_FILTER_HEIGHT_PX);

            GridData cg = (GridData) conditionsArea.getLayoutData();
            if (cg.heightHint == newHeight) return;
            cg.heightHint = newHeight;
            mainPanel.layout(true, true);
        } finally {
            tracker.dispose();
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
        // 1. Depth recalculation: scan once, track open-paren count. Indent applies as the
        //    row's GridLayout.marginLeft so deeper-nested rows shift right naturally.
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
            GridLayout layout = (GridLayout) row.rowComposite.getLayout();
            layout.marginLeft = row.depth * INDENT_PX;
        }
        // 2. Visibility — connector elision only (no removeBtn any more).
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            boolean isLast = (i == n - 1);
            boolean nextIsClose = (i + 1 < n && conditionRows.get(i + 1).kind == RowKind.GROUP_CLOSE);
            row.updateRoleVisibility(isLast, nextIsClose);
        }
        rowsHost.layout(true, true);
        // 3. Update the ScrolledComposite minSize so scrollbars appear when content overflows.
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

    // ---------------------------------------------------------------------------------------
    // Right-click context menu — items mirror Navicat's filter editor menu.
    // ---------------------------------------------------------------------------------------

    private void createRowMenu() {
        rowMenu = new Menu(rowsHost);

        mInsert = new MenuItem(rowMenu, SWT.PUSH);
        mInsert.setText("Insert");
        mInsert.addListener(SWT.Selection, e -> {
            if (contextRow != null) addConditionRow(contextRow);
        });

        new MenuItem(rowMenu, SWT.SEPARATOR);

        mDelete = new MenuItem(rowMenu, SWT.PUSH);
        mDelete.setText("Delete");
        mDelete.addListener(SWT.Selection, e -> {
            if (contextRow != null) removeConditionRow(contextRow);
        });

        mDeleteBracket = new MenuItem(rowMenu, SWT.PUSH);
        mDeleteBracket.setText("Delete Bracket");
        mDeleteBracket.addListener(SWT.Selection, e -> {
            if (contextRow != null) unwrapGroup(contextRow);
        });

        mDeleteBracketAndConditions = new MenuItem(rowMenu, SWT.PUSH);
        mDeleteBracketAndConditions.setText("Delete Bracket and Conditions");
        mDeleteBracketAndConditions.addListener(SWT.Selection, e -> {
            if (contextRow != null) removeGroupCascade(contextRow);
        });

        new MenuItem(rowMenu, SWT.SEPARATOR);

        mClearAll = new MenuItem(rowMenu, SWT.PUSH);
        mClearAll.setText("Clear All");
        mClearAll.addListener(SWT.Selection, e -> clearAllConditions());

        new MenuItem(rowMenu, SWT.SEPARATOR);

        mGroupWithBracket = new MenuItem(rowMenu, SWT.PUSH);
        mGroupWithBracket.setText("Group with Bracket");
        mGroupWithBracket.addListener(SWT.Selection, e -> {
            if (contextRow != null) wrapInGroup(contextRow);
        });

        mToggleNegator = new MenuItem(rowMenu, SWT.PUSH);
        mToggleNegator.setText("Toggle Negator");
        mToggleNegator.addListener(SWT.Selection, e -> {
            if (contextRow != null) contextRow.toggleNegator();
        });

        rowMenu.addListener(SWT.Show, e -> updateMenuItemEnablement());
    }

    private void updateMenuItemEnablement() {
        boolean haveContext = contextRow != null;
        boolean isCondition = haveContext && contextRow.kind == RowKind.CONDITION;
        boolean isBracket = haveContext && contextRow.kind != RowKind.CONDITION;
        mInsert.setEnabled(haveContext);
        mDelete.setEnabled(isCondition && countConditions() > 1);
        mDeleteBracket.setEnabled(isBracket);
        mDeleteBracketAndConditions.setEnabled(isBracket);
        mClearAll.setEnabled(!conditionRows.isEmpty());
        mGroupWithBracket.setEnabled(isCondition);
        mToggleNegator.setEnabled(isCondition);
    }

    /** Delete the OPEN/CLOSE markers around a group, KEEP the conditions inside (ungroup). */
    private void unwrapGroup(@NotNull ConditionRow marker) {
        if (marker.kind == RowKind.CONDITION) return;
        ConditionRow open = marker.kind == RowKind.GROUP_OPEN ? marker : marker.pairedOpen;
        ConditionRow close = marker.kind == RowKind.GROUP_CLOSE ? marker : marker.pairedClose;
        if (open == null || close == null) return;
        if (selectedRow == open || selectedRow == close) selectedRow = null;
        conditionRows.remove(open); open.dispose();
        conditionRows.remove(close); close.dispose();
        rebuildRowsLayout();
    }

    /** Cascade-remove the OPEN/CLOSE markers AND every row between them. */
    private void removeGroupCascade(@NotNull ConditionRow marker) {
        if (marker.kind == RowKind.CONDITION) return;
        ConditionRow open = marker.kind == RowKind.GROUP_OPEN ? marker : marker.pairedOpen;
        ConditionRow close = marker.kind == RowKind.GROUP_CLOSE ? marker : marker.pairedClose;
        if (open == null || close == null) return;
        int openIdx = conditionRows.indexOf(open);
        int closeIdx = conditionRows.indexOf(close);
        if (openIdx < 0 || closeIdx < openIdx) return;
        List<ConditionRow> toRemove = new ArrayList<>(conditionRows.subList(openIdx, closeIdx + 1));
        for (ConditionRow r : toRemove) {
            if (selectedRow == r) selectedRow = null;
            conditionRows.remove(r);
            r.dispose();
        }
        if (countConditions() == 0) {
            addConditionRow(null);
        } else {
            rebuildRowsLayout();
        }
    }

    /** Dispose every row and start over with a single empty CONDITION row. */
    private void clearAllConditions() {
        for (ConditionRow r : new ArrayList<>(conditionRows)) {
            r.dispose();
        }
        conditionRows.clear();
        selectedRow = null;
        contextRow = null;
        addConditionRow(null);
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
        // Pre-pass 1.5: walk the rows tracking whether the surrounding brackets are disabled
        // (via the bracket's `enabled` checkbox). A condition inside a disabled OPEN is inactive
        // regardless of its own enabled state.
        boolean[] inDisabledGroup = new boolean[n];
        Deque<Boolean> disabledStack = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            if (row.kind == RowKind.GROUP_OPEN) {
                boolean parentDisabled = !disabledStack.isEmpty() && disabledStack.peek();
                boolean thisDisabled = !row.enabled.getSelection() || parentDisabled;
                disabledStack.push(thisDisabled);
            } else if (row.kind == RowKind.GROUP_CLOSE) {
                if (!disabledStack.isEmpty()) disabledStack.pop();
            } else if (!disabledStack.isEmpty() && disabledStack.peek()) {
                inDisabledGroup[i] = true;
            }
        }

        // Pre-pass 2: compute fragment + activity for each CONDITION row.
        boolean[] conditionActive = new boolean[n];
        String[] fragments = new String[n];
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            if (row.kind != RowKind.CONDITION) continue;
            if (inDisabledGroup[i]) continue;
            if (!row.enabled.getSelection() || row.selectedAttr() == null) continue;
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
                    pendingConnector = row.currentConnector;
                    justOpened = false;
                    break;
                case CONDITION:
                    if (!conditionActive[i]) continue;
                    if (pendingConnector != null && !justOpened) {
                        sb.append(' ').append(pendingConnector).append(' ');
                    }
                    sb.append(fragments[i]);
                    pendingConnector = row.currentConnector;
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
     *   <li>{@link RowKind#CONDITION} — full editor (enabled, NOT-label, column, op, value, connector, +, ()+)</li>
     *   <li>{@link RowKind#GROUP_OPEN} — opens a `( …` group; renders only enabled checkbox + `(` label</li>
     *   <li>{@link RowKind#GROUP_CLOSE} — closes the group; enabled + `)` + connector + `+` + `()+`</li>
     * </ul>
     * Widgets sit inline in a single GridLayout per row — no fixed-column trailing zone any more.
     * Depth indent is applied as the row's GridLayout.marginLeft so deeply nested rows shift
     * right naturally. Row width is whatever its content needs; the ScrolledComposite handles
     * horizontal overflow.
     */
    private class ConditionRow {

        final RowKind kind;
        int depth = 0;
        @Nullable
        ConditionRow pairedClose;   // GROUP_OPEN → its GROUP_CLOSE
        @Nullable
        ConditionRow pairedOpen;    // GROUP_CLOSE → its GROUP_OPEN

        final Composite rowComposite;

        // Enabled checkbox lives on EVERY kind now — unchecking a bracket disables the whole
        // group (see disabled-group pre-pass in {@link #buildWhereClause}).
        private final Button enabled;

        // "NOT" indicator for negated conditions. Hidden + excluded from layout by default;
        // toggled visible via the right-click "Toggle Negator" menu item.
        @Nullable private final Label notLabel;

        // Read-only LABEL widgets — clicking each opens a popup picker / editor.
        // CONDITION-only labels (null on marker rows).
        @Nullable private final Label columnLabel;
        @Nullable private final Label operatorLabel;
        @Nullable private final Label valueLabel;

        // Marker-only widget — null on CONDITION.
        @Nullable private final Label parenLabel;

        // Connector label — exists on CONDITION + GROUP_CLOSE; null on GROUP_OPEN.
        @Nullable private final Label connectorLabel;

        // String state held outside SWT widgets (since the widgets are now read-only labels).
        @Nullable private String selectedColumnName;
        @NotNull private String selectedOperator = OPERATORS[DEFAULT_OPERATOR_INDEX];
        @NotNull private String currentValue = "";
        @NotNull private String currentConnector = CONNECTORS[0];

        // Inline trailing buttons — null on GROUP_OPEN. No more fixed-X alignment; they sit
        // immediately after the connector / paren content.
        @Nullable private final Button addBtn;
        @Nullable private final Button groupBtn;

        // Whether this row is wrapped in NOT(...) in the WHERE clause. Toggled via menu.
        boolean negated = false;

        // Guard to prevent infinite recursion when syncing the paired bracket's checkbox.
        private boolean syncingPaired = false;

        ConditionRow(@NotNull Composite parent, @NotNull RowKind kind) {
            this.kind = kind;
            org.eclipse.swt.graphics.Color white = getDisplay().getSystemColor(SWT.COLOR_WHITE);

            rowComposite = new Composite(parent, SWT.NONE);
            rowComposite.setBackground(white);
            rowComposite.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

            // Per-kind column count: CONDITION has 8 cells (with one for NOT-label),
            // GROUP_OPEN has 2 (checkbox + `(`), GROUP_CLOSE has 5 (checkbox + `)` + connector + + + ()+).
            int numCols;
            switch (kind) {
                case CONDITION:    numCols = 8; break;
                case GROUP_OPEN:   numCols = 2; break;
                case GROUP_CLOSE:  numCols = 5; break;
                default:           throw new IllegalStateException("unknown kind: " + kind);
            }
            GridLayout rowLayout = new GridLayout(numCols, false);
            rowLayout.marginHeight = 0;
            rowLayout.marginWidth = 0;
            rowLayout.horizontalSpacing = 4;
            rowLayout.verticalSpacing = 0;
            rowComposite.setLayout(rowLayout);

            // 1. Enabled checkbox — on every kind, leftmost cell.
            enabled = new Button(rowComposite, SWT.CHECK);
            enabled.setSelection(true);
            enabled.setBackground(white);
            enabled.setLayoutData(new GridData(GridData.VERTICAL_ALIGN_CENTER));

            // 2. NOT label (only CONDITION). Excluded from layout when not negated.
            if (kind == RowKind.CONDITION) {
                notLabel = new Label(rowComposite, SWT.NONE);
                notLabel.setText("NOT");
                notLabel.setForeground(getDisplay().getSystemColor(SWT.COLOR_RED));
                notLabel.setBackground(white);
                GridData notGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
                notGd.exclude = true;
                notLabel.setLayoutData(notGd);
                notLabel.setVisible(false);
            } else {
                notLabel = null;
            }

            // 3. Kind-specific content widgets — all Labels, clickable to open popup pickers.
            org.eclipse.swt.graphics.Cursor handCursor = getDisplay().getSystemCursor(SWT.CURSOR_HAND);
            if (kind == RowKind.CONDITION) {
                columnLabel = new Label(rowComposite, SWT.NONE);
                columnLabel.setBackground(white);
                columnLabel.setForeground(getDisplay().getSystemColor(SWT.COLOR_DARK_BLUE));
                columnLabel.setCursor(handCursor);
                GridData columnGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
                columnLabel.setLayoutData(columnGd);
                refreshColumns();
                columnLabel.addListener(SWT.MouseDown, e -> {
                    if (e.button == 1) openColumnPicker();
                });

                operatorLabel = new Label(rowComposite, SWT.NONE);
                operatorLabel.setBackground(white);
                operatorLabel.setText(selectedOperator);
                operatorLabel.setCursor(handCursor);
                GridData operatorGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
                operatorLabel.setLayoutData(operatorGd);
                operatorLabel.addListener(SWT.MouseDown, e -> {
                    if (e.button == 1) openOperatorPicker();
                });

                valueLabel = new Label(rowComposite, SWT.NONE);
                valueLabel.setBackground(white);
                valueLabel.setForeground(getDisplay().getSystemColor(SWT.COLOR_DARK_GRAY));
                valueLabel.setText("<?>");
                valueLabel.setCursor(handCursor);
                GridData valueGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
                valueLabel.setLayoutData(valueGd);
                valueLabel.addListener(SWT.MouseDown, e -> {
                    if (e.button == 1) openValueEditor();
                });

                parenLabel = null;
                updateValueLabelEnabled();
            } else {
                columnLabel = null;
                operatorLabel = null;
                valueLabel = null;

                parenLabel = new Label(rowComposite, SWT.NONE);
                parenLabel.setText(kind == RowKind.GROUP_OPEN ? "(" : ")");
                parenLabel.setBackground(white);
                org.eclipse.swt.graphics.FontData[] fd = parenLabel.getFont().getFontData();
                for (org.eclipse.swt.graphics.FontData f : fd) {
                    f.setHeight(f.getHeight() + 3);
                    f.setStyle(SWT.BOLD);
                }
                final org.eclipse.swt.graphics.Font bigFont = new org.eclipse.swt.graphics.Font(parenLabel.getDisplay(), fd);
                parenLabel.setFont(bigFont);
                parenLabel.addDisposeListener(e -> bigFont.dispose());
                parenLabel.setForeground(parenColor);
                GridData parenGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
                parenGd.widthHint = 14;
                parenLabel.setLayoutData(parenGd);
            }

            // 4. Connector — on CONDITION + GROUP_CLOSE.
            if (kind == RowKind.GROUP_OPEN) {
                connectorLabel = null;
                addBtn = null;
                groupBtn = null;
            } else {
                connectorLabel = new Label(rowComposite, SWT.NONE);
                connectorLabel.setBackground(white);
                connectorLabel.setForeground(getDisplay().getSystemColor(SWT.COLOR_DARK_GRAY));
                connectorLabel.setText(currentConnector);
                connectorLabel.setCursor(handCursor);
                GridData connectorGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
                connectorLabel.setLayoutData(connectorGd);
                connectorLabel.addListener(SWT.MouseDown, e -> {
                    if (e.button == 1) openConnectorPicker();
                });

                // 5. Inline trailing buttons — sit right after the content, no fixed-X alignment.
                GridData addGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
                addGd.widthHint = 22;
                addGd.heightHint = 22;
                addBtn = new Button(rowComposite, SWT.PUSH);
                addBtn.setImage(DBeaverIcons.getImage(UIIcon.ADD));
                addBtn.setBackground(white);
                addBtn.setLayoutData(addGd);
                addBtn.setToolTipText(kind == RowKind.GROUP_CLOSE
                    ? "Add a condition after this group"
                    : "Add another condition");
                addBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> addConditionRow(this)));

                GridData groupGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
                groupGd.widthHint = 22;
                groupGd.heightHint = 22;
                groupBtn = new Button(rowComposite, SWT.PUSH);
                groupBtn.setImage(DBeaverIcons.getImage(UIIcon.GROUP_ADD));
                groupBtn.setBackground(white);
                groupBtn.setLayoutData(groupGd);
                groupBtn.setToolTipText("Wrap this in a new (…) group");
                groupBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> wrapInGroup(this)));
            }

            // Bidirectional checkbox sync for paired brackets.
            if (kind != RowKind.CONDITION) {
                enabled.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> syncPairedBracket()));
            }

            // MouseDown anywhere in the row selects it. Right-click also triggers MouseDown
            // (with e.button == 3) — we select regardless so the context menu acts on this row.
            org.eclipse.swt.widgets.Listener selectMe = e -> selectRow(this);
            rowComposite.addListener(SWT.MouseDown, selectMe);
            enabled.addListener(SWT.Selection, selectMe);
            if (columnLabel != null) columnLabel.addListener(SWT.MouseDown, selectMe);
            if (operatorLabel != null) operatorLabel.addListener(SWT.MouseDown, selectMe);
            if (valueLabel != null) valueLabel.addListener(SWT.MouseDown, selectMe);
            if (connectorLabel != null) connectorLabel.addListener(SWT.MouseDown, selectMe);
            if (parenLabel != null) parenLabel.addListener(SWT.MouseDown, selectMe);
            if (notLabel != null) notLabel.addListener(SWT.MouseDown, selectMe);

            attachContextMenu();
        }

        /** Attach the row-level context menu — every widget gets it (no more native menus to clash with). */
        private void attachContextMenu() {
            if (rowMenu == null) return;
            org.eclipse.swt.widgets.Listener menuDetect = e -> {
                contextRow = this;
                // Also select the row so the highlight follows the menu target.
                selectRow(this);
            };
            rowComposite.addListener(SWT.MenuDetect, menuDetect);
            rowComposite.setMenu(rowMenu);
            enabled.addListener(SWT.MenuDetect, menuDetect);
            enabled.setMenu(rowMenu);
            attachMenuToLabel(columnLabel, menuDetect);
            attachMenuToLabel(operatorLabel, menuDetect);
            attachMenuToLabel(valueLabel, menuDetect);
            attachMenuToLabel(connectorLabel, menuDetect);
            attachMenuToLabel(parenLabel, menuDetect);
            attachMenuToLabel(notLabel, menuDetect);
            if (addBtn != null) {
                addBtn.addListener(SWT.MenuDetect, menuDetect);
                addBtn.setMenu(rowMenu);
            }
            if (groupBtn != null) {
                groupBtn.addListener(SWT.MenuDetect, menuDetect);
                groupBtn.setMenu(rowMenu);
            }
        }

        private void attachMenuToLabel(@Nullable Label lbl, @NotNull org.eclipse.swt.widgets.Listener menuDetect) {
            if (lbl == null) return;
            lbl.addListener(SWT.MenuDetect, menuDetect);
            lbl.setMenu(rowMenu);
        }

        /** When user toggles the checkbox on OPEN, mirror it on its CLOSE partner, and vice-versa. */
        private void syncPairedBracket() {
            if (syncingPaired) return;
            ConditionRow other = (kind == RowKind.GROUP_OPEN) ? pairedClose : pairedOpen;
            if (other == null || other.enabled.isDisposed()) return;
            syncingPaired = true;
            try {
                other.enabled.setSelection(enabled.getSelection());
            } finally {
                syncingPaired = false;
            }
        }

        /** Toggle the NOT prefix for this condition. */
        void toggleNegator() {
            if (kind != RowKind.CONDITION || notLabel == null) return;
            negated = !negated;
            ((GridData) notLabel.getLayoutData()).exclude = !negated;
            notLabel.setVisible(negated);
            rowComposite.layout(true, true);
        }

        void applyBackground(@Nullable org.eclipse.swt.graphics.Color bg) {
            // Highlight the whole row as a band so the user sees clearly which row is targeted.
            org.eclipse.swt.graphics.Color effective = bg == null
                ? getDisplay().getSystemColor(SWT.COLOR_WHITE)
                : bg;
            if (!rowComposite.isDisposed()) rowComposite.setBackground(effective);
            if (!enabled.isDisposed()) enabled.setBackground(effective);
            setLabelBg(columnLabel, effective);
            setLabelBg(operatorLabel, effective);
            setLabelBg(valueLabel, effective);
            setLabelBg(connectorLabel, effective);
            setLabelBg(parenLabel, effective);
            setLabelBg(notLabel, effective);
            if (addBtn != null && !addBtn.isDisposed()) addBtn.setBackground(effective);
            if (groupBtn != null && !groupBtn.isDisposed()) groupBtn.setBackground(effective);
        }

        private void setLabelBg(@Nullable Label lbl, @NotNull org.eclipse.swt.graphics.Color bg) {
            if (lbl != null && !lbl.isDisposed()) lbl.setBackground(bg);
        }

        /** Hide the value label when the operator is zero-arg (is null / is empty / etc.). */
        private void updateValueLabelEnabled() {
            if (valueLabel == null) return;
            boolean needsValue = !selectedOperator.equals("is null")
                && !selectedOperator.equals("is not null")
                && !selectedOperator.equals("is empty")
                && !selectedOperator.equals("is not empty");
            GridData gd = (GridData) valueLabel.getLayoutData();
            gd.exclude = !needsValue;
            valueLabel.setVisible(needsValue);
            if (!needsValue) {
                currentValue = "";
            }
            valueLabel.setText(currentValue.isEmpty() ? "<?>" : currentValue);
        }

        void refreshColumns() {
            if (kind != RowKind.CONDITION || columnLabel == null) return;
            List<DBDAttributeBinding> attrs = getVisibleAttributes();
            if (attrs.isEmpty()) {
                selectedColumnName = "";
            } else if (selectedColumnName == null
                || selectedColumnName.isEmpty()
                || attrs.stream().noneMatch(a -> a.getName().equals(selectedColumnName))) {
                selectedColumnName = attrs.get(0).getName();
            }
            columnLabel.setText(selectedColumnName == null ? "" : selectedColumnName);
        }

        @Nullable
        DBDAttributeBinding selectedAttr() {
            if (kind != RowKind.CONDITION || selectedColumnName == null) return null;
            for (DBDAttributeBinding a : getVisibleAttributes()) {
                if (a.getName().equals(selectedColumnName)) return a;
            }
            return null;
        }

        // ---- Popup pickers -------------------------------------------------------------

        private void openColumnPicker() {
            if (columnLabel == null) return;
            Menu menu = new Menu(columnLabel);
            List<DBDAttributeBinding> attrs = getVisibleAttributes();
            for (DBDAttributeBinding attr : attrs) {
                MenuItem item = new MenuItem(menu, SWT.RADIO);
                item.setText(attr.getName());
                if (attr.getName().equals(selectedColumnName)) {
                    item.setSelection(true);
                }
                final String name = attr.getName();
                item.addListener(SWT.Selection, e -> {
                    selectedColumnName = name;
                    columnLabel.setText(name);
                    rowComposite.layout(true, true);
                });
            }
            showMenuBelow(columnLabel, menu);
        }

        private void openOperatorPicker() {
            if (operatorLabel == null) return;
            Menu menu = new Menu(operatorLabel);
            for (String op : OPERATORS) {
                MenuItem item = new MenuItem(menu, SWT.RADIO);
                item.setText(op);
                if (op.equals(selectedOperator)) {
                    item.setSelection(true);
                }
                final String chosen = op;
                item.addListener(SWT.Selection, e -> {
                    selectedOperator = chosen;
                    operatorLabel.setText(chosen);
                    updateValueLabelEnabled();
                    rowComposite.layout(true, true);
                });
            }
            showMenuBelow(operatorLabel, menu);
        }

        private void openConnectorPicker() {
            if (connectorLabel == null) return;
            Menu menu = new Menu(connectorLabel);
            for (String c : CONNECTORS) {
                MenuItem item = new MenuItem(menu, SWT.RADIO);
                item.setText(c);
                if (c.equals(currentConnector)) {
                    item.setSelection(true);
                }
                final String chosen = c;
                item.addListener(SWT.Selection, e -> {
                    currentConnector = chosen;
                    connectorLabel.setText(chosen);
                    rowComposite.layout(true, true);
                });
            }
            showMenuBelow(connectorLabel, menu);
        }

        private void showMenuBelow(@NotNull org.eclipse.swt.widgets.Control anchor, @NotNull Menu menu) {
            org.eclipse.swt.graphics.Point sz = anchor.getSize();
            org.eclipse.swt.graphics.Point pos = anchor.toDisplay(0, sz.y);
            menu.setLocation(pos.x, pos.y);
            menu.setVisible(true);
        }

        /** Small floating Shell with a Text + OK/Cancel — pops up next to the value label. */
        private void openValueEditor() {
            if (valueLabel == null || valueLabel.isDisposed()) return;
            Shell popup = new Shell(valueLabel.getShell(), SWT.NO_TRIM | SWT.BORDER | SWT.ON_TOP);
            GridLayout gl = new GridLayout(2, false);
            gl.marginWidth = 4;
            gl.marginHeight = 4;
            gl.horizontalSpacing = 4;
            popup.setLayout(gl);

            Text txt = new Text(popup, SWT.BORDER | SWT.SINGLE);
            GridData txtGd = new GridData(SWT.FILL, SWT.CENTER, true, false);
            txtGd.widthHint = 220;
            txtGd.horizontalSpan = 2;
            txt.setLayoutData(txtGd);
            txt.setText(currentValue);
            txt.selectAll();

            Button ok = new Button(popup, SWT.PUSH);
            ok.setText("OK");
            GridData okGd = new GridData(SWT.END, SWT.CENTER, true, false);
            okGd.widthHint = 60;
            ok.setLayoutData(okGd);

            Button cancel = new Button(popup, SWT.PUSH);
            cancel.setText("Cancel");
            GridData cancelGd = new GridData(SWT.END, SWT.CENTER, false, false);
            cancelGd.widthHint = 60;
            cancel.setLayoutData(cancelGd);

            final Runnable apply = () -> {
                currentValue = txt.getText();
                valueLabel.setText(currentValue.isEmpty() ? "<?>" : currentValue);
                rowComposite.layout(true, true);
                popup.close();
            };
            ok.addListener(SWT.Selection, e -> apply.run());
            cancel.addListener(SWT.Selection, e -> popup.close());
            txt.addListener(SWT.Traverse, e -> {
                if (e.detail == SWT.TRAVERSE_RETURN) {
                    apply.run();
                    e.doit = false;
                } else if (e.detail == SWT.TRAVERSE_ESCAPE) {
                    popup.close();
                    e.doit = false;
                }
            });

            popup.pack();
            org.eclipse.swt.graphics.Point pos = valueLabel.toDisplay(0, valueLabel.getSize().y);
            popup.setLocation(pos.x, pos.y);
            popup.open();
            txt.setFocus();

            // Close popup on focus loss (clicking outside).
            popup.addListener(SWT.Deactivate, e -> {
                if (!popup.isDisposed()) {
                    popup.getDisplay().asyncExec(() -> {
                        if (!popup.isDisposed()) popup.close();
                    });
                }
            });
        }

        @NotNull
        String buildFragment(@Nullable DBPDataSource dataSource) {
            String frag = buildFragmentRaw(dataSource);
            if (negated && !CommonUtils.isEmpty(frag)) {
                return "NOT (" + frag + ")";
            }
            return frag;
        }

        @NotNull
        private String buildFragmentRaw(@Nullable DBPDataSource dataSource) {
            if (kind != RowKind.CONDITION) {
                return "";
            }
            DBDAttributeBinding attr = selectedAttr();
            if (attr == null) {
                return "";
            }
            String columnName = dataSource == null
                ? attr.getName()
                : DBUtils.getQuotedIdentifier(dataSource, attr.getName());
            String op = selectedOperator;
            String rawValue = currentValue;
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
         * Toggle connector visibility based on the row's position. The trailing buttons no
         * longer exist on GROUP_OPEN (they're null) and are always shown when present, so only
         * the connector label needs explicit show/hide here.
         */
        void updateRoleVisibility(boolean isLastInList, boolean nextIsClose) {
            if (connectorLabel == null) return;
            boolean showConnector;
            if (isLastInList) {
                showConnector = false;
            } else if (nextIsClose) {
                showConnector = false;
            } else {
                showConnector = true;
            }
            GridData gd = (GridData) connectorLabel.getLayoutData();
            gd.exclude = !showConnector;
            connectorLabel.setVisible(showConnector);
        }

        void reset() {
            enabled.setSelection(true);
            if (kind == RowKind.CONDITION) {
                List<DBDAttributeBinding> attrs = getVisibleAttributes();
                selectedColumnName = attrs.isEmpty() ? "" : attrs.get(0).getName();
                if (columnLabel != null) columnLabel.setText(selectedColumnName);
                selectedOperator = OPERATORS[DEFAULT_OPERATOR_INDEX];
                if (operatorLabel != null) operatorLabel.setText(selectedOperator);
                currentValue = "";
                if (valueLabel != null) valueLabel.setText("<?>");
            }
            currentConnector = CONNECTORS[0];
            if (connectorLabel != null) connectorLabel.setText(currentConnector);
            if (negated) {
                toggleNegator();
            }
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
