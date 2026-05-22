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
import org.eclipse.swt.events.SelectionListener;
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
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIIcon;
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

    @NotNull
    private final ResultSetViewer viewer;

    private final ToolItem filterToggle;
    private final ToolItem sortToggle;
    private final ToolBar headerToolbar;

    private final Composite conditionsArea;
    private final Composite rowsHost;
    private final Composite footerRow;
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

    private void selectRow(@NotNull ConditionRow row) {
        if (selectedRow == row) {
            return;
        }
        if (selectedRow != null && !selectedRow.enabled.isDisposed()) {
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

        // Conditions area — hidden by default. Toggling the Filter button shows it.
        conditionsArea = new Composite(this, SWT.NONE);
        GridData condGd = new GridData(GridData.FILL_HORIZONTAL);
        condGd.exclude = true;
        conditionsArea.setLayoutData(condGd);
        conditionsArea.setVisible(false);
        GridLayout condLayout = new GridLayout(1, false);
        condLayout.marginHeight = 2;
        condLayout.marginWidth = 2;
        condLayout.verticalSpacing = 2;
        conditionsArea.setLayout(condLayout);

        rowsHost = new Composite(conditionsArea, SWT.NONE);
        rowsHost.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        GridLayout rowsLayout = new GridLayout(7, false);
        rowsLayout.marginHeight = 0;
        rowsLayout.marginWidth = 0;
        rowsLayout.verticalSpacing = 1;
        rowsLayout.horizontalSpacing = 2;
        rowsHost.setLayout(rowsLayout);

        // Footer — left-aligned cluster: [↑] [↓] [✓ Apply]
        // Reset has been removed: the per-row ✕ button + the "is null/not null" operators
        // cover the same use case, so a dedicated Reset just adds visual noise.
        footerRow = new Composite(conditionsArea, SWT.NONE);
        footerRow.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        GridLayout footerLayout = new GridLayout(3, false);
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


        // Highlight color for the focused condition row. Matches the #e6f0f7 Tree/Table
        // selection accent set in e4-dbeaver_prefstyle.css so the row blends with the rest
        // of the Navicat-toned workbench instead of using the system tooltip yellow.
        selectionBg = new org.eclipse.swt.graphics.Color(getDisplay(), new org.eclipse.swt.graphics.RGB(230, 240, 247));
        addDisposeListener(e -> {
            if (selectionBg != null && !selectionBg.isDisposed()) {
                selectionBg.dispose();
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
        getParent().getParent().layout(true, true);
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
        // Re-apply the physical insertion order in the host composite so the visual order matches
        // the list order. Moving each row to the bottom in list order is the simplest way to
        // re-stack without disposing & re-creating widgets.
        for (ConditionRow r : conditionRows) {
            r.moveBelow(null);
        }
        rebuildRowsLayout();
    }

    private void addConditionRow(@Nullable ConditionRow after) {
        ConditionRow row = new ConditionRow(rowsHost);
        int insertIndex = after == null ? conditionRows.size() : conditionRows.indexOf(after) + 1;
        conditionRows.add(insertIndex, row);
        rebuildRowsLayout();
    }

    private void removeConditionRow(@NotNull ConditionRow row) {
        if (conditionRows.size() <= 1) {
            // Keep at least one row visible; just blank it instead of removing.
            row.reset();
            return;
        }
        if (selectedRow == row) {
            // Stale-reference guard — without this, the next selectRow() call would
            // hit applyBackground on the disposed row's widgets and NPE.
            selectedRow = null;
        }
        conditionRows.remove(row);
        row.dispose();
        rebuildRowsLayout();
    }

    private void rebuildRowsLayout() {
        // The trailing row owns the [+] button; intermediate rows show the [×] button.
        for (int i = 0; i < conditionRows.size(); i++) {
            conditionRows.get(i).updateRoleVisibility(i == conditionRows.size() - 1, conditionRows.size() > 1);
        }
        rowsHost.layout(true, true);
        getParent().getParent().layout(true, true);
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
        StringBuilder sb = new StringBuilder();
        DBPDataSource dataSource = viewer.getDataSource();
        // The connector on row N joins row N to row N+1 (Navicat semantics: the connector
        // displayed at the END of a row chains it to the NEXT row). When we serialize, we
        // therefore need to remember the previous emitted row's connector and prepend it
        // before the next emitted fragment.
        String pendingConnector = null;
        for (ConditionRow row : conditionRows) {
            if (!row.enabled.getSelection() || row.selectedAttr() == null) {
                continue;
            }
            String fragment = row.buildFragment(dataSource);
            if (CommonUtils.isEmpty(fragment)) {
                continue;
            }
            if (pendingConnector != null) {
                sb.append(" ").append(pendingConnector).append(" ");
            }
            sb.append(fragment);
            pendingConnector = row.connector.getText();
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
     * One row in the condition list: enable checkbox + column dropdown + operator dropdown
     * + value text + connector + per-row buttons.
     */
    private class ConditionRow {

        private final Button enabled;
        private final Combo column;
        private final Combo operator;
        private final Text value;
        private final Combo connector;
        private final Button addBtn;
        private final Button removeBtn;

        ConditionRow(@NotNull Composite parent) {
            enabled = new Button(parent, SWT.CHECK);
            enabled.setSelection(true);
            enabled.setLayoutData(new GridData(GridData.VERTICAL_ALIGN_CENTER));

            column = new Combo(parent, SWT.READ_ONLY | SWT.DROP_DOWN);
            column.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));
            refreshColumns();

            operator = new Combo(parent, SWT.READ_ONLY | SWT.DROP_DOWN);
            for (String op : OPERATORS) {
                operator.add(op);
            }
            operator.select(DEFAULT_OPERATOR_INDEX);
            operator.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));
            operator.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> updateValueEnablement()));

            value = new Text(parent, SWT.BORDER);
            value.setMessage("<?>");
            // Fixed-width value field so condition rows stay compact (Navicat-like) instead of
            // stretching across the entire panel width. Users can still type long values; the
            // widget scrolls horizontally.
            GridData valueGd = new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING);
            valueGd.widthHint = 180;
            value.setLayoutData(valueGd);

            connector = new Combo(parent, SWT.READ_ONLY | SWT.DROP_DOWN);
            for (String c : CONNECTORS) {
                connector.add(c);
            }
            connector.select(0);
            connector.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));

            // Clean glyph-style icons (just "+" / "✕" shapes, no extra decoration).
            GridData addGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
            addGd.widthHint = 22;
            addGd.heightHint = 22;
            addBtn = new Button(parent, SWT.PUSH);
            addBtn.setImage(DBeaverIcons.getImage(UIIcon.ADD));
            addBtn.setLayoutData(addGd);
            addBtn.setToolTipText("Add another condition");
            addBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> addConditionRow(this)));

            GridData removeGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
            removeGd.widthHint = 22;
            removeGd.heightHint = 22;
            removeBtn = new Button(parent, SWT.PUSH);
            removeBtn.setImage(DBeaverIcons.getImage(UIIcon.CLOSE));
            removeBtn.setLayoutData(removeGd);
            removeBtn.setToolTipText("Remove this condition");
            removeBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> removeConditionRow(this)));

            // Track which row is "selected" for the footer ↑/↓ buttons. Any focus or click on
            // the row's controls marks it as the move target AND visually highlights the row.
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

        void applyBackground(@Nullable org.eclipse.swt.graphics.Color bg) {
            // Combos render best with their default background, so highlight only the editable
            // checkbox + value text; the selection still reads as a horizontal band.
            if (!enabled.isDisposed()) enabled.setBackground(bg);
            if (!value.isDisposed()) value.setBackground(bg);
        }

        private void updateValueEnablement() {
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
            int idx = column.getSelectionIndex();
            List<DBDAttributeBinding> attrs = getVisibleAttributes();
            return idx >= 0 && idx < attrs.size() ? attrs.get(idx) : null;
        }

        @NotNull
        String buildFragment(@Nullable DBPDataSource dataSource) {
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
            enabled.moveBelow(before);
            column.moveBelow(before);
            operator.moveBelow(before);
            value.moveBelow(before);
            connector.moveBelow(before);
            addBtn.moveBelow(before);
            removeBtn.moveBelow(before);
        }

        void updateRoleVisibility(boolean isLast, boolean canRemove) {
            addBtn.setVisible(isLast);
            removeBtn.setVisible(canRemove);
            // Hide connector on the last row (no row to connect to after it).
            connector.setVisible(!isLast);
        }

        void reset() {
            enabled.setSelection(true);
            if (column.getItemCount() > 0) {
                column.select(0);
            }
            operator.select(DEFAULT_OPERATOR_INDEX);
            value.setText("");
            connector.select(0);
        }

        void dispose() {
            enabled.dispose();
            column.dispose();
            operator.dispose();
            value.dispose();
            connector.dispose();
            addBtn.dispose();
            removeBtn.dispose();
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

}
