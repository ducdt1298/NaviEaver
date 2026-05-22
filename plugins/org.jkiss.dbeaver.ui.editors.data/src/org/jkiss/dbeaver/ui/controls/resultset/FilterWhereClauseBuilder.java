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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPDataKind;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.data.DBDAttributeBinding;
import org.jkiss.dbeaver.model.sql.SQLUtils;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Pure-logic WHERE-clause assembly for the Navicat-style filter panel.
 * <p>
 * Walks a list of {@link ConditionRow}s — composing per-row SQL fragments, honoring
 * GROUP_OPEN/CLOSE bracketing, disabled-bracket cascading, and Navicat's connector elision
 * rules. Extracted from {@link ResultSetFilterPanel} so the SQL logic can be reasoned about
 * (and one day tested) independently of SWT.
 */
final class FilterWhereClauseBuilder {

    private FilterWhereClauseBuilder() {
    }

    /**
     * Build the WHERE clause from a list of condition rows. Returns "" if no rows are active.
     */
    @NotNull
    static String buildWhereClause(@NotNull List<ConditionRow> conditionRows, @Nullable DBPDataSource dataSource) {
        int n = conditionRows.size();
        // Pre-pass 1: pair GROUP_OPEN with GROUP_CLOSE so we can later check group activity.
        int[] pair = new int[n];
        Arrays.fill(pair, -1);
        Deque<Integer> stack = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            if (row.kind == ResultSetFilterPanel.RowKind.GROUP_OPEN) {
                stack.push(i);
            } else if (row.kind == ResultSetFilterPanel.RowKind.GROUP_CLOSE && !stack.isEmpty()) {
                int o = stack.pop();
                pair[o] = i;
                pair[i] = o;
            }
        }
        // Pre-pass 1.5: walk rows tracking whether the surrounding brackets are disabled.
        // A condition inside a disabled OPEN is inactive regardless of its own enabled state.
        boolean[] inDisabledGroup = new boolean[n];
        Deque<Boolean> disabledStack = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            ConditionRow row = conditionRows.get(i);
            if (row.kind == ResultSetFilterPanel.RowKind.GROUP_OPEN) {
                boolean parentDisabled = !disabledStack.isEmpty() && disabledStack.peek();
                boolean thisDisabled = !row.enabled.getSelection() || parentDisabled;
                disabledStack.push(thisDisabled);
            } else if (row.kind == ResultSetFilterPanel.RowKind.GROUP_CLOSE) {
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
            if (row.kind != ResultSetFilterPanel.RowKind.CONDITION) continue;
            if (inDisabledGroup[i]) continue;
            if (!row.enabled.getSelection() || row.selectedAttr() == null) continue;
            String frag = buildFragment(row, dataSource);
            if (CommonUtils.isEmpty(frag)) continue;
            conditionActive[i] = true;
            fragments[i] = frag;
        }
        // Pre-pass 3: a group is "active" iff it contains at least one active CONDITION
        // anywhere between its OPEN and CLOSE. Empty groups are skipped — without this we'd
        // emit "()" with dangling AND/OR around them.
        boolean[] markerActive = new boolean[n];
        for (int o = 0; o < n; o++) {
            if (conditionRows.get(o).kind != ResultSetFilterPanel.RowKind.GROUP_OPEN) continue;
            int c = pair[o];
            if (c < 0) continue;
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

    /**
     * Build the SQL fragment for a single CONDITION row. Returns "" if the row isn't a
     * CONDITION, has no selected attribute, or has an empty value for a value-requiring operator.
     */
    @NotNull
    static String buildFragment(@NotNull ConditionRow row, @Nullable DBPDataSource dataSource) {
        String frag = buildFragmentRaw(row, dataSource);
        if (row.negated && !CommonUtils.isEmpty(frag)) {
            return "NOT (" + frag + ")";
        }
        return frag;
    }

    @NotNull
    private static String buildFragmentRaw(@NotNull ConditionRow row, @Nullable DBPDataSource dataSource) {
        if (row.kind != ResultSetFilterPanel.RowKind.CONDITION) {
            return "";
        }
        DBDAttributeBinding attr = row.selectedAttr();
        if (attr == null) {
            return "";
        }
        String columnName = dataSource == null
            ? attr.getName()
            : DBUtils.getQuotedIdentifier(dataSource, attr.getName());
        String op = row.selectedOperator;
        String rawValue = row.currentValue;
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
            case "[Custom]": {
                // Trim to avoid emitting "col    " (whitespace-only rawValue passes the
                // CommonUtils.isEmpty check above but produces malformed SQL).
                String trimmed = rawValue.trim();
                if (trimmed.isEmpty()) return "";
                return columnName + " " + trimmed;
            }
            default:
                return "";
        }
    }

    @NotNull
    private static String betweenClause(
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
    private static String inListClause(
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
    private static String quoteValue(@NotNull String raw, @NotNull DBDAttributeBinding attr, @Nullable DBPDataSource dataSource) {
        DBPDataKind kind = attr.getDataKind();
        if (kind == DBPDataKind.NUMERIC || kind == DBPDataKind.BOOLEAN) {
            return raw;
        }
        return quoteLiteral(dataSource, raw);
    }

    @NotNull
    private static String quoteLiteral(@Nullable DBPDataSource dataSource, @NotNull String value) {
        if (dataSource != null) {
            return "'" + SQLUtils.escapeString(dataSource, value) + "'";
        }
        return "'" + value.replace("'", "''") + "'";
    }
}
