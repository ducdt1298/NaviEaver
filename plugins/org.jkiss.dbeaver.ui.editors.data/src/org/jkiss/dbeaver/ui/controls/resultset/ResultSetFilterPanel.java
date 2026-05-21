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
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.layout.RowLayout;
import org.eclipse.swt.widgets.*;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPAdaptable;
import org.jkiss.dbeaver.model.DBPDataKind;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.data.DBDAttributeBinding;
import org.jkiss.dbeaver.model.data.DBDDataFilter;
import org.jkiss.dbeaver.model.sql.SQLUtils;
import org.jkiss.dbeaver.model.struct.DBSDataContainer;
import org.jkiss.dbeaver.model.struct.DBSEntity;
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

    private static final String[] OPERATORS = {
        "=", "!=", "contains", "starts with", "ends with", ">", ">=", "<", "<=", "is null", "is not null"
    };
    private static final String[] CONNECTORS = {"and", "or"};

    @NotNull
    private final ResultSetViewer viewer;

    private final Label breadcrumb;
    private final Button filterToggle;
    private final Button clearBtn;
    private final Button refreshBtn;

    private final Composite conditionsArea;
    private final Composite rowsHost;
    private final Composite footerRow;
    private final Button applyBtn;
    private final Button resetBtn;
    private final Button moveUpBtn;
    private final Button moveDownBtn;

    private final List<ConditionRow> conditionRows = new ArrayList<>();
    private boolean conditionsVisible = false;
    private ConditionRow selectedForMove;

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

        GridLayout layout = new GridLayout(1, false);
        layout.marginHeight = 2;
        layout.marginWidth = 2;
        layout.verticalSpacing = 2;
        setLayout(layout);

        // Header row: breadcrumb (active source) + Filter toggle + Clear + Refresh.
        Composite headerRow = new Composite(this, SWT.NONE);
        headerRow.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        GridLayout headerLayout = new GridLayout(4, false);
        headerLayout.marginHeight = 0;
        headerLayout.marginWidth = 0;
        headerRow.setLayout(headerLayout);

        breadcrumb = new Label(headerRow, SWT.LEFT);
        breadcrumb.setText(ResultSetViewer.DEFAULT_QUERY_TEXT);
        breadcrumb.setLayoutData(new GridData(GridData.FILL_HORIZONTAL | GridData.VERTICAL_ALIGN_CENTER));

        filterToggle = new Button(headerRow, SWT.PUSH);
        filterToggle.setText("Filter ▼");
        filterToggle.setToolTipText("Show / hide the per-column filter editor");
        filterToggle.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> setConditionsVisible(!conditionsVisible)));

        clearBtn = new Button(headerRow, SWT.PUSH);
        clearBtn.setText("✕");
        clearBtn.setToolTipText("Clear all filter conditions");
        clearBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            conditionRows.forEach(ConditionRow::dispose);
            conditionRows.clear();
            addConditionRow(null);
            applyConditions();
        }));

        refreshBtn = new Button(headerRow, SWT.PUSH);
        refreshBtn.setText("↻");
        refreshBtn.setToolTipText("Refresh data");
        refreshBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            if (!viewer.isRefreshInProgress()) {
                viewer.refreshData(null);
            }
        }));

        // Conditions area — hidden by default. Toggling the Filter button shows it.
        conditionsArea = new Composite(this, SWT.NONE);
        GridData condGd = new GridData(GridData.FILL_HORIZONTAL);
        condGd.exclude = true;
        conditionsArea.setLayoutData(condGd);
        conditionsArea.setVisible(false);
        GridLayout condLayout = new GridLayout(1, false);
        condLayout.marginHeight = 4;
        condLayout.marginWidth = 4;
        condLayout.verticalSpacing = 4;
        conditionsArea.setLayout(condLayout);

        rowsHost = new Composite(conditionsArea, SWT.NONE);
        rowsHost.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        GridLayout rowsLayout = new GridLayout(7, false);
        rowsLayout.marginHeight = 0;
        rowsLayout.marginWidth = 0;
        rowsLayout.verticalSpacing = 2;
        rowsLayout.horizontalSpacing = 4;
        rowsHost.setLayout(rowsLayout);

        footerRow = new Composite(conditionsArea, SWT.NONE);
        footerRow.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        RowLayout footerLayout = new RowLayout(SWT.HORIZONTAL);
        footerLayout.center = true;
        footerLayout.spacing = 6;
        footerLayout.marginLeft = 0;
        footerLayout.marginTop = 2;
        footerRow.setLayout(footerLayout);

        moveUpBtn = new Button(footerRow, SWT.PUSH);
        moveUpBtn.setText("↑");
        moveUpBtn.setToolTipText("Move selected condition up");
        moveUpBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> moveSelected(-1)));

        moveDownBtn = new Button(footerRow, SWT.PUSH);
        moveDownBtn.setText("↓");
        moveDownBtn.setToolTipText("Move selected condition down");
        moveDownBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> moveSelected(1)));

        applyBtn = new Button(footerRow, SWT.PUSH);
        applyBtn.setText("✓ Apply");
        applyBtn.setToolTipText("Apply all enabled conditions to the result set");
        applyBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> applyConditions()));

        resetBtn = new Button(footerRow, SWT.PUSH);
        resetBtn.setText("Reset");
        resetBtn.setToolTipText("Remove all conditions and reload data");
        resetBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
            conditionRows.forEach(ConditionRow::dispose);
            conditionRows.clear();
            addConditionRow(null);
            applyConditions();
        }));

        // Always have at least one row so the user has somewhere to type.
        addConditionRow(null);

        // Legacy edit-control alias — exposed via getEditControl/filtersText for other code paths.
        filtersText = filterToggle;
    }

    private void setConditionsVisible(boolean visible) {
        conditionsVisible = visible;
        ((GridData) conditionsArea.getLayoutData()).exclude = !visible;
        conditionsArea.setVisible(visible);
        filterToggle.setText(visible ? "Filter ▲" : "Filter ▼");
        getParent().getParent().layout(true, true);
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
        conditionRows.remove(row);
        row.dispose();
        rebuildRowsLayout();
    }

    private void moveSelected(int delta) {
        if (selectedForMove == null) {
            return;
        }
        int idx = conditionRows.indexOf(selectedForMove);
        int newIdx = idx + delta;
        if (idx < 0 || newIdx < 0 || newIdx >= conditionRows.size()) {
            return;
        }
        conditionRows.remove(idx);
        conditionRows.add(newIdx, selectedForMove);
        // SWT widgets keep their physical insertion order, so rebuild via Composite tab order.
        for (ConditionRow r : conditionRows) {
            r.moveAbove(null);
        }
        for (int i = conditionRows.size() - 1; i >= 0; i--) {
            conditionRows.get(i).moveAbove(null);
        }
        rowsHost.layout(true, true);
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
        boolean first = true;
        for (ConditionRow row : conditionRows) {
            if (!row.enabled.getSelection() || row.selectedAttr() == null) {
                continue;
            }
            String fragment = row.buildFragment(dataSource);
            if (CommonUtils.isEmpty(fragment)) {
                continue;
            }
            if (!first) {
                sb.append(" ").append(row.connector.getText()).append(" ");
            }
            sb.append(fragment);
            first = false;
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
        filterToggle.setEnabled(enable && viewer.supportsDataFilter());
        clearBtn.setEnabled(enable && viewer.supportsDataFilter());
        applyBtn.setEnabled(enable && viewer.supportsDataFilter());
        resetBtn.setEnabled(enable && viewer.supportsDataFilter());
        refreshBtn.setEnabled(true);
        // Refresh the column dropdowns in case the model changed underneath us.
        for (ConditionRow row : conditionRows) {
            row.refreshColumns();
        }
        updateActiveQueryDisplayText(computeBreadcrumbText());
    }

    @NotNull
    private String computeBreadcrumbText() {
        DBSDataContainer dc = viewer.getDataContainer();
        if (dc instanceof DBSEntity entity) {
            return entity.getName();
        } else if (dc != null) {
            return dc.getName();
        }
        return ResultSetViewer.DEFAULT_QUERY_TEXT;
    }

    void setFilterValue(@NotNull String whereCondition) {
        // No-op: the new panel builds WHERE from the inline rows, not from an external string.
    }

    void addFiltersHistory(@NotNull String whereCondition) {
        // No-op: history is no longer surfaced in the UI.
    }

    @NotNull
    Control getEditControl() {
        return filterToggle;
    }

    @NotNull
    public String getFilterText() {
        return buildWhereClause();
    }

    public void updateActiveQueryDisplayText(@NotNull String displayName) {
        if (breadcrumb == null || breadcrumb.isDisposed()) {
            return;
        }
        breadcrumb.setText(CommonUtils.truncateString(displayName, 200));
        breadcrumb.getParent().layout();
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
            operator.select(0);
            operator.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));
            operator.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> updateValueEnablement()));

            value = new Text(parent, SWT.BORDER);
            value.setMessage("<?>");
            GridData valueGd = new GridData(GridData.FILL_HORIZONTAL);
            valueGd.minimumWidth = 120;
            value.setLayoutData(valueGd);

            connector = new Combo(parent, SWT.READ_ONLY | SWT.DROP_DOWN);
            for (String c : CONNECTORS) {
                connector.add(c);
            }
            connector.select(0);
            connector.setLayoutData(new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING));

            addBtn = new Button(parent, SWT.PUSH);
            addBtn.setText("+");
            addBtn.setToolTipText("Add another condition");
            addBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> addConditionRow(this)));

            removeBtn = new Button(parent, SWT.PUSH);
            removeBtn.setText("✕");
            removeBtn.setToolTipText("Remove this condition");
            removeBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> removeConditionRow(this)));

            // Selecting any cell marks this row as the move-target for the ↑/↓ buttons.
            SelectionAdapter selectListener = new SelectionAdapter() {
                @Override
                public void widgetSelected(SelectionEvent e) {
                    selectedForMove = ConditionRow.this;
                }
            };
            enabled.addSelectionListener(selectListener);
            column.addSelectionListener(selectListener);
            operator.addSelectionListener(selectListener);
            connector.addSelectionListener(selectListener);
            value.addListener(SWT.FocusIn, e -> selectedForMove = this);
        }

        private void updateValueEnablement() {
            String op = operator.getText();
            boolean needsValue = !"is null".equals(op) && !"is not null".equals(op);
            value.setEnabled(needsValue);
            if (!needsValue) {
                value.setText("");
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
            if (op.equals("is null")) {
                return columnName + " IS NULL";
            }
            if (op.equals("is not null")) {
                return columnName + " IS NOT NULL";
            }
            if (CommonUtils.isEmpty(rawValue)) {
                return "";
            }
            String quoted = quoteValue(rawValue, attr, dataSource);
            switch (op) {
                case "=":
                    return columnName + " = " + quoted;
                case "!=":
                    return columnName + " <> " + quoted;
                case "contains":
                    return columnName + " LIKE " + quoteLiteral(dataSource, "%" + rawValue + "%");
                case "starts with":
                    return columnName + " LIKE " + quoteLiteral(dataSource, rawValue + "%");
                case "ends with":
                    return columnName + " LIKE " + quoteLiteral(dataSource, "%" + rawValue);
                case ">":
                    return columnName + " > " + quoted;
                case ">=":
                    return columnName + " >= " + quoted;
                case "<":
                    return columnName + " < " + quoted;
                case "<=":
                    return columnName + " <= " + quoted;
                default:
                    return "";
            }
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

        void updateRoleVisibility(boolean isLast, boolean canRemove) {
            addBtn.setVisible(isLast);
            removeBtn.setVisible(canRemove);
            // Hide connector on the last row (no row to connect to after it).
            connector.setVisible(!isLast);
        }

        void moveAbove(@Nullable Control before) {
            enabled.moveAbove(before);
            column.moveAbove(before);
            operator.moveAbove(before);
            value.moveAbove(before);
            connector.moveAbove(before);
            addBtn.moveAbove(before);
            removeBtn.moveAbove(before);
        }

        void reset() {
            enabled.setSelection(true);
            if (column.getItemCount() > 0) {
                column.select(0);
            }
            operator.select(0);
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

}
