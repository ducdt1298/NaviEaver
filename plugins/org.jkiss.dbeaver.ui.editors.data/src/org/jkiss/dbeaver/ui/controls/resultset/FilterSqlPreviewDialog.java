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
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.dnd.TextTransfer;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Shell;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.runtime.ui.UIServiceSQL;
import org.jkiss.dbeaver.ui.UIIcon;
import org.jkiss.dbeaver.ui.UIStyles;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.dialogs.BaseDialog;

/**
 * Read-only dialog that previews the full SELECT statement the filter would generate.
 * Uses {@link UIServiceSQL#createSQLPanel} for syntax-highlighted rendering on a white
 * background; falls back to a plain {@link StyledText} if the SQL service is unavailable.
 * <p>
 * Extracted from {@link ResultSetFilterPanel}. The caller passes in the already-formatted SQL
 * string and the viewer reference (needed by {@code UIServiceSQL.createSQLPanel}) — keeps the
 * dialog independent of the panel's internal state.
 */
class FilterSqlPreviewDialog extends BaseDialog {
    private static final Log log = Log.getLog(FilterSqlPreviewDialog.class);
    private static final int COPY_ID = IDialogConstants.CLIENT_ID + 1;

    @NotNull private final ResultSetViewer viewer;
    @NotNull private final String previewSql;

    FilterSqlPreviewDialog(@NotNull Shell parent, @NotNull ResultSetViewer viewer, @NotNull String previewSql) {
        super(parent, "Filter SQL preview", UIIcon.SQL_PREVIEW);
        this.viewer = viewer;
        this.previewSql = previewSql;
    }

    @Override
    protected Composite createDialogArea(Composite parent) {
        Composite area = super.createDialogArea(parent);
        GridData areaGd = (GridData) area.getLayoutData();
        areaGd.widthHint = 720;
        areaGd.heightHint = 360;

        String displayText = previewSql.isEmpty() ? "-- (no conditions enabled)" : previewSql;

        Composite sqlHost = new Composite(area, SWT.NONE);
        sqlHost.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        sqlHost.setLayout(new FillLayout());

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
            StyledText fallback = new StyledText(
                sqlHost, SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL | SWT.BORDER);
            fallback.setText(displayText);
            fallback.setBackground(UIStyles.getDefaultTextBackground());
            fallback.setForeground(UIStyles.getDefaultTextForeground());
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
