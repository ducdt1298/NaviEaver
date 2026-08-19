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

import org.eclipse.jface.fieldassist.IContentProposal;
import org.eclipse.jface.fieldassist.IContentProposalProvider;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.*;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPAdaptable;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBPEvaluationContext;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.data.DBDAttributeBinding;
import org.jkiss.dbeaver.model.data.DBDAttributeConstraint;
import org.jkiss.dbeaver.model.data.DBDDataFilter;
import org.jkiss.dbeaver.model.sql.SQLQueryContainer;
import org.jkiss.dbeaver.model.sql.SQLScriptElement;
import org.jkiss.dbeaver.model.sql.format.SQLFormatUtils;
import org.jkiss.dbeaver.model.struct.DBSDataContainer;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIIcon;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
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
    // Package-default so the extracted ConditionRow + FilterWhereClauseBuilder can read it.
    static final String[] OPERATORS = {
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
    static final int DEFAULT_OPERATOR_INDEX = 6; // "contains"
    static final String[] CONNECTORS = {"and", "or"};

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
     * Package-default so the extracted {@link ConditionRow} + {@link FilterWhereClauseBuilder}
     * can reference it.
     */
    enum RowKind { CONDITION, GROUP_OPEN, GROUP_CLOSE }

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
    private org.eclipse.swt.graphics.Color defaultBg;
    // The Navicat-style palette is NOT allocated here any more: it comes from the theme colour
    // registry via ResultSetThemeSettings, so the panel follows the active theme (light / dark).
    // Registry colours are owned by JFace - never dispose them.
    // Navicat-style `+` and `()+` glyph icons. Pixel-traced from a 200% Navicat screenshot;
    // PNG sources at icons/filter/. Loaded once, shared across every ConditionRow.
    @Nullable private org.eclipse.swt.graphics.Image addGlyphImage;
    @Nullable private org.eclipse.swt.graphics.Image groupGlyphImage;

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

    // Sort-panel context menu (parallel to rowMenu but for SortRow).
    @Nullable private Menu sortRowMenu;
    @Nullable private SortRow contextSortRow;
    private MenuItem mSortInsert;
    private MenuItem mSortDelete;
    private MenuItem mSortClearAll;

    void selectRow(@NotNull ConditionRow row) {
        if (selectedRow == row) {
            return;
        }
        if (selectedRow != null && !selectedRow.rowComposite.isDisposed()) {
            selectedRow.applyBackground(defaultBg);
        }
        selectedRow = row;
        selectedRow.applyBackground(rowSelectionBackground());
    }

    // Package-private accessors used by the extracted ConditionRow / SortRow classes.
    @Nullable Menu rowMenu() { return rowMenu; }
    @Nullable org.eclipse.swt.graphics.Color parenColor() { return ResultSetThemeSettings.instance.filterParenForeground; }
    @Nullable org.eclipse.swt.graphics.Color fieldColor() { return ResultSetThemeSettings.instance.filterFieldForeground; }
    @Nullable org.eclipse.swt.graphics.Color operatorColor() { return ResultSetThemeSettings.instance.filterOperatorForeground; }
    @Nullable org.eclipse.swt.graphics.Color valueColor() { return ResultSetThemeSettings.instance.filterValueForeground; }
    @Nullable org.eclipse.swt.graphics.Color placeholderColor() { return ResultSetThemeSettings.instance.filterPlaceholderForeground; }
    @Nullable org.eclipse.swt.graphics.Color disabledColor() { return ResultSetThemeSettings.instance.filterDisabledForeground; }
    @Nullable org.eclipse.swt.graphics.Color dangerColor() { return ResultSetThemeSettings.instance.filterDangerForeground; }

    /**
     * The panel surface colour - white in the light theme, graphite in dark. Replaces the
     * {@code SWT.COLOR_WHITE} literals this panel and its rows used to paint themselves with.
     * Falls back to the widget background if the theme id somehow is not registered.
     */
    @NotNull org.eclipse.swt.graphics.Color panelBackground() {
        org.eclipse.swt.graphics.Color color = ResultSetThemeSettings.instance.filterPanelBackground;
        return color != null ? color : getDisplay().getSystemColor(SWT.COLOR_WIDGET_BACKGROUND);
    }

    @NotNull
    private org.eclipse.swt.graphics.Color rowSelectionBackground() {
        org.eclipse.swt.graphics.Color color = ResultSetThemeSettings.instance.filterRowSelectionBackground;
        return color != null ? color : getDisplay().getSystemColor(SWT.COLOR_LIST_SELECTION);
    }

    @NotNull
    private org.eclipse.swt.graphics.Color dragHandleBackground() {
        org.eclipse.swt.graphics.Color color = ResultSetThemeSettings.instance.filterDragHandleBackground;
        return color != null ? color : getDisplay().getSystemColor(SWT.COLOR_WIDGET_NORMAL_SHADOW);
    }

    @Nullable org.eclipse.swt.graphics.Image addGlyphImage() { return addGlyphImage; }
    @Nullable org.eclipse.swt.graphics.Image groupGlyphImage() { return groupGlyphImage; }

    /** Read-only view of the condition-rows list — used by {@link ConditionRow#applyGroupCascadeFromOpen} to walk between bracket pairs. */
    @NotNull List<ConditionRow> conditionRows() { return conditionRows; }

    /** Called by {@link ConditionRow}'s MenuDetect listener — captures the row + selects it. */
    void onRowMenuDetected(@NotNull ConditionRow row) {
        contextRow = row;
        selectRow(row);
    }

    // Sort-row context menu accessors — parallel to the condition-row ones.
    @Nullable Menu sortRowMenu() { return sortRowMenu; }

    void onSortRowMenuDetected(@NotNull SortRow row) {
        contextSortRow = row;
        selectSortRow(row);
    }

    @Nullable
    private SortRow liveContextSortRow() {
        if (contextSortRow == null) return null;
        if (contextSortRow.enabled.isDisposed()) {
            contextSortRow = null;
            return null;
        }
        return contextSortRow;
    }

    /**
     * Create a 19×14 Canvas button that draws a pixel-perfect Navicat glyph image. Shared by
     * {@link ConditionRow} (`+` and `()+` buttons) and {@link SortRow} (`+` button) — the `+`
     * button is IDENTICAL across both panels by construction (same PNG, same Canvas creation
     * logic, same dimensions).
     */
    @NotNull
    static org.eclipse.swt.widgets.Canvas createGlyphButton(
        @NotNull Composite parent,
        @Nullable org.eclipse.swt.graphics.Image glyph,
        @NotNull org.eclipse.swt.graphics.Color parentBg,
        @NotNull String tooltip,
        @NotNull Runnable onClick
    ) {
        org.eclipse.swt.widgets.Canvas btn = new org.eclipse.swt.widgets.Canvas(parent, SWT.NONE);
        btn.setBackground(parentBg);
        btn.setToolTipText(tooltip);
        btn.setCursor(btn.getDisplay().getSystemCursor(SWT.CURSOR_HAND));
        GridData gd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
        gd.widthHint = 19;
        gd.heightHint = 14;
        btn.setLayoutData(gd);
        btn.addPaintListener(e -> {
            if (glyph == null || glyph.isDisposed()) return;
            e.gc.drawImage(glyph, 0, 0);
        });
        btn.addListener(SWT.MouseDown, ev -> {
            if (ev.button == 1) onClick.run();
        });
        return btn;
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

        // Panel surface at the root. INHERIT_DEFAULT (NOT INHERIT_FORCE) so widgets that
        // intentionally set their own colour (like the resize Sash with a gray divider)
        // keep that colour — INHERIT_FORCE would override sash.setBackground(gray) and make
        // the sash invisible against the surrounding surface.
        // For widgets that don't explicitly setBackground (margins, gaps, ToolBar's blank
        // area), INHERIT_DEFAULT propagates the surface colour from `this`.
        org.eclipse.swt.graphics.Color surface = panelBackground();
        setBackground(surface);
        setBackgroundMode(SWT.INHERIT_DEFAULT);
        // The editor-wide CSS rule `#org-eclipse-e4-ui-compatibility-editor Composite`
        // forces the workspace background on every Composite inside the editor — it overrides Java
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
        headerToolbar.setBackground(surface);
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
        conditionsArea = new Composite(this, SWT.NONE);
        conditionsArea.setBackgroundMode(SWT.INHERIT_FORCE);
        conditionsArea.setBackground(surface);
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
        // when deeply nested groups push content beyond the viewport. The scrollable panel takes
        // the same surface colour (matches the DDL preview / Navicat look-and-feel).
        rowsScroll = new ScrolledComposite(conditionsArea, SWT.H_SCROLL | SWT.V_SCROLL);
        rowsScroll.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        rowsScroll.setExpandHorizontal(true);
        rowsScroll.setExpandVertical(true);
        rowsScroll.setBackground(surface);

        rowsHost = new Composite(rowsScroll, SWT.NONE);
        // INHERIT_FORCE so every descendant Composite (rowComposite + any sub-composites) gets
        // the surface colour — INHERIT_DEFAULT only cascades one level on some platforms.
        rowsHost.setBackgroundMode(SWT.INHERIT_FORCE);
        rowsHost.setBackground(surface);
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
        footerRow.setBackground(surface);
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


        // Glyph icons. Looked up via the bundle URL — keeps the lookup independent of any
        // class-loader resource quirks under p2/Tycho.
        org.osgi.framework.Bundle ourBundle = org.osgi.framework.FrameworkUtil.getBundle(ResultSetFilterPanel.class);
        if (ourBundle != null) {
            java.net.URL addUrl = org.eclipse.core.runtime.FileLocator.find(
                ourBundle, new org.eclipse.core.runtime.Path("icons/filter/filter-add.png"), null);
            java.net.URL grpUrl = org.eclipse.core.runtime.FileLocator.find(
                ourBundle, new org.eclipse.core.runtime.Path("icons/filter/filter-group-add.png"), null);
            if (addUrl != null) {
                try { addGlyphImage = org.eclipse.jface.resource.ImageDescriptor.createFromURL(addUrl).createImage(); }
                catch (Exception ex) { log.debug("Could not load filter-add.png", ex); }
            }
            if (grpUrl != null) {
                try { groupGlyphImage = org.eclipse.jface.resource.ImageDescriptor.createFromURL(grpUrl).createImage(); }
                catch (Exception ex) { log.debug("Could not load filter-group-add.png", ex); }
            }
        }
        addDisposeListener(e -> {
            if (addGlyphImage != null && !addGlyphImage.isDisposed()) addGlyphImage.dispose();
            if (groupGlyphImage != null && !groupGlyphImage.isDisposed()) groupGlyphImage.dispose();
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
        // Each SortRow owns its own rowComposite (so the selection highlight spans a continuous
        // band, just like ConditionRow). The host has 1 column — each row is one rowComposite.
        GridLayout sortRowsLayout = new GridLayout(1, false);
        sortRowsLayout.marginHeight = 0;
        sortRowsLayout.marginWidth = 0;
        sortRowsLayout.verticalSpacing = 1;
        sortRowsLayout.horizontalSpacing = 0;
        sortRowsHost.setLayout(sortRowsLayout);

        // Sort context menu (Insert / Delete / Clear All) — built before the first SortRow
        // so its constructor can attach the menuDetect listener.
        createSortRowMenu();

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
        // The colour is a theme colour, not SWT.COLOR_WIDGET_NORMAL_SHADOW: the system shadow
        // follows the OS palette, which would leave the divider invisible on a dark surface.
        resizeSash = new Composite(this, SWT.NO_FOCUS);
        resizeSash.setData("org.eclipse.e4.ui.css.id", "navieaver-filter-panel-drag-handle");
        // Triple-layer defense to guarantee the divider is visible:
        //  1. Java setBackground — survives e4 CSS engine quirks
        //  2. PaintListener — explicitly fills the client area on every paint, can't be
        //     overridden by parent INHERIT_FORCE/DEFAULT cascade or theme reapplication
        //  3. CSS rule #navieaver-filter-panel-drag-handle in e4-dbeaver_prefstyle.css
        resizeSash.setBackground(dragHandleBackground());
        resizeSash.addPaintListener(e -> {
            org.eclipse.swt.graphics.Rectangle r = resizeSash.getClientArea();
            e.gc.setBackground(dragHandleBackground());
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

        // Switching theme (Preferences > General > Appearance) refreshes the registry, but the
        // colours already handed to widgets are stale Color instances. Re-paint on change; the
        // listener unregisters itself when this panel is disposed.
        // Deferred with asyncExec on purpose: the theme manager fires one event per colour id in
        // no guaranteed order, so refreshing inline could read half-updated fields.
        ResultSetThemeSettings.instance.addPropertyListener(
            ThemeConstants.COLOR_FILTER_PANEL_BACKGROUND,
            p -> UIUtils.asyncExec(this::refreshThemeColors),
            this);
    }

    /**
     * Re-apply every colour this panel paints itself with. Called when the theme changes - the
     * per-row styling is delegated to the same {@code applyEnabledStyle} / {@code applyBackground}
     * methods the rows use normally, so there is only one definition of each row's look.
     */
    private void refreshThemeColors() {
        if (isDisposed()) {
            return;
        }
        org.eclipse.swt.graphics.Color surface = panelBackground();
        setBackground(surface);
        headerToolbar.setBackground(surface);
        conditionsArea.setBackground(surface);
        rowsScroll.setBackground(surface);
        rowsHost.setBackground(surface);
        footerRow.setBackground(surface);
        resizeSash.setBackground(dragHandleBackground());
        for (ConditionRow row : conditionRows) {
            row.applyBackground(row == selectedRow ? rowSelectionBackground() : defaultBg);
            row.applyEnabledStyle();
        }
        for (SortRow row : sortRows) {
            row.applyBackground(row == selectedSortRow ? rowSelectionBackground() : defaultBg);
            row.applyEnabledStyle();
        }
        redraw();
    }

    /**
     * NaviEaver: applied once when a tab is restored after a restart. Kept separate from the
     * toggle handlers so restoring never fires the side effects of a user click.
     */
    void restorePanelState(boolean filterOpen, boolean sortOpen) {
        if (filterOpen) {
            setConditionsVisible(true);
        }
        if (sortOpen) {
            setSortVisible(true);
        }
    }

    private void setConditionsVisible(boolean visible) {
        conditionsVisible = visible;
        viewer.setFilterPanelsState(conditionsVisible, sortVisible);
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

        // Initial rect spans whichever areas are visible (filter, sort, or both). Compute the
        // union so the rubber-band visually represents the total resizable height — without
        // this the user sees the outline only around the filter even when the sort area below
        // is the one being affected.
        Rectangle filterRect = conditionsVisible ? conditionsArea.getBounds() : null;
        Rectangle sortRect = sortVisible ? sortArea.getBounds() : null;
        Rectangle unionInThis;
        if (filterRect != null && sortRect != null) {
            int top = Math.min(filterRect.y, sortRect.y);
            int bottom = Math.max(filterRect.y + filterRect.height, sortRect.y + sortRect.height);
            int left = Math.min(filterRect.x, sortRect.x);
            int width = Math.max(filterRect.width, sortRect.width);
            unionInThis = new Rectangle(left, top, width, bottom - top);
        } else if (filterRect != null) {
            unionInThis = filterRect;
        } else if (sortRect != null) {
            unionInThis = sortRect;
        } else {
            return;  // nothing visible to resize
        }

        Point topLeftDisp = this.toDisplay(unionInThis.x, unionInThis.y);
        Point topLeftMain = mainPanel.toControl(topLeftDisp);
        Rectangle initial = new Rectangle(topLeftMain.x, topLeftMain.y, unionInThis.width, unionInThis.height);

        Tracker tracker = new Tracker(mainPanel, SWT.RESIZE | SWT.DOWN);
        tracker.setStippled(true);
        tracker.setRectangles(new Rectangle[]{initial});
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
            int newTotalHeight = Math.max(result.height, MIN_FILTER_HEIGHT_PX);

            // Distribute the new height. The sort area takes its natural preferred height
            // (compact — usually a few rows) and the filter area absorbs the rest. When only
            // sort is visible, the sort area itself gets a heightHint so the drag has an effect.
            if (conditionsVisible) {
                int sortPref = sortVisible ? sortArea.computeSize(SWT.DEFAULT, SWT.DEFAULT).y : 0;
                int filterHeight = Math.max(MIN_FILTER_HEIGHT_PX, newTotalHeight - sortPref);
                GridData cg = (GridData) conditionsArea.getLayoutData();
                cg.heightHint = filterHeight;
            } else if (sortVisible) {
                GridData sg = (GridData) sortArea.getLayoutData();
                sg.heightHint = newTotalHeight;
            }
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

    void addConditionRow(@Nullable ConditionRow after) {
        insertRow(after, RowKind.CONDITION);
    }

    private ConditionRow insertRow(@Nullable ConditionRow after, @NotNull RowKind kind) {
        ConditionRow row = new ConditionRow(this, rowsHost, kind);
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
    void wrapInGroup(@NotNull ConditionRow target) {
        if (target.kind != RowKind.CONDITION) {
            return;
        }
        int idx = conditionRows.indexOf(target);
        if (idx < 0) {
            return;
        }
        ConditionRow open = new ConditionRow(this, rowsHost, RowKind.GROUP_OPEN);
        ConditionRow close = new ConditionRow(this, rowsHost, RowKind.GROUP_CLOSE);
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
        // Capture the index BEFORE remove, so we can pick the adjacent row to re-select
        // and keep the `+` button anchored (otherwise the user loses visual feedback and
        // subsequent actions have no target row).
        int removedIdx = conditionRows.indexOf(row);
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
                // If removing this row left an enclosing group empty, drop the markers too.
                // Otherwise the UI shows orphan `(` `)` pairs with nothing inside.
                removeEmptyGroups();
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
        clearContextIfDisposed();
        rebuildRowsLayout();
        reselectAfterDelete(removedIdx);
    }

    /**
     * Drop any group whose OPEN/CLOSE markers enclose zero CONDITION rows. Called after a
     * CONDITION row is removed — without this an inner group can become orphaned `( )`
     * with no condition between the markers. The WHERE-clause builder already skips empty
     * groups (markerActive is false), but they remain as visual noise. Iterate until no
     * more empties found so we also clean up groups that became empty as a side effect of
     * removing inner groups.
     */
    private void removeEmptyGroups() {
        boolean changed;
        do {
            changed = false;
            java.util.Deque<Integer> stack = new java.util.ArrayDeque<>();
            for (int i = 0; i < conditionRows.size(); i++) {
                ConditionRow r = conditionRows.get(i);
                if (r.kind == RowKind.GROUP_OPEN) {
                    stack.push(i);
                } else if (r.kind == RowKind.GROUP_CLOSE && !stack.isEmpty()) {
                    int openIdx = stack.pop();
                    boolean hasCondition = false;
                    for (int j = openIdx + 1; j < i; j++) {
                        if (conditionRows.get(j).kind == RowKind.CONDITION) {
                            hasCondition = true;
                            break;
                        }
                    }
                    if (!hasCondition) {
                        ConditionRow open = conditionRows.get(openIdx);
                        ConditionRow close = r;
                        if (selectedRow == open || selectedRow == close) selectedRow = null;
                        conditionRows.remove(close);
                        close.dispose();
                        conditionRows.remove(open);
                        open.dispose();
                        changed = true;
                        break;
                    }
                }
            }
        } while (changed);
    }

    /** Clear {@link #contextRow} if it points to a disposed widget — defensive against stale state. */
    private void clearContextIfDisposed() {
        if (contextRow != null && contextRow.rowComposite.isDisposed()) {
            contextRow = null;
        }
    }

    /**
     * After removing a row, pick the row that occupies the freed slot (or the last remaining
     * row if the deleted one was at the end) and select it. Keeps the visual highlight live
     * and gives subsequent menu actions a sensible anchor.
     */
    private void reselectAfterDelete(int removedIdx) {
        if (conditionRows.isEmpty()) return;
        int idx = Math.min(removedIdx, conditionRows.size() - 1);
        if (idx < 0) idx = 0;
        ConditionRow target = conditionRows.get(idx);
        // Prefer a CONDITION row over a bracket marker for selection — markers are
        // visual noise as a selection target.
        if (target.kind != RowKind.CONDITION) {
            for (int i = idx + 1; i < conditionRows.size(); i++) {
                if (conditionRows.get(i).kind == RowKind.CONDITION) { target = conditionRows.get(i); break; }
            }
        }
        if (!target.rowComposite.isDisposed()) {
            selectRow(target);
        }
    }

    private int countConditions() {
        int n = 0;
        for (ConditionRow r : conditionRows) {
            if (r.kind == RowKind.CONDITION) n++;
        }
        return n;
    }

    /**
     * Recalculate per-row depth (from group nesting), apply indent, and update which widgets
     * are visible per row (connectors elided next to parens, etc.).
     */
    private void rebuildRowsLayout() {
        int n = conditionRows.size();
        // 1. Depth recalculation: scan once, track open-paren count.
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
        // 2. Per-row visibility — connector elision only.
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

    /**
     * Read {@link #contextRow} only if it still points at a live widget. Disposed-row guard:
     * even though menuDetect refreshes contextRow on every right-click, a stale reference can
     * survive between right-click and menu-item activation if some other path fired in between.
     */
    @Nullable
    private ConditionRow liveContextRow() {
        if (contextRow == null) return null;
        if (contextRow.rowComposite.isDisposed()) {
            contextRow = null;
            return null;
        }
        return contextRow;
    }

    private void createRowMenu() {
        rowMenu = new Menu(rowsHost);

        mInsert = new MenuItem(rowMenu, SWT.PUSH);
        mInsert.setText("Insert");
        mInsert.addListener(SWT.Selection, e -> {
            ConditionRow r = liveContextRow();
            if (r != null) addConditionRow(r);
        });

        new MenuItem(rowMenu, SWT.SEPARATOR);

        mDelete = new MenuItem(rowMenu, SWT.PUSH);
        mDelete.setText("Delete");
        mDelete.addListener(SWT.Selection, e -> {
            ConditionRow r = liveContextRow();
            if (r != null) removeConditionRow(r);
        });

        mDeleteBracket = new MenuItem(rowMenu, SWT.PUSH);
        mDeleteBracket.setText("Delete Bracket");
        mDeleteBracket.addListener(SWT.Selection, e -> {
            ConditionRow r = liveContextRow();
            if (r != null) unwrapGroup(r);
        });

        mDeleteBracketAndConditions = new MenuItem(rowMenu, SWT.PUSH);
        mDeleteBracketAndConditions.setText("Delete Bracket and Conditions");
        mDeleteBracketAndConditions.addListener(SWT.Selection, e -> {
            ConditionRow r = liveContextRow();
            if (r != null) removeGroupCascade(r);
        });

        new MenuItem(rowMenu, SWT.SEPARATOR);

        mClearAll = new MenuItem(rowMenu, SWT.PUSH);
        mClearAll.setText("Clear All");
        mClearAll.addListener(SWT.Selection, e -> clearAllConditions());

        new MenuItem(rowMenu, SWT.SEPARATOR);

        mGroupWithBracket = new MenuItem(rowMenu, SWT.PUSH);
        mGroupWithBracket.setText("Group with Bracket");
        mGroupWithBracket.addListener(SWT.Selection, e -> {
            ConditionRow r = liveContextRow();
            if (r != null) wrapInGroup(r);
        });

        mToggleNegator = new MenuItem(rowMenu, SWT.PUSH);
        mToggleNegator.setText("Toggle Negator");
        mToggleNegator.addListener(SWT.Selection, e -> {
            ConditionRow r = liveContextRow();
            if (r != null) r.toggleNegator();
        });

        rowMenu.addListener(SWT.Show, e -> updateMenuItemEnablement());
    }

    private void updateMenuItemEnablement() {
        ConditionRow r = liveContextRow();
        boolean haveContext = r != null;
        boolean isCondition = haveContext && r.kind == RowKind.CONDITION;
        boolean isBracket = haveContext && r.kind != RowKind.CONDITION;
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
        int openIdx = conditionRows.indexOf(open);
        if (selectedRow == open || selectedRow == close) selectedRow = null;
        conditionRows.remove(open); open.dispose();
        conditionRows.remove(close); close.dispose();
        clearContextIfDisposed();
        rebuildRowsLayout();
        reselectAfterDelete(Math.max(openIdx, 0));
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
        clearContextIfDisposed();
        if (countConditions() == 0) {
            addConditionRow(null);
        } else {
            rebuildRowsLayout();
            reselectAfterDelete(openIdx);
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
        new FilterSqlPreviewDialog(getShell(), viewer, buildFullPreviewSQL()).open();
    }

    /**
     * Build the full SELECT preview that mirrors what the data filter would run.
     * Falls back to "&lt;table&gt;" when the container has no name, and to the bare WHERE clause
     * when there's no data source to format against.
     */
    @NotNull
    private String buildFullPreviewSQL() {
        String where = FilterWhereClauseBuilder.buildWhereClause(conditionRows, viewer.getDataSource());
        DBPDataSource ds = viewer.getDataSource();
        String orderBy = buildOrderByClause(ds);
        DBSDataContainer container = viewer.getDataContainer();
        String fromClause = buildPreviewFromClause(container);
        StringBuilder raw = new StringBuilder("SELECT *\nFROM ").append(fromClause);
        if (!CommonUtils.isEmpty(where)) {
            raw.append("\nWHERE ").append(where);
        }
        if (!CommonUtils.isEmpty(orderBy)) {
            raw.append("\nORDER BY ").append(orderBy);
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

    // Mirrors the dedupe + first-occurrence behavior of the actual Apply path
    // (sortRows loop earlier in this class) so the preview reflects what would run.
    @NotNull
    private String buildOrderByClause(@Nullable DBPDataSource ds) {
        java.util.Set<DBDAttributeBinding> seen = new java.util.HashSet<>();
        StringBuilder sb = new StringBuilder();
        for (SortRow row : sortRows) {
            if (!row.enabled.getSelection()) continue;
            DBDAttributeBinding attr = row.selectedAttr();
            if (attr == null) continue;
            if (!seen.add(attr)) continue;
            String col = ds == null ? attr.getName() : DBUtils.getQuotedIdentifier(ds, attr.getName());
            if (sb.length() > 0) sb.append(", ");
            sb.append(col);
            if (row.descending) sb.append(" DESC");
        }
        return sb.toString();
    }

    // For SQL-editor-sourced result sets (SQLQueryDataContainer), getName() returns the raw query
    // text; passing it through DBUtils.getObjectFullName() would dialect-quote the whole statement
    // as one identifier. Mirror the engine's runtime path (StandardSQLDialectQueryGenerator
    // .getWrappedFilterQuery — alias z_q) so the preview is valid, executable SQL.
    @NotNull
    private String buildPreviewFromClause(@Nullable DBSDataContainer container) {
        if (container == null) {
            return "<table>";
        }
        if (container instanceof SQLQueryContainer queryContainer) {
            SQLScriptElement query = queryContainer.getQuery();
            if (query != null) {
                String queryText = query.getOriginalText();
                if (!CommonUtils.isEmpty(queryText)) {
                    return "(\n" + queryText + "\n) z_q";
                }
            }
        }
        return DBUtils.getObjectFullName(container, DBPEvaluationContext.DML);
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
        String where = FilterWhereClauseBuilder.buildWhereClause(conditionRows, viewer.getDataSource());
        DBDDataFilter newFilter = new DBDDataFilter(viewer.getModel().getDataFilter());
        // Clear per-attribute criteria so the raw WHERE we just built is the only filter.
        for (DBDAttributeConstraint c : newFilter.getConstraints()) {
            c.setCriteria(null);
        }
        newFilter.setWhere(CommonUtils.isEmpty(where) ? null : where);
        viewer.setDataFilter(newFilter, true);
    }

    @NotNull
    List<DBDAttributeBinding> getVisibleAttributes() {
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
        return FilterWhereClauseBuilder.buildWhereClause(conditionRows, viewer.getDataSource());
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

    // ConditionRow, SortRow, FilterSqlPreviewDialog, FilterWhereClauseBuilder are now top-level
    // package-private classes in this same package — see the matching .java files.

    // ================================================================================
    // Sort panel
    // ================================================================================

    private void setSortVisible(boolean visible) {
        sortVisible = visible;
        viewer.setFilterPanelsState(conditionsVisible, sortVisible);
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
                SortRow row = new SortRow(this, sortRowsHost);
                row.selectAttribute(c.getAttribute());
                row.setDescending(c.isOrderDescending());
                sortRows.add(row);
            }
            rebuildSortRowsLayout();
        }
    }

    void addSortRow(@Nullable SortRow after) {
        SortRow row = new SortRow(this, sortRowsHost);
        int insertIndex = after == null ? sortRows.size() : sortRows.indexOf(after) + 1;
        sortRows.add(insertIndex, row);
        rebuildSortRowsLayout();
    }

    void removeSortRow(@NotNull SortRow row) {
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
            sortRows.get(i).updateRoleVisibility(i == sortRows.size() - 1);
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

    void selectSortRow(@NotNull SortRow row) {
        if (selectedSortRow == row) return;
        if (selectedSortRow != null && !selectedSortRow.enabled.isDisposed()) {
            selectedSortRow.applyBackground(defaultBg);
        }
        selectedSortRow = row;
        selectedSortRow.applyBackground(rowSelectionBackground());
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
        // Dedupe: if user picks the same column in two sort rows, the second row would
        // silently overwrite the first via newFilter.getConstraint(attr) returning the same
        // constraint object — losing the first row's position. Keep only the FIRST occurrence
        // of each attribute (matches the visual order the user set).
        java.util.Set<DBDAttributeBinding> seen = new java.util.HashSet<>();
        int pos = 1;
        for (SortRow row : sortRows) {
            if (!row.enabled.getSelection()) continue;
            DBDAttributeBinding attr = row.selectedAttr();
            if (attr == null) continue;
            if (!seen.add(attr)) continue;
            DBDAttributeConstraint c = newFilter.getConstraint(attr);
            if (c == null) continue;
            c.setOrderPosition(pos++);
            c.setOrderDescending(row.descending);
        }
        viewer.setDataFilter(newFilter, true);
    }

    private void createSortRowMenu() {
        sortRowMenu = new Menu(sortRowsHost);

        mSortInsert = new MenuItem(sortRowMenu, SWT.PUSH);
        mSortInsert.setText("Insert");
        mSortInsert.addListener(SWT.Selection, e -> {
            SortRow r = liveContextSortRow();
            if (r != null) addSortRow(r);
        });

        mSortDelete = new MenuItem(sortRowMenu, SWT.PUSH);
        mSortDelete.setText("Delete");
        mSortDelete.addListener(SWT.Selection, e -> {
            SortRow r = liveContextSortRow();
            if (r != null) removeSortRow(r);
        });

        new MenuItem(sortRowMenu, SWT.SEPARATOR);

        mSortClearAll = new MenuItem(sortRowMenu, SWT.PUSH);
        mSortClearAll.setText("Clear All");
        mSortClearAll.addListener(SWT.Selection, e -> clearAllSortRows());

        sortRowMenu.addListener(SWT.Show, e -> updateSortMenuEnablement());
    }

    private void updateSortMenuEnablement() {
        SortRow r = liveContextSortRow();
        boolean haveContext = r != null;
        mSortInsert.setEnabled(haveContext);
        // Delete is meaningful only when more than one row exists — last row gets reset instead.
        mSortDelete.setEnabled(haveContext && sortRows.size() > 1);
        mSortClearAll.setEnabled(!sortRows.isEmpty());
    }

    private void clearAllSortRows() {
        for (SortRow r : new ArrayList<>(sortRows)) {
            r.dispose();
        }
        sortRows.clear();
        selectedSortRow = null;
        contextSortRow = null;
        addSortRow(null);
    }

}
