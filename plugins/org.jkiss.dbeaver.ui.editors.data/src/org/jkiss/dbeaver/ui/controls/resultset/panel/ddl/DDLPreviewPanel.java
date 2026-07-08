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
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPScriptObject;
import org.jkiss.dbeaver.model.runtime.AbstractJob;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSDataContainer;
import org.jkiss.dbeaver.model.struct.DBSEntity;
import org.jkiss.dbeaver.model.struct.DBStructUtils;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.runtime.ui.UIServiceSQL;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.controls.resultset.IResultSetPresentation;
import org.jkiss.dbeaver.ui.controls.resultset.ResultSetViewer;
import org.jkiss.dbeaver.ui.controls.resultset.panel.ResultSetPanelBase;

import java.util.Map;

/**
 * Result-set panel that previews the CREATE TABLE / view DDL for the underlying entity.
 * <p>
 * Uses {@link UIServiceSQL#createSQLPanel} for syntax-highlighted rendering, falling back to a
 * plain monospace {@link StyledText} if the SQL service is unavailable. Background-loaded the
 * first time the panel becomes active and refreshed on demand.
 * <p>
 * When this panel activates, the default Value panel (id {@code value-view}) and the Calc
 * aggregate panel (id {@code column-aggregate}) are closed so the user only sees the DDL —
 * otherwise the DDL would share screen real-estate with panels that are irrelevant when
 * reading schema source.
 */
public class DDLPreviewPanel extends ResultSetPanelBase {

    public static final String PANEL_ID = "results-ddl";
    private static final String VALUE_PANEL_ID = "value-view";
    private static final String CALC_PANEL_ID = "column-aggregate";

    private static final Log log = Log.getLog(DDLPreviewPanel.class);

    private IResultSetPresentation presentation;
    private Object sqlPanel;        // TextViewer from UIServiceSQL or null on fallback
    private StyledText fallbackText; // Used only when the SQL service is missing.
    private DBSDataContainer lastLoadedContainer;
    private volatile boolean loading;

    public DDLPreviewPanel() {
    }

    @Override
    public Control createContents(IResultSetPresentation presentation, Composite parent) {
        this.presentation = presentation;
        Composite root = new Composite(parent, SWT.NONE);
        root.setLayout(new FillLayout());
        UIServiceSQL serviceSQL = DBWorkbench.getService(UIServiceSQL.class);
        if (serviceSQL != null) {
            try {
                sqlPanel = serviceSQL.createSQLPanel(
                    presentation.getController().getSite(),
                    root,
                    presentation.getController(),
                    "DDL",
                    true,
                    ""
                );
            } catch (DBException e) {
                log.debug("UIServiceSQL.createSQLPanel failed, falling back to plain StyledText", e);
                sqlPanel = null;
            }
        }
        if (sqlPanel == null) {
            fallbackText = new StyledText(root, SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL | SWT.H_SCROLL);
        }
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
        // Hide the default Value panel and the Calc (aggregate) panel so the user sees the DDL
        // on its own. The panel folder is additive, so a previously-opened Value or Calc tab
        // would otherwise sit next to DDL and add noise the user explicitly didn't want.
        if (presentation != null
            && presentation.getController() instanceof ResultSetViewer rsv
        ) {
            if (rsv.isPanelVisible(VALUE_PANEL_ID)) {
                rsv.closePanel(VALUE_PANEL_ID);
            }
            if (rsv.isPanelVisible(CALC_PANEL_ID)) {
                rsv.closePanel(CALC_PANEL_ID);
            }
        }
        refresh(false);
    }

    @Override
    public void deactivatePanel() {
    }

    @Override
    public void setFocus() {
        if (fallbackText != null && !fallbackText.isDisposed()) {
            fallbackText.setFocus();
        }
    }

    @Override
    public void refresh(boolean force) {
        if (loading) {
            return;
        }
        DBSDataContainer container = presentation.getController().getDataContainer();
        if (!force && container == lastLoadedContainer) {
            return;
        }
        if (!(container instanceof DBSEntity entity)) {
            setText("-- DDL is only available when the result set is bound to a single table or view.\n");
            lastLoadedContainer = container;
            return;
        }
        lastLoadedContainer = container;
        setText("-- Loading DDL ...\n");
        loadDdlAsync(entity);
    }

    private void loadDdlAsync(@NotNull DBSEntity entity) {
        loading = true;
        AbstractJob job = new AbstractJob("Generate DDL for " + entity.getName()) {
            @Override
            protected IStatus run(DBRProgressMonitor monitor) {
                String ddl;
                try {
                    // OPTION_INCLUDE_COMMENTS alone only emits the inline `-- comment` next to
                    // each column. OPTION_DDL_SOURCE is what unlocks the trailing block of
                    // standalone COMMENT ON TABLE / COMMENT ON COLUMN statements in PostgreSQL
                    // (and most other dialects). Set both so the panel matches Navicat.
                    Map<String, Object> options = Map.of(
                        DBPScriptObject.OPTION_INCLUDE_COMMENTS, true,
                        DBPScriptObject.OPTION_DDL_SOURCE, true
                    );
                    ddl = DBStructUtils.getTableDDL(monitor, entity, options, true);
                } catch (DBException e) {
                    log.debug("Error generating DDL for " + entity.getName(), e);
                    ddl = "-- Error generating DDL: " + e.getMessage();
                }
                final String ddlText = ddl != null ? ddl : "";
                UIUtils.asyncExec(() -> {
                    try {
                        setText(ddlText);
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

    private void setText(@NotNull String text) {
        if (sqlPanel != null) {
            UIServiceSQL serviceSQL = DBWorkbench.getService(UIServiceSQL.class);
            if (serviceSQL != null) {
                serviceSQL.setSQLPanelText(sqlPanel, text);
                return;
            }
        }
        if (fallbackText != null && !fallbackText.isDisposed()) {
            fallbackText.setText(text);
        }
    }
}
