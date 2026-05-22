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

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.FocusAdapter;
import org.eclipse.swt.events.FocusEvent;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.data.DBDAttributeBinding;
import org.jkiss.dbeaver.model.struct.DBSAttributeBase;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIIcon;
import org.jkiss.utils.CommonUtils;

import java.util.List;

/**
 * A row in the sort panel — one attribute + ASC/DESC + add/remove buttons.
 * Extracted as a top-level package-private class to keep {@link ResultSetFilterPanel} focused.
 */
class SortRow {
    @NotNull
    final ResultSetFilterPanel panel;
    final Button enabled;
    final Combo column;
    final Combo descending;
    private final Button addBtn;
    private final Button removeBtn;

    SortRow(@NotNull ResultSetFilterPanel panel, @NotNull Composite parent) {
        this.panel = panel;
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
        addBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> panel.addSortRow(this)));

        GridData rmGd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
        rmGd.widthHint = 22;
        rmGd.heightHint = 22;
        removeBtn = new Button(parent, SWT.PUSH);
        removeBtn.setImage(DBeaverIcons.getImage(UIIcon.CLOSE));
        removeBtn.setLayoutData(rmGd);
        removeBtn.setToolTipText("Remove this sort column");
        removeBtn.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> panel.removeSortRow(this)));

        FocusAdapter focus = new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                panel.selectSortRow(SortRow.this);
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
        List<DBDAttributeBinding> attrs = panel.getVisibleAttributes();
        return idx < attrs.size() ? attrs.get(idx) : null;
    }

    void selectAttribute(@Nullable DBSAttributeBase attr) {
        if (attr == null) return;
        List<DBDAttributeBinding> attrs = panel.getVisibleAttributes();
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
        for (DBDAttributeBinding attr : panel.getVisibleAttributes()) {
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
        // Preserve the user's ASC/DESC preference. reset() runs when the last sort row is
        // "cleared" via the per-row ✕ — wiping the direction back to ASC surprises users who
        // had deliberately picked DESC and only wanted to clear the column.
    }

    void updateRoleVisibility(boolean isLast, boolean canRemove) {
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

    void applyBackground(@Nullable Color bg) {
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
