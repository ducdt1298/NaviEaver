/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2024 DBeaver Corp and others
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
package org.jkiss.dbeaver.ui.controls.resultset.handler;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.core.commands.IParameterValues;
import org.eclipse.ui.IWorkbenchPart;
import org.eclipse.ui.IWorkbenchPartSite;
import org.eclipse.ui.commands.IElementUpdater;
import org.eclipse.ui.handlers.HandlerUtil;
import org.eclipse.ui.menus.UIElement;
import org.eclipse.ui.services.IServiceLocator;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.ui.DataEditorFeatures;
import org.jkiss.dbeaver.ui.controls.resultset.IResultSetController;
import org.jkiss.dbeaver.ui.controls.resultset.ResultSetPresentationRegistry;
import org.jkiss.dbeaver.ui.controls.resultset.ResultSetViewer;
import org.jkiss.dbeaver.ui.controls.resultset.panel.ResultSetPanelDescriptor;
import org.jkiss.utils.CommonUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * Copy special handler
 */
public class ResultSetHandlerTogglePanel extends AbstractHandler implements IElementUpdater {

    public static final String CMD_TOGGLE_PANEL = "org.jkiss.dbeaver.core.resultset.grid.togglePanel";
    public static final String PARAM_PANEL_ID = "panelId";

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException
    {
        IResultSetController resultSet = ResultSetHandlerMain.getActiveResultSet(HandlerUtil.getActivePart(event));
        if (resultSet == null) {
            return null;
        }
        String panelId = event.getParameter(PARAM_PANEL_ID);
        if (panelId == null) {
            return null;
        }
        switch (event.getCommand().getId()) {
            case CMD_TOGGLE_PANEL:
                toggleResultsPanel(resultSet, panelId);
                break;
        }
        return null;
    }

    private static void toggleResultsPanel(IResultSetController resultSet, String panelId) {
        togglePanel((ResultSetViewer) resultSet, panelId);
    }

    /**
     * Shared by this handler and by the status-bar toggles that {@code ResultSetViewer} builds
     * itself, so both entry points agree on what a click means.
     */
    public static void togglePanel(@NotNull ResultSetViewer rsv, @NotNull String panelId) {
        boolean isVisible = rsv.isPanelsVisible() && rsv.isPanelVisible(panelId);

        if (isVisible && !rsv.isPanelActive(panelId)) {
            // NaviEaver: panels are additive tabs. Clicking the toggle of a panel that is open but
            // sitting behind another tab means "bring it forward" - closing it would tear down a
            // layout the user never asked to change.
            rsv.activatePanel(panelId, true, true);
            return;
        }
        showResultsPanel(rsv, panelId, isVisible);
    }

    public static void showResultsPanel(ResultSetViewer rsv, String panelId, boolean isVisible) {
        if (isVisible) {
            rsv.closePanel(panelId);
        } else {
            rsv.activatePanel(panelId, true, true);

            DataEditorFeatures.RESULT_SET_PANEL_OPEN.use(
                Map.of("panel", panelId)
            );
        }
    }

    @Override
    public void updateElement(UIElement element, Map parameters) {
        // Put panel name in command label
        String panelId = (String) parameters.get(PARAM_PANEL_ID);
        if (panelId != null) {
            ResultSetPanelDescriptor panel = ResultSetPresentationRegistry.getInstance().getPanel(panelId);
            if (panel != null) {
                element.setText(panel.getLabel());
                if (!CommonUtils.isEmpty(panel.getDescription())) {
                    element.setTooltip(panel.getDescription());
                }
            }
            IWorkbenchPart workbenchPart = resolvePart(element);
            if (workbenchPart != null) {
                IResultSetController resultSet = ResultSetHandlerMain.getActiveResultSet(workbenchPart);
                if (resultSet instanceof ResultSetViewer rsv) {
                    // Same predicate as toggleResultsPanel - a panel whose container is minimized
                    // is not "on". Both Value and DDL read as checked while both are open; the tab
                    // strip is what shows which one is on top.
                    element.setChecked(rsv.isPanelsVisible() && rsv.isPanelVisible(panelId));
                }
            }
        }
    }

    /**
     * NaviEaver: the service locator behind a contributed toolbar/menu element is the part site, and
     * {@code IServiceLocator.getService(IWorkbenchPart.class)} does not resolve through it - it
     * returns null, which silently skipped {@link UIElement#setChecked} and left the Value/DDL
     * toggles stuck on whatever state SWT gave them when they were clicked. Ask the site for its
     * part directly, the way {@code ResultSetHandlerToggleMode} already does, and keep the service
     * lookup only as a fallback for locators that are not a part site.
     */
    @Nullable
    private static IWorkbenchPart resolvePart(@NotNull UIElement element) {
        IServiceLocator locator = element.getServiceLocator();
        if (locator == null) {
            return null;
        }
        if (locator instanceof IWorkbenchPartSite partSite) {
            return partSite.getPart();
        }
        return locator.getService(IWorkbenchPart.class);
    }

    public static class PanelIdParameterValues implements IParameterValues {

        @Override
        public Map<String,String> getParameterValues() {
            final Map<String,String> values = new HashMap<>();
            for (ResultSetPanelDescriptor pd : ResultSetPresentationRegistry.getInstance().getAllPanels()) {
                values.put(pd.getLabel(), pd.getId());
            }
            return values;
        }

    }
}
