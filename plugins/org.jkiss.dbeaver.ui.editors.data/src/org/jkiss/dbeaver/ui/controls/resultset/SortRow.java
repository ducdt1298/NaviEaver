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
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.ui.forms.events.HyperlinkAdapter;
import org.eclipse.ui.forms.events.HyperlinkEvent;
import org.eclipse.ui.forms.widgets.Hyperlink;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.data.DBDAttributeBinding;
import org.jkiss.dbeaver.model.struct.DBSAttributeBase;

import java.util.List;

/**
 * A row in the sort panel — one attribute + ASC/DESC + add button.
 * <p>
 * Mirrors {@link ConditionRow}: a per-row Composite host with Hyperlink labels (hover underline
 * + popup pickers), Navicat-style colors with grey-out when the row checkbox is unchecked, and
 * a right-click context menu (Insert / Delete / Clear All) replacing the per-row ✕. The shared
 * row Composite is what gives the selection highlight a contiguous band — without it the row
 * widgets each color their own rectangle but the gaps between them stay at the parent's bg.
 */
class SortRow {

    private static final String DIR_ASC = "ASC";
    private static final String DIR_DESC = "DESC";

    @NotNull
    final ResultSetFilterPanel panel;

    final Composite rowComposite;
    final Button enabled;
    final Hyperlink columnLink;
    final Hyperlink directionLink;
    @Nullable final Canvas addBtn;

    // State held outside the widgets — Hyperlink is just a label.
    @Nullable private String selectedColumnName;
    boolean descending = false;

    SortRow(@NotNull ResultSetFilterPanel panel, @NotNull Composite parent) {
        this.panel = panel;
        Color white = parent.getDisplay().getSystemColor(SWT.COLOR_WHITE);

        rowComposite = new Composite(parent, SWT.NONE);
        rowComposite.setBackground(white);
        rowComposite.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        GridLayout rowLayout = new GridLayout(4, false);
        rowLayout.marginHeight = 0;
        rowLayout.marginWidth = 0;
        rowLayout.horizontalSpacing = 4;
        rowLayout.verticalSpacing = 0;
        rowComposite.setLayout(rowLayout);

        enabled = new Button(rowComposite, SWT.CHECK);
        enabled.setSelection(true);
        enabled.setBackground(white);
        enabled.setLayoutData(new GridData(GridData.VERTICAL_ALIGN_CENTER));

        columnLink = new Hyperlink(rowComposite, SWT.NONE);
        columnLink.setBackground(white);
        columnLink.setLayoutData(new GridData(SWT.LEFT, SWT.CENTER, false, false));
        refreshColumns();
        columnLink.addHyperlinkListener(new HyperlinkAdapter() {
            @Override public void linkActivated(HyperlinkEvent e) { openColumnPicker(); }
        });
        ConditionRow.installHoverUnderline(columnLink);

        directionLink = new Hyperlink(rowComposite, SWT.NONE);
        directionLink.setBackground(white);
        directionLink.setText(DIR_ASC);
        directionLink.setLayoutData(new GridData(SWT.LEFT, SWT.CENTER, false, false));
        directionLink.addHyperlinkListener(new HyperlinkAdapter() {
            @Override public void linkActivated(HyperlinkEvent e) { openDirectionPicker(); }
        });
        ConditionRow.installHoverUnderline(directionLink);

        addBtn = ResultSetFilterPanel.createGlyphButton(rowComposite, panel.addGlyphImage(), white,
            "Add another sort column",
            () -> panel.addSortRow(this));

        // MouseDown anywhere in the row selects it — mirrors ConditionRow's selection wiring.
        Listener selectMe = e -> panel.selectSortRow(this);
        rowComposite.addListener(SWT.MouseDown, selectMe);
        enabled.addListener(SWT.Selection, selectMe);
        columnLink.addListener(SWT.MouseDown, selectMe);
        directionLink.addListener(SWT.MouseDown, selectMe);
        if (addBtn != null) addBtn.addListener(SWT.MouseDown, selectMe);

        // Grey-out style flip on checkbox toggle.
        enabled.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> applyEnabledStyle()));

        attachContextMenu();
        applyEnabledStyle();
    }

    /** Right-click on any widget in the row opens the shared sort context menu. */
    private void attachContextMenu() {
        Listener menuDetect = e -> {
            panel.onSortRowMenuDetected(this);
            Menu m = panel.sortRowMenu();
            if (m != null && !m.isDisposed()) {
                m.setLocation(e.x, e.y);
                m.setVisible(true);
            }
            e.doit = false;
        };
        rowComposite.addListener(SWT.MenuDetect, menuDetect);
        enabled.addListener(SWT.MenuDetect, menuDetect);
        columnLink.addListener(SWT.MenuDetect, menuDetect);
        directionLink.addListener(SWT.MenuDetect, menuDetect);
        if (addBtn != null) addBtn.addListener(SWT.MenuDetect, menuDetect);
    }

    private void openColumnPicker() {
        Menu menu = new Menu(columnLink);
        List<DBDAttributeBinding> attrs = panel.getVisibleAttributes();
        for (DBDAttributeBinding attr : attrs) {
            MenuItem item = new MenuItem(menu, SWT.RADIO);
            item.setText(attr.getName());
            if (attr.getName().equals(selectedColumnName)) item.setSelection(true);
            final String name = attr.getName();
            item.addListener(SWT.Selection, e -> {
                selectedColumnName = name;
                columnLink.setText(name);
                rowComposite.layout(true, true);
            });
        }
        showMenuBelow(columnLink, menu);
    }

    private void openDirectionPicker() {
        Menu menu = new Menu(directionLink);
        for (String dir : new String[]{DIR_ASC, DIR_DESC}) {
            MenuItem item = new MenuItem(menu, SWT.RADIO);
            item.setText(dir);
            if ((dir.equals(DIR_DESC)) == descending) item.setSelection(true);
            final boolean isDesc = dir.equals(DIR_DESC);
            item.addListener(SWT.Selection, e -> {
                descending = isDesc;
                directionLink.setText(isDesc ? DIR_DESC : DIR_ASC);
                rowComposite.layout(true, true);
            });
        }
        showMenuBelow(directionLink, menu);
    }

    private static void showMenuBelow(@NotNull Control anchor, @NotNull Menu menu) {
        Point sz = anchor.getSize();
        Point pos = anchor.toDisplay(0, sz.y);
        menu.setLocation(pos.x, pos.y);
        // Auto-dispose after dismissal so each picker click doesn't leak a Menu + N MenuItems.
        menu.addListener(SWT.Hide, e -> menu.getDisplay().asyncExec(() -> {
            if (!menu.isDisposed()) menu.dispose();
        }));
        menu.setVisible(true);
    }

    /** Navicat-style coloring: column blue, direction grey when active; all grey when unchecked. */
    void applyEnabledStyle() {
        boolean on = !enabled.isDisposed() && enabled.getSelection() && enabled.isEnabled();
        Color disabled = panel.disabledColor();
        if (!columnLink.isDisposed()) {
            columnLink.setForeground(on ? panel.fieldColor() : disabled);
        }
        if (!directionLink.isDisposed()) {
            directionLink.setForeground(on ? panel.operatorColor() : disabled);
        }
    }

    @Nullable
    DBDAttributeBinding selectedAttr() {
        if (selectedColumnName == null) return null;
        for (DBDAttributeBinding a : panel.getVisibleAttributes()) {
            if (a.getName().equals(selectedColumnName)) return a;
        }
        return null;
    }

    void selectAttribute(@Nullable DBSAttributeBase attr) {
        if (attr == null) return;
        selectedColumnName = attr.getName();
        columnLink.setText(selectedColumnName);
    }

    /** Called by {@link ResultSetFilterPanel#syncSortRowsFromFilter}. */
    void setDescending(boolean desc) {
        this.descending = desc;
        directionLink.setText(desc ? DIR_DESC : DIR_ASC);
    }

    void refreshColumns() {
        List<DBDAttributeBinding> attrs = panel.getVisibleAttributes();
        if (attrs.isEmpty()) {
            selectedColumnName = "";
        } else if (selectedColumnName == null
            || selectedColumnName.isEmpty()
            || attrs.stream().noneMatch(a -> a.getName().equals(selectedColumnName))) {
            selectedColumnName = attrs.get(0).getName();
        }
        columnLink.setText(selectedColumnName == null ? "" : selectedColumnName);
    }

    void reset() {
        enabled.setSelection(true);
        List<DBDAttributeBinding> attrs = panel.getVisibleAttributes();
        selectedColumnName = attrs.isEmpty() ? "" : attrs.get(0).getName();
        columnLink.setText(selectedColumnName);
        // Preserve the user's ASC/DESC preference deliberately (explicit fix from earlier audit).
        applyEnabledStyle();
    }

    void updateRoleVisibility(boolean isLast) {
        if (addBtn == null) return;
        addBtn.setVisible(isLast);
    }

    void moveBelow(@Nullable Control before) {
        rowComposite.moveBelow(before);
    }

    void applyBackground(@Nullable Color bg) {
        Color effective = bg == null
            ? rowComposite.getDisplay().getSystemColor(SWT.COLOR_WHITE)
            : bg;
        if (!rowComposite.isDisposed()) rowComposite.setBackground(effective);
        if (!enabled.isDisposed()) enabled.setBackground(effective);
        if (!columnLink.isDisposed()) columnLink.setBackground(effective);
        if (!directionLink.isDisposed()) directionLink.setBackground(effective);
        if (addBtn != null && !addBtn.isDisposed()) addBtn.setBackground(effective);
    }

    void dispose() {
        rowComposite.dispose();
    }
}
