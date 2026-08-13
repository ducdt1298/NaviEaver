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
package org.jkiss.dbeaver.ui.actions.conntransfer;

import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBPDataSourceFolder;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.dialogs.ActiveWizardPage;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * NaviEaver: first page of the export wizard - pick the project and the connections to export, and review
 * the key/certificate files that will travel inside the archive.
 */
public class ExportConnectionsPageSelect extends ActiveWizardPage<ExportConnectionsWizard> {

    private final List<DBPProject> projects = new ArrayList<>();
    private final Set<DBPDataSourceContainer> initialSelection;

    private DBPProject selectedProject;
    private Combo projectCombo;
    private Table connectionTable;
    private Table filesTable;

    protected ExportConnectionsPageSelect(@Nullable DBPProject initialProject, @NotNull Set<DBPDataSourceContainer> initialSelection) {
        super("Select connections");
        this.selectedProject = initialProject;
        this.initialSelection = initialSelection;
        setTitle("Select connections");
        setDescription("Choose the connections to put into the portable archive.");
    }

    @Override
    public void createControl(Composite parent) {
        Composite composite = UIUtils.createComposite(parent, 1);
        composite.setLayoutData(new GridData(GridData.FILL_BOTH));

        Composite projectPanel = UIUtils.createComposite(composite, 2);
        projectPanel.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        projectCombo = UIUtils.createLabelCombo(projectPanel, "Project", SWT.DROP_DOWN | SWT.READ_ONLY);
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            if (project.isOpen() && project.getDataSourceRegistry() != null) {
                projects.add(project);
                projectCombo.add(project.getName());
            }
        }
        if (selectedProject == null && !projects.isEmpty()) {
            selectedProject = projects.get(0);
        }
        projectCombo.select(Math.max(0, projects.indexOf(selectedProject)));
        projectCombo.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                int index = projectCombo.getSelectionIndex();
                if (index >= 0 && index < projects.size()) {
                    selectedProject = projects.get(index);
                    loadConnections();
                }
            }
        });

        UIUtils.createControlLabel(composite, "Connections");
        connectionTable = new Table(composite, SWT.BORDER | SWT.CHECK | SWT.MULTI | SWT.FULL_SELECTION);
        connectionTable.setHeaderVisible(true);
        connectionTable.setLinesVisible(true);
        GridData gd = new GridData(GridData.FILL_BOTH);
        gd.heightHint = UIUtils.getFontHeight(connectionTable) * 12;
        connectionTable.setLayoutData(gd);
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Name");
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Driver");
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Address");
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Folder");
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Password");
        connectionTable.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                if (e.detail == SWT.CHECK) {
                    refreshFiles();
                    updatePageCompletion();
                }
            }
        });

        Composite buttonsPanel = UIUtils.createComposite(composite, 2);
        UIUtils.createDialogButton(buttonsPanel, "Select all", new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                setAllChecked(true);
            }
        });
        UIUtils.createDialogButton(buttonsPanel, "Deselect all", new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                setAllChecked(false);
            }
        });

        UIUtils.createControlLabel(composite, "Key and certificate files referenced by these connections");
        filesTable = new Table(composite, SWT.BORDER | SWT.FULL_SELECTION);
        filesTable.setHeaderVisible(true);
        filesTable.setLinesVisible(true);
        GridData filesGd = new GridData(GridData.FILL_HORIZONTAL);
        filesGd.heightHint = UIUtils.getFontHeight(filesTable) * 6;
        filesTable.setLayoutData(filesGd);
        UIUtils.createTableColumn(filesTable, SWT.LEFT, "Connection");
        UIUtils.createTableColumn(filesTable, SWT.LEFT, "File type");
        UIUtils.createTableColumn(filesTable, SWT.LEFT, "Path");
        UIUtils.createTableColumn(filesTable, SWT.LEFT, "Status");

        loadConnections();

        setControl(composite);
    }

    private void setAllChecked(boolean checked) {
        for (TableItem item : connectionTable.getItems()) {
            item.setChecked(checked);
        }
        refreshFiles();
        updatePageCompletion();
    }

    private void loadConnections() {
        connectionTable.removeAll();
        if (selectedProject == null || selectedProject.getDataSourceRegistry() == null) {
            refreshFiles();
            updatePageCompletion();
            return;
        }
        List<DBPDataSourceContainer> dataSources =
            new ArrayList<>(selectedProject.getDataSourceRegistry().getDataSources());
        dataSources.sort(Comparator.comparing(DBPDataSourceContainer::getName, String.CASE_INSENSITIVE_ORDER));
        for (DBPDataSourceContainer dataSource : dataSources) {
            if (dataSource.isTemporary()) {
                continue;
            }
            TableItem item = new TableItem(connectionTable, SWT.NONE);
            item.setImage(0, DBeaverIcons.getImage(dataSource.getDriver().getIcon()));
            item.setText(0, dataSource.getName());
            item.setText(1, dataSource.getDriver().getName());
            item.setText(2, getAddress(dataSource));
            DBPDataSourceFolder folder = dataSource.getFolder();
            item.setText(3, folder == null ? "" : folder.getFolderPath());
            item.setText(4, dataSource.isSavePassword() ? "Saved - included" : "Not saved - not included");
            item.setData(dataSource);
            // Nothing is pre-checked unless it was selected in the navigator - exporting credentials must
            // always be a deliberate choice
            item.setChecked(initialSelection.contains(dataSource));
        }
        UIUtils.packColumns(connectionTable);
        refreshFiles();
        updatePageCompletion();
    }

    private void refreshFiles() {
        if (filesTable == null) {
            return;
        }
        filesTable.removeAll();
        Collection<ConnectionExportProcessor.ReferencedFile> files =
            ConnectionExportProcessor.scanReferencedFiles(getSelectedDataSources());
        for (ConnectionExportProcessor.ReferencedFile file : files) {
            TableItem item = new TableItem(filesTable, SWT.NONE);
            item.setText(0, file.connectionName());
            item.setText(1, file.label());
            item.setText(2, file.filePath());
            item.setText(3, file.status().getTitle());
        }
        if (files.isEmpty()) {
            TableItem item = new TableItem(filesTable, SWT.NONE);
            item.setText(0, "");
            item.setText(1, "");
            item.setText(2, "");
            item.setText(3, "No key or certificate files referenced");
        }
        UIUtils.packColumns(filesTable);
    }

    @NotNull
    private static String getAddress(@NotNull DBPDataSourceContainer dataSource) {
        String host = dataSource.getConnectionConfiguration().getHostName();
        if (!CommonUtils.isEmpty(host)) {
            String database = dataSource.getConnectionConfiguration().getDatabaseName();
            return CommonUtils.isEmpty(database) ? host : host + "/" + database;
        }
        return CommonUtils.notEmpty(dataSource.getConnectionConfiguration().getUrl());
    }

    @NotNull
    public List<DBPDataSourceContainer> getSelectedDataSources() {
        List<DBPDataSourceContainer> result = new ArrayList<>();
        if (connectionTable == null) {
            return result;
        }
        for (TableItem item : connectionTable.getItems()) {
            if (item.getChecked() && item.getData() instanceof DBPDataSourceContainer dataSource) {
                result.add(dataSource);
            }
        }
        return result;
    }

    @Nullable
    public DBPProject getSelectedProject() {
        return selectedProject;
    }

    @Override
    protected boolean determinePageCompletion() {
        if (getSelectedDataSources().isEmpty()) {
            setErrorMessage("Select at least one connection");
            return false;
        }
        setErrorMessage(null);
        return true;
    }
}
