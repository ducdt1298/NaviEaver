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
package org.jkiss.dbeaver.ui.controls.resultset.panel.ddl;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.jface.action.IContributionManager;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.runtime.AbstractJob;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSDataContainer;
import org.jkiss.dbeaver.model.struct.DBSEntity;
import org.jkiss.dbeaver.model.struct.DBStructUtils;
import org.jkiss.dbeaver.ui.BaseThemeSettings;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.controls.resultset.IResultSetPresentation;
import org.jkiss.dbeaver.ui.controls.resultset.panel.ResultSetPanelBase;

import java.util.Collections;

/**
 * Result-set panel that previews the CREATE TABLE / view DDL for the underlying entity.
 * Background-loaded the first time the panel becomes active and refreshed on demand
 * (the panel framework calls {@link #refresh(boolean)} when the user clicks the refresh
 * action or the data container changes).
 */
public class DDLPreviewPanel extends ResultSetPanelBase {

    public static final String PANEL_ID = "results-ddl";

    private static final Log log = Log.getLog(DDLPreviewPanel.class);

    private IResultSetPresentation presentation;
    private StyledText textWidget;
    private DBSDataContainer lastLoadedContainer;
    private volatile boolean loading;

    public DDLPreviewPanel() {
    }

    @Override
    public Control createContents(IResultSetPresentation presentation, Composite parent) {
        this.presentation = presentation;
        Composite root = UIUtils.createComposite(parent, 1);
        textWidget = new StyledText(root, SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL | SWT.BORDER);
        textWidget.setLayoutData(new GridData(GridData.FILL_BOTH));
        textWidget.setFont(BaseThemeSettings.instance.monospaceFont);
        textWidget.setText("");
        return root;
    }

    @Override
    public boolean isDirty() {
        return false;
    }

    @Override
    public void contributeActions(IContributionManager manager) {
        // No panel-specific actions yet — the toggle button is contributed at the toolbar level.
    }

    @Override
    public void activatePanel() {
        refresh(false);
    }

    @Override
    public void deactivatePanel() {
    }

    @Override
    public void setFocus() {
        if (textWidget != null && !textWidget.isDisposed()) {
            textWidget.setFocus();
        }
    }

    @Override
    public void refresh(boolean force) {
        if (textWidget == null || textWidget.isDisposed() || loading) {
            return;
        }
        DBSDataContainer container = presentation.getController().getDataContainer();
        if (!force && container == lastLoadedContainer) {
            return;
        }
        if (!(container instanceof DBSEntity entity)) {
            textWidget.setText("-- DDL is only available when the result set is bound to a single table or view.\n");
            lastLoadedContainer = container;
            return;
        }
        lastLoadedContainer = container;
        textWidget.setText("-- Loading DDL ...\n");
        loadDdlAsync(entity);
    }

    private void loadDdlAsync(@NotNull DBSEntity entity) {
        loading = true;
        AbstractJob job = new AbstractJob("Generate DDL for " + entity.getName()) {
            @Override
            protected IStatus run(DBRProgressMonitor monitor) {
                String ddl;
                try {
                    ddl = DBStructUtils.getTableDDL(monitor, entity, Collections.emptyMap(), true);
                } catch (DBException e) {
                    log.debug("Error generating DDL for " + entity.getName(), e);
                    ddl = "-- Error generating DDL: " + e.getMessage();
                }
                final String ddlText = ddl != null ? ddl : "";
                UIUtils.asyncExec(() -> {
                    try {
                        if (textWidget != null && !textWidget.isDisposed()) {
                            textWidget.setText(ddlText);
                        }
                    } finally {
                        loading = false;
                    }
                });
                return Status.OK_STATUS;
            }
        };
        job.setUser(false);
        job.schedule();
    }
}
