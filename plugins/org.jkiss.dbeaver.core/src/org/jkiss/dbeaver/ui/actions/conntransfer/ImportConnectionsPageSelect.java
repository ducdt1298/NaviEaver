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

import org.eclipse.jface.dialogs.IMessageProvider;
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
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.controls.ConnectionFolderSelector;
import org.jkiss.dbeaver.ui.dialogs.ActiveWizardPage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * NaviEaver: second page of the import wizard - which connections to import, where to put them and what to
 * do when a connection with the same id or name already exists.
 */
public class ImportConnectionsPageSelect extends ActiveWizardPage<ImportConnectionsWizard> {

    private final List<DBPProject> projects = new ArrayList<>();

    private DBPProject targetProject;
    private Combo projectCombo;
    private Combo conflictCombo;
    private Table connectionTable;
    private ConnectionFolderSelector folderSelector;

    protected ImportConnectionsPageSelect(@Nullable DBPProject initialProject) {
        super("Select connections to import");
        this.targetProject = initialProject;
        setTitle("Connections to import");
        setDescription("Choose what to import and where to put it.");
    }

    @Override
    public void createControl(Composite parent) {
        Composite composite = UIUtils.createComposite(parent, 1);
        composite.setLayoutData(new GridData(GridData.FILL_BOTH));

        Composite settingsPanel = UIUtils.createComposite(composite, 2);
        settingsPanel.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

        projectCombo = UIUtils.createLabelCombo(settingsPanel, "Target project", SWT.DROP_DOWN | SWT.READ_ONLY);
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            if (project.isOpen() && project.getDataSourceRegistry() != null) {
                projects.add(project);
                projectCombo.add(project.getName());
            }
        }
        if (targetProject == null && !projects.isEmpty()) {
            targetProject = projects.get(0);
        }
        projectCombo.select(Math.max(0, projects.indexOf(targetProject)));
        projectCombo.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                int index = projectCombo.getSelectionIndex();
                if (index >= 0 && index < projects.size()) {
                    targetProject = projects.get(index);
                    folderSelector.loadConnectionFolders(targetProject);
                    refreshStatus();
                }
            }
        });

        folderSelector = new ConnectionFolderSelector(settingsPanel);
        folderSelector.loadConnectionFolders(targetProject);

        conflictCombo = UIUtils.createLabelCombo(settingsPanel, "If a connection already exists", SWT.DROP_DOWN | SWT.READ_ONLY);
        for (ConnectionImportProcessor.ConflictPolicy policy : ConnectionImportProcessor.ConflictPolicy.values()) {
            conflictCombo.add(policy.getTitle());
        }
        conflictCombo.select(0);
        conflictCombo.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                refreshStatus();
            }
        });

        UIUtils.createControlLabel(composite, "Connections found in the archive");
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
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Status");
        connectionTable.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                if (e.detail == SWT.CHECK && e.item instanceof TableItem item
                    && item.getData() instanceof ConnectionImportProcessor.ImportEntry entry
                ) {
                    entry.setChecked(item.getChecked());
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

        setControl(composite);
        // The table is filled in activatePage(), so nothing can be complete yet
        setPageComplete(false);
    }

    private void setAllChecked(boolean checked) {
        for (TableItem item : connectionTable.getItems()) {
            item.setChecked(checked);
            if (item.getData() instanceof ConnectionImportProcessor.ImportEntry entry) {
                entry.setChecked(checked);
            }
        }
        updatePageCompletion();
    }

    @Override
    public void activatePage() {
        connectionTable.removeAll();
        ConnectionImportProcessor.ArchiveContents contents = getWizard().getArchiveContents();
        if (contents != null) {
            for (ConnectionImportProcessor.ImportEntry entry : contents.entries()) {
                TableItem item = new TableItem(connectionTable, SWT.NONE);
                item.setText(0, entry.getName());
                item.setText(1, entry.getDriverLabel());
                item.setText(2, entry.getTarget());
                item.setText(3, entry.getFolder());
                item.setData(entry);
                item.setChecked(entry.isChecked());
            }
        }
        refreshStatus();
        super.activatePage();
    }

    /** Recomputes the Status column - it depends on the target project and the conflict policy. */
    private void refreshStatus() {
        if (connectionTable == null) {
            return;
        }
        Set<String> existingIds = new HashSet<>();
        Set<String> existingNames = new HashSet<>();
        if (targetProject != null && targetProject.getDataSourceRegistry() != null) {
            for (DBPDataSourceContainer ds : targetProject.getDataSourceRegistry().getDataSources()) {
                existingIds.add(ds.getId());
                existingNames.add(ds.getName());
            }
        }
        ConnectionImportProcessor.ConflictPolicy policy = getConflictPolicy();
        for (TableItem item : connectionTable.getItems()) {
            if (!(item.getData() instanceof ConnectionImportProcessor.ImportEntry entry)) {
                continue;
            }
            List<String> notes = new ArrayList<>();
            if (existingIds.contains(entry.getId()) || existingNames.contains(entry.getName())) {
                notes.add("Already exists - " + policy.getTitle().toLowerCase());
            } else {
                notes.add("New");
            }
            if (!entry.isDriverInstalled()) {
                notes.add("driver not installed: " + entry.getDriverId());
            }
            item.setText(4, String.join("; ", notes));
        }
        UIUtils.packColumns(connectionTable);
        updateDriverWarning();
        updatePageCompletion();
    }

    private void updateDriverWarning() {
        boolean missingDriver = getSelectedEntries().stream().anyMatch(e -> !e.isDriverInstalled());
        if (missingDriver) {
            setMessage(
                "Some selected connections use a driver that is not installed here. "
                    + "They will be imported, but the driver must be installed before connecting.",
                IMessageProvider.WARNING);
        } else {
            setMessage(null);
        }
    }

    @NotNull
    public List<ConnectionImportProcessor.ImportEntry> getSelectedEntries() {
        List<ConnectionImportProcessor.ImportEntry> result = new ArrayList<>();
        if (connectionTable == null) {
            return result;
        }
        for (TableItem item : connectionTable.getItems()) {
            if (item.getChecked() && item.getData() instanceof ConnectionImportProcessor.ImportEntry entry) {
                result.add(entry);
            }
        }
        return result;
    }

    @Nullable
    public DBPProject getTargetProject() {
        return targetProject;
    }

    @Nullable
    public DBPDataSourceFolder getTargetFolder() {
        return folderSelector == null ? null : folderSelector.getFolder();
    }

    @NotNull
    public ConnectionImportProcessor.ConflictPolicy getConflictPolicy() {
        int index = conflictCombo == null ? 0 : conflictCombo.getSelectionIndex();
        ConnectionImportProcessor.ConflictPolicy[] values = ConnectionImportProcessor.ConflictPolicy.values();
        return index >= 0 && index < values.length ? values[index] : ConnectionImportProcessor.ConflictPolicy.CREATE_COPY;
    }

    @Override
    protected boolean determinePageCompletion() {
        if (getSelectedEntries().isEmpty()) {
            setErrorMessage("Select at least one connection");
            return false;
        }
        setErrorMessage(null);
        return true;
    }
}
