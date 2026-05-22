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
import org.eclipse.swt.events.MouseTrackAdapter;
import org.eclipse.swt.events.MouseEvent;
import org.eclipse.swt.events.SelectionListener;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Canvas;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Menu;
import org.eclipse.swt.widgets.MenuItem;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.forms.events.HyperlinkAdapter;
import org.eclipse.ui.forms.events.HyperlinkEvent;
import org.eclipse.ui.forms.widgets.Hyperlink;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.data.DBDAttributeBinding;

import java.util.List;

/**
 * A row in the condition list. Three kinds exist:
 * <ul>
 *   <li>{@link ResultSetFilterPanel.RowKind#CONDITION} — full editor (enabled, NOT-label, column, op, value, connector, +, ()+)</li>
 *   <li>{@link ResultSetFilterPanel.RowKind#GROUP_OPEN} — opens a `( …` group; renders only enabled checkbox + `(` label</li>
 *   <li>{@link ResultSetFilterPanel.RowKind#GROUP_CLOSE} — closes the group; enabled + `)` + connector + `+` + `()+`</li>
 * </ul>
 * Widgets sit inline in a single GridLayout per row. Depth indent is applied as the row's
 * GridLayout.marginLeft so deeply nested rows shift right naturally.
 * <p>
 * Extracted as a top-level package-private class to keep {@link ResultSetFilterPanel} focused
 * on orchestration. Owns its widgets + per-row state; SQL fragment generation lives in
 * {@link FilterWhereClauseBuilder} so the WHERE assembly can be tested independently of SWT.
 */
class ConditionRow {

    @NotNull
    final ResultSetFilterPanel panel;
    @NotNull
    final ResultSetFilterPanel.RowKind kind;
    int depth = 0;
    @Nullable
    ConditionRow pairedClose;   // GROUP_OPEN → its GROUP_CLOSE
    @Nullable
    ConditionRow pairedOpen;    // GROUP_CLOSE → its GROUP_OPEN

    final Composite rowComposite;

    // Enabled checkbox lives on EVERY kind — unchecking a bracket disables the whole group
    // (see disabled-group pre-pass in {@link FilterWhereClauseBuilder}).
    final Button enabled;

    // "NOT" indicator for negated conditions. Hidden + excluded from layout by default;
    // toggled visible via the right-click "Toggle Negator" menu item.
    @Nullable final Label notLabel;

    // Clickable Hyperlink widgets — built-in hand cursor + underline-on-hover.
    // CONDITION-only (null on marker rows). Hyperlink (eclipse.ui.forms) lets us toggle
    // setUnderlined(true/false) on mouse enter/exit for the Navicat-style hover hint.
    @Nullable final Hyperlink columnLabel;
    @Nullable final Hyperlink operatorLabel;
    @Nullable final Hyperlink valueLabel;

    // Marker-only widget — null on CONDITION.
    @Nullable final Label parenLabel;

    // Connector hyperlink — exists on CONDITION + GROUP_CLOSE; null on GROUP_OPEN.
    @Nullable final Hyperlink connectorLabel;

    // String state held outside SWT widgets (since the widgets are now read-only labels).
    // Package-private so {@link FilterWhereClauseBuilder} can read them.
    @Nullable String selectedColumnName;
    @NotNull String selectedOperator = ResultSetFilterPanel.OPERATORS[ResultSetFilterPanel.DEFAULT_OPERATOR_INDEX];
    @NotNull String currentValue = "";
    @NotNull String currentConnector = ResultSetFilterPanel.CONNECTORS[0];

    // Inline trailing buttons — null on GROUP_OPEN. Custom-painted Canvas (NOT a SWT Button)
    // so we can match Navicat's flat 1px-border + custom-glyph aesthetic exactly. OS Button
    // chrome (hover, focus ring, raised border) doesn't match even with SWT.FLAT.
    @Nullable final Canvas addBtn;
    @Nullable final Canvas groupBtn;

    // Whether this row is wrapped in NOT(...) in the WHERE clause.
    boolean negated = false;

    private boolean syncingPaired = false;

    ConditionRow(@NotNull ResultSetFilterPanel panel, @NotNull Composite parent, @NotNull ResultSetFilterPanel.RowKind kind) {
        this.panel = panel;
        this.kind = kind;
        Color white = parent.getDisplay().getSystemColor(SWT.COLOR_WHITE);

        rowComposite = new Composite(parent, SWT.NONE);
        rowComposite.setBackground(white);
        rowComposite.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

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

        // 1. Enabled checkbox — exists on every kind. On GROUP_CLOSE the checkbox is hidden via
        //    GridData.exclude so user only sees the `(` checkbox; GROUP_OPEN remains the single
        //    source of truth and syncPairedBracket mirrors the state to the hidden CLOSE.
        enabled = new Button(rowComposite, SWT.CHECK);
        enabled.setSelection(true);
        enabled.setBackground(white);
        GridData enabledGd = new GridData(GridData.VERTICAL_ALIGN_CENTER);
        if (kind == ResultSetFilterPanel.RowKind.GROUP_CLOSE) {
            enabledGd.exclude = true;
            enabled.setVisible(false);
        }
        enabled.setLayoutData(enabledGd);

        // 2. NOT label (only CONDITION). Excluded from layout when not negated.
        if (kind == ResultSetFilterPanel.RowKind.CONDITION) {
            notLabel = new Label(rowComposite, SWT.NONE);
            notLabel.setText("NOT");
            notLabel.setForeground(parent.getDisplay().getSystemColor(SWT.COLOR_RED));
            notLabel.setBackground(white);
            GridData notGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
            notGd.exclude = true;
            notLabel.setLayoutData(notGd);
            notLabel.setVisible(false);
        } else {
            notLabel = null;
        }

        // 3. Kind-specific content widgets — Hyperlink widgets show built-in hand cursor + we
        //    toggle setUnderlined() on hover for the Navicat-style clickability hint.
        if (kind == ResultSetFilterPanel.RowKind.CONDITION) {
            columnLabel = new Hyperlink(rowComposite, SWT.NONE);
            columnLabel.setBackground(white);
            GridData columnGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
            columnLabel.setLayoutData(columnGd);
            refreshColumns();
            columnLabel.addHyperlinkListener(new HyperlinkAdapter() {
                @Override public void linkActivated(HyperlinkEvent e) { openColumnPicker(); }
            });
            installHoverUnderline(columnLabel);

            operatorLabel = new Hyperlink(rowComposite, SWT.NONE);
            operatorLabel.setBackground(white);
            operatorLabel.setText(selectedOperator);
            GridData operatorGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
            operatorLabel.setLayoutData(operatorGd);
            operatorLabel.addHyperlinkListener(new HyperlinkAdapter() {
                @Override public void linkActivated(HyperlinkEvent e) { openOperatorPicker(); }
            });
            installHoverUnderline(operatorLabel);

            valueLabel = new Hyperlink(rowComposite, SWT.NONE);
            valueLabel.setBackground(white);
            valueLabel.setText("<?>");
            GridData valueGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
            valueLabel.setLayoutData(valueGd);
            valueLabel.addHyperlinkListener(new HyperlinkAdapter() {
                @Override public void linkActivated(HyperlinkEvent e) { openValueEditor(); }
            });
            installHoverUnderline(valueLabel);

            parenLabel = null;
            updateValueLabelEnabled();
        } else {
            columnLabel = null;
            operatorLabel = null;
            valueLabel = null;

            parenLabel = new Label(rowComposite, SWT.NONE);
            parenLabel.setText(kind == ResultSetFilterPanel.RowKind.GROUP_OPEN ? "(" : ")");
            parenLabel.setBackground(white);
            FontData[] fd = parenLabel.getFont().getFontData();
            for (FontData f : fd) {
                f.setHeight(f.getHeight() + 3);
                f.setStyle(SWT.BOLD);
            }
            final Font bigFont = new Font(parenLabel.getDisplay(), fd);
            parenLabel.setFont(bigFont);
            parenLabel.addDisposeListener(e -> bigFont.dispose());
            parenLabel.setForeground(panel.parenColor());
            GridData parenGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
            parenGd.widthHint = 14;
            parenLabel.setLayoutData(parenGd);
        }

        // 4. Connector — on CONDITION + GROUP_CLOSE.
        if (kind == ResultSetFilterPanel.RowKind.GROUP_OPEN) {
            connectorLabel = null;
            addBtn = null;
            groupBtn = null;
        } else {
            connectorLabel = new Hyperlink(rowComposite, SWT.NONE);
            connectorLabel.setBackground(white);
            connectorLabel.setText(currentConnector);
            GridData connectorGd = new GridData(SWT.LEFT, SWT.CENTER, false, false);
            connectorLabel.setLayoutData(connectorGd);
            connectorLabel.addHyperlinkListener(new HyperlinkAdapter() {
                @Override public void linkActivated(HyperlinkEvent e) { openConnectorPicker(); }
            });
            installHoverUnderline(connectorLabel);

            // 5. Inline trailing buttons — Canvas that draws a pixel-perfect Navicat icon
            //    (PNG sourced from a 200% screenshot, traced with alpha-correct rounded corners).
            addBtn = createGlyphButton(rowComposite, panel.addGlyphImage(), white,
                kind == ResultSetFilterPanel.RowKind.GROUP_CLOSE
                    ? "Add a condition after this group"
                    : "Add another condition",
                () -> panel.addConditionRow(this));
            groupBtn = createGlyphButton(rowComposite, panel.groupGlyphImage(), white,
                "Wrap this in a new (…) group",
                () -> panel.wrapInGroup(this));
        }

        // Bidirectional checkbox sync for paired brackets + cascade enable/disable to children.
        if (kind == ResultSetFilterPanel.RowKind.GROUP_OPEN) {
            enabled.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> {
                syncPairedBracket();
                applyGroupCascadeFromOpen();
            }));
        }
        // CONDITION rows re-style themselves on every checkbox toggle (greys text when unchecked).
        if (kind == ResultSetFilterPanel.RowKind.CONDITION) {
            enabled.addSelectionListener(SelectionListener.widgetSelectedAdapter(e -> applyEnabledStyle()));
        }

        // MouseDown anywhere in the row selects it. Right-click also triggers MouseDown
        // (with e.button == 3) — we select regardless so the context menu acts on this row.
        Listener selectMe = e -> panel.selectRow(this);
        rowComposite.addListener(SWT.MouseDown, selectMe);
        enabled.addListener(SWT.Selection, selectMe);
        if (columnLabel != null) columnLabel.addListener(SWT.MouseDown, selectMe);
        if (operatorLabel != null) operatorLabel.addListener(SWT.MouseDown, selectMe);
        if (valueLabel != null) valueLabel.addListener(SWT.MouseDown, selectMe);
        if (connectorLabel != null) connectorLabel.addListener(SWT.MouseDown, selectMe);
        if (parenLabel != null) parenLabel.addListener(SWT.MouseDown, selectMe);
        if (notLabel != null) notLabel.addListener(SWT.MouseDown, selectMe);

        attachContextMenu();
        // Paint initial foreground colors based on enabled state.
        applyEnabledStyle();
    }

    /**
     * Attach the row-level context menu.
     * <p>
     * CRITICAL: we DO NOT call {@code control.setMenu(rowMenu)} — even though that's the
     * obvious way to attach a popup. SWT ties menu lifecycle to controls via setMenu:
     * {@code "Disposing of a control that has a pop up menu will dispose of the menu"}
     * (see {@link org.eclipse.swt.widgets.Control#setMenu}). Since {@code rowMenu} is shared
     * across all rows, disposing ANY row would dispose the shared menu, and the next
     * {@link #attachContextMenu()} call on a new row would throw
     * {@code IllegalArgumentException: Argument not valid} from {@code setMenu(disposedMenu)}.
     * That throw aborts the new row's construction halfway through, producing the
     * "delete then add doesn't show the new row" and "right-click no longer opens menu"
     * symptoms.
     * <p>
     * Instead we handle {@link SWT#MenuDetect} ourselves: position the shared menu at the
     * event's display coordinates and call {@code setVisible(true)}. Menu lifecycle stays
     * tied to its constructor parent (rowsHost) and is unaffected by row dispose.
     */
    private void attachContextMenu() {
        Listener menuDetect = e -> {
            panel.onRowMenuDetected(this);
            Menu m = panel.rowMenu();
            if (m != null && !m.isDisposed()) {
                m.setLocation(e.x, e.y);
                m.setVisible(true);
            }
            e.doit = false;
        };
        rowComposite.addListener(SWT.MenuDetect, menuDetect);
        enabled.addListener(SWT.MenuDetect, menuDetect);
        if (columnLabel != null) columnLabel.addListener(SWT.MenuDetect, menuDetect);
        if (operatorLabel != null) operatorLabel.addListener(SWT.MenuDetect, menuDetect);
        if (valueLabel != null) valueLabel.addListener(SWT.MenuDetect, menuDetect);
        if (connectorLabel != null) connectorLabel.addListener(SWT.MenuDetect, menuDetect);
        if (parenLabel != null) parenLabel.addListener(SWT.MenuDetect, menuDetect);
        if (notLabel != null) notLabel.addListener(SWT.MenuDetect, menuDetect);
        if (addBtn != null) addBtn.addListener(SWT.MenuDetect, menuDetect);
        if (groupBtn != null) groupBtn.addListener(SWT.MenuDetect, menuDetect);
    }

    /** When user toggles the checkbox on OPEN, mirror it on its CLOSE partner, and vice-versa. */
    private void syncPairedBracket() {
        if (syncingPaired) return;
        ConditionRow other = (kind == ResultSetFilterPanel.RowKind.GROUP_OPEN) ? pairedClose : pairedOpen;
        if (other == null || other.enabled.isDisposed()) return;
        syncingPaired = true;
        try {
            other.enabled.setSelection(enabled.getSelection());
        } finally {
            syncingPaired = false;
        }
    }

    /**
     * Create a 19×14 Canvas button that draws the given pixel-perfect Navicat glyph image.
     * The image owns its own rounded corners + alpha — we just blit it onto the canvas. The
     * canvas inherits the row's background so corner anti-aliasing blends seamlessly during
     * row-selection highlight.
     */
    @NotNull
    private Canvas createGlyphButton(@NotNull Composite parent, @Nullable org.eclipse.swt.graphics.Image glyph,
                                     @NotNull Color parentBg, @NotNull String tooltip,
                                     @NotNull Runnable onClick) {
        Canvas btn = new Canvas(parent, SWT.NONE);
        btn.setBackground(parentBg);
        btn.setToolTipText(tooltip);
        btn.setCursor(btn.getDisplay().getSystemCursor(SWT.CURSOR_HAND));
        GridData gd = new GridData(SWT.CENTER, SWT.CENTER, false, false);
        gd.widthHint = 19;
        gd.heightHint = 14;
        btn.setLayoutData(gd);
        btn.addPaintListener(e -> {
            if (glyph == null || glyph.isDisposed()) return;
            // Canvas default paint already filled the area with the widget background, so the
            // PNG's transparent corners naturally show the (potentially selection-tinted) row bg.
            e.gc.drawImage(glyph, 0, 0);
        });
        btn.addListener(SWT.MouseDown, ev -> {
            if (ev.button == 1) onClick.run();
        });
        return btn;
    }

    /** Show a clickability hint by underlining the Hyperlink text while the mouse is over it. */
    private static void installHoverUnderline(@NotNull Hyperlink link) {
        link.addMouseTrackListener(new MouseTrackAdapter() {
            @Override public void mouseEnter(MouseEvent e) { link.setUnderlined(true); }
            @Override public void mouseExit(MouseEvent e) { link.setUnderlined(false); }
        });
    }

    /**
     * Cascade the GROUP_OPEN's enabled state to every row inside the group. Uncheck `(`:
     * <ul>
     *   <li>Set every child's checkbox selection to FALSE.</li>
     *   <li>setEnabled(false) on the checkbox so user can't toggle while parent is unchecked.</li>
     *   <li>Re-apply grey-out style.</li>
     * </ul>
     * Re-check `(`: reverse — set every child's checkbox to TRUE + setEnabled(true).
     */
    private void applyGroupCascadeFromOpen() {
        if (kind != ResultSetFilterPanel.RowKind.GROUP_OPEN || pairedClose == null) return;
        boolean parentEnabled = enabled.getSelection();
        List<ConditionRow> rows = panel.conditionRows();
        int openIdx = rows.indexOf(this);
        int closeIdx = rows.indexOf(pairedClose);
        if (openIdx < 0 || closeIdx <= openIdx) return;
        for (int i = openIdx + 1; i < closeIdx; i++) {
            ConditionRow child = rows.get(i);
            if (!child.enabled.isDisposed()) {
                child.enabled.setSelection(parentEnabled);
                child.enabled.setEnabled(parentEnabled);
            }
            child.applyEnabledStyle();
            // Recursively cascade if the child is a nested GROUP_OPEN.
            if (child.kind == ResultSetFilterPanel.RowKind.GROUP_OPEN) {
                child.applyGroupCascadeFromOpen();
            }
        }
    }

    /**
     * Paint the row's foreground colors based on its effective-enabled state. Unchecked or
     * cascade-disabled rows are greyed across all text segments; checked active rows use the
     * Navicat blue/grey palette.
     */
    void applyEnabledStyle() {
        boolean effectivelyEnabled = !enabled.isDisposed()
            && enabled.getSelection() && enabled.isEnabled();
        Color disabled = panel.disabledColor();
        if (columnLabel != null && !columnLabel.isDisposed()) {
            columnLabel.setForeground(effectivelyEnabled ? panel.fieldColor() : disabled);
        }
        if (operatorLabel != null && !operatorLabel.isDisposed()) {
            operatorLabel.setForeground(effectivelyEnabled ? panel.operatorColor() : disabled);
        }
        if (valueLabel != null && !valueLabel.isDisposed()) {
            Color active = currentValue.isEmpty() ? panel.placeholderColor() : panel.valueColor();
            valueLabel.setForeground(effectivelyEnabled ? active : disabled);
        }
        if (connectorLabel != null && !connectorLabel.isDisposed()) {
            connectorLabel.setForeground(effectivelyEnabled ? panel.operatorColor() : disabled);
        }
        if (notLabel != null && !notLabel.isDisposed()) {
            notLabel.setForeground(effectivelyEnabled
                ? notLabel.getDisplay().getSystemColor(SWT.COLOR_RED)
                : disabled);
        }
        if (parenLabel != null && !parenLabel.isDisposed()) {
            parenLabel.setForeground(effectivelyEnabled ? panel.parenColor() : disabled);
        }
    }

    /** Toggle the NOT prefix for this condition. */
    void toggleNegator() {
        if (kind != ResultSetFilterPanel.RowKind.CONDITION || notLabel == null) return;
        negated = !negated;
        ((GridData) notLabel.getLayoutData()).exclude = !negated;
        notLabel.setVisible(negated);
        rowComposite.layout(true, true);
    }

    void applyBackground(@Nullable Color bg) {
        Color effective = bg == null
            ? rowComposite.getDisplay().getSystemColor(SWT.COLOR_WHITE)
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

    private void setLabelBg(@Nullable Control ctl, @NotNull Color bg) {
        if (ctl != null && !ctl.isDisposed()) ctl.setBackground(bg);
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
        // BETWEEN / IN list use comma as the separator between values — tooltip the convention
        // so user doesn't accidentally type "1,000,2,000" expecting the US thousands grouping.
        if (selectedOperator.equals("is between") || selectedOperator.equals("is not between")) {
            valueLabel.setToolTipText("Two values separated by comma, e.g. 1000,2000 (use . for thousands)");
        } else if (selectedOperator.equals("is in list") || selectedOperator.equals("is not in list")) {
            valueLabel.setToolTipText("Comma-separated list, e.g. 10,20,30 (use . for thousands)");
        } else {
            valueLabel.setToolTipText(null);
        }
        // Re-pick placeholder vs filled-value color since currentValue may have just been cleared.
        applyEnabledStyle();
    }

    void refreshColumns() {
        if (kind != ResultSetFilterPanel.RowKind.CONDITION || columnLabel == null) return;
        List<DBDAttributeBinding> attrs = panel.getVisibleAttributes();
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
        if (kind != ResultSetFilterPanel.RowKind.CONDITION || selectedColumnName == null) return null;
        for (DBDAttributeBinding a : panel.getVisibleAttributes()) {
            if (a.getName().equals(selectedColumnName)) return a;
        }
        return null;
    }

    // ---- Popup pickers --------------------------------------------------------------------

    private void openColumnPicker() {
        if (columnLabel == null) return;
        Menu menu = new Menu(columnLabel);
        List<DBDAttributeBinding> attrs = panel.getVisibleAttributes();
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
        for (String op : ResultSetFilterPanel.OPERATORS) {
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
        for (String c : ResultSetFilterPanel.CONNECTORS) {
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

    private void showMenuBelow(@NotNull Control anchor, @NotNull Menu menu) {
        org.eclipse.swt.graphics.Point sz = anchor.getSize();
        org.eclipse.swt.graphics.Point pos = anchor.toDisplay(0, sz.y);
        menu.setLocation(pos.x, pos.y);
        // Dispose the menu after it's dismissed. Defer via asyncExec because SWT fires
        // SWT.Hide BEFORE the item-Selection handler on Windows — disposing synchronously
        // would kill the menu out from under its own running listener. Each click on a
        // picker label leaks one Menu + N MenuItems otherwise.
        menu.addListener(SWT.Hide, e -> menu.getDisplay().asyncExec(() -> {
            if (!menu.isDisposed()) menu.dispose();
        }));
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
            applyEnabledStyle();  // recolor: placeholder (light grey) → filled (near-black)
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

        popup.addListener(SWT.Deactivate, e -> {
            if (!popup.isDisposed()) {
                popup.getDisplay().asyncExec(() -> {
                    if (!popup.isDisposed()) popup.close();
                });
            }
        });
    }

    void moveBelow(@Nullable Control before) {
        rowComposite.moveBelow(before);
    }

    /**
     * Toggle connector visibility based on the row's position.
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
        if (kind == ResultSetFilterPanel.RowKind.CONDITION) {
            List<DBDAttributeBinding> attrs = panel.getVisibleAttributes();
            selectedColumnName = attrs.isEmpty() ? "" : attrs.get(0).getName();
            if (columnLabel != null) columnLabel.setText(selectedColumnName);
            selectedOperator = ResultSetFilterPanel.OPERATORS[ResultSetFilterPanel.DEFAULT_OPERATOR_INDEX];
            if (operatorLabel != null) operatorLabel.setText(selectedOperator);
            currentValue = "";
            if (valueLabel != null) valueLabel.setText("<?>");
        }
        currentConnector = ResultSetFilterPanel.CONNECTORS[0];
        if (connectorLabel != null) connectorLabel.setText(currentConnector);
        // Clear negation directly instead of calling toggleNegator(), so reset() is idempotent
        // — repeated calls skip the layout pass that toggleNegator triggers.
        if (negated) {
            negated = false;
            if (notLabel != null) {
                ((GridData) notLabel.getLayoutData()).exclude = true;
                notLabel.setVisible(false);
                rowComposite.layout(true, true);
            }
        }
    }

    void dispose() {
        rowComposite.dispose();
    }
}
