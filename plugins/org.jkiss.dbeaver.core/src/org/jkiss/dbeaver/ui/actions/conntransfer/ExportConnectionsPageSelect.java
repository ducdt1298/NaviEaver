/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2025 DBeaver Corp and others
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
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBIcon;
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
import java.util.Locale;
import java.util.Set;

public class ExportConnectionsPageSelect extends ActiveWizardPage<ExportConnectionsWizard> {

    /**
     * Both tables hold values that can be arbitrarily long (a JDBC URL, an absolute path to a key file).
     * {@link UIUtils#packColumns} only shrinks columns once the table has a size, which it has not while the
     * page is being built - so without an explicit budget the packed columns decide the wizard width.
     */
    private static final int TABLE_WIDTH_CHARS = 52;
    private static final int MAX_COLUMN_WIDTH_CHARS = 18;

    /**
     * The check state lives here rather than on the {@link TableItem} - the table is rebuilt whenever the
     * filter changes, and a connection hidden by the filter must keep whatever the user decided about it.
     */
    private static final class Entry {
        private final DBPDataSourceContainer dataSource;
        private boolean checked;

        private Entry(@NotNull DBPDataSourceContainer dataSource, boolean checked) {
            this.dataSource = dataSource;
            this.checked = checked;
        }
    }

    private final List<DBPProject> projects = new ArrayList<>();
    private final Set<DBPDataSourceContainer> initialSelection;
    private final List<Entry> entries = new ArrayList<>();

    private DBPProject selectedProject;
    private Combo projectCombo;
    private Text filterText;
    private Table connectionTable;
    private Label counterLabel;
    private Group filesGroup;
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

        createHeader(composite);
        createConnectionTable(composite);
        createSelectionBar(composite);
        createFilesGroup(composite);

        loadConnections();

        setControl(composite);
    }

    /** Project picker on the left, filter box on the right - both narrow the list below. */
    private void createHeader(@NotNull Composite parent) {
        Composite header = UIUtils.createComposite(parent, 3);
        header.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

        projectCombo = UIUtils.createLabelCombo(header, "Project", SWT.DROP_DOWN | SWT.READ_ONLY);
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

        filterText = new Text(header, SWT.BORDER | SWT.SEARCH | SWT.ICON_SEARCH | SWT.ICON_CANCEL);
        filterText.setMessage("Filter by name, driver or address");
        GridData filterGd = new GridData(GridData.HORIZONTAL_ALIGN_END);
        filterGd.widthHint = UIUtils.getFontHeight(filterText) * 22;
        filterText.setLayoutData(filterGd);
        filterText.addModifyListener(e -> refreshTable());
    }

    private void createConnectionTable(@NotNull Composite parent) {
        connectionTable = new Table(parent, SWT.BORDER | SWT.CHECK | SWT.MULTI | SWT.FULL_SELECTION);
        connectionTable.setHeaderVisible(true);
        connectionTable.setLinesVisible(true);
        GridData gd = new GridData(GridData.FILL_BOTH);
        gd.heightHint = UIUtils.getFontHeight(connectionTable) * 12;
        gd.widthHint = UIUtils.getFontHeight(connectionTable) * TABLE_WIDTH_CHARS;
        connectionTable.setLayoutData(gd);
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Name");
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Driver");
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Address");
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Folder");
        UIUtils.createTableColumn(connectionTable, SWT.LEFT, "Password");
        connectionTable.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                if (e.detail == SWT.CHECK && e.item instanceof TableItem item && item.getData() instanceof Entry entry) {
                    entry.checked = item.getChecked();
                    onSelectionChanged();
                }
            }
        });
        // A double click is a faster way to flip a row than hitting the small checkbox
        connectionTable.addListener(SWT.MouseDoubleClick, event -> {
            TableItem item = connectionTable.getItem(new Point(event.x, event.y));
            if (item != null && item.getData() instanceof Entry entry) {
                entry.checked = !entry.checked;
                item.setChecked(entry.checked);
                onSelectionChanged();
            }
        });
    }

    /** Select all / Deselect all on the left, "N of M selected" on the right. */
    private void createSelectionBar(@NotNull Composite parent) {
        Composite bar = UIUtils.createComposite(parent, 3);
        bar.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

        UIUtils.createDialogButton(bar, "Select all", new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                setAllChecked(true);
            }
        });
        UIUtils.createDialogButton(bar, "Deselect all", new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                setAllChecked(false);
            }
        });

        counterLabel = new Label(bar, SWT.RIGHT);
        counterLabel.setLayoutData(new GridData(GridData.FILL_HORIZONTAL | GridData.VERTICAL_ALIGN_CENTER));
    }

    /**
     * Key and certificate files are an exception, not the rule - the whole group stays out of the layout
     * until the current selection actually references one.
     */
    private void createFilesGroup(@NotNull Composite parent) {
        filesGroup = new Group(parent, SWT.NONE);
        filesGroup.setText("Key and certificate files");
        GridLayout groupLayout = new GridLayout(1, false);
        groupLayout.marginWidth = 8;
        groupLayout.marginHeight = 6;
        filesGroup.setLayout(groupLayout);
        filesGroup.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

        filesTable = new Table(filesGroup, SWT.BORDER | SWT.FULL_SELECTION);
        filesTable.setHeaderVisible(true);
        filesTable.setLinesVisible(true);
        GridData filesGd = new GridData(GridData.FILL_HORIZONTAL);
        filesGd.heightHint = UIUtils.getFontHeight(filesTable) * 5;
        filesGd.widthHint = UIUtils.getFontHeight(filesTable) * TABLE_WIDTH_CHARS;
        filesTable.setLayoutData(filesGd);
        UIUtils.createTableColumn(filesTable, SWT.LEFT, "Connection");
        UIUtils.createTableColumn(filesTable, SWT.LEFT, "File type");
        UIUtils.createTableColumn(filesTable, SWT.LEFT, "Path");
        UIUtils.createTableColumn(filesTable, SWT.LEFT, "Status");
    }

    private void loadConnections() {
        entries.clear();
        if (selectedProject != null && selectedProject.getDataSourceRegistry() != null) {
            List<DBPDataSourceContainer> dataSources =
                new ArrayList<>(selectedProject.getDataSourceRegistry().getDataSources());
            dataSources.sort(Comparator.comparing(DBPDataSourceContainer::getName, String.CASE_INSENSITIVE_ORDER));
            for (DBPDataSourceContainer dataSource : dataSources) {
                if (dataSource.isTemporary()) {
                    continue;
                }
                // Nothing is pre-checked unless it was selected in the navigator - exporting credentials must
                // always be a deliberate choice
                entries.add(new Entry(dataSource, initialSelection.contains(dataSource)));
            }
        }
        refreshTable();
    }

    /** Rebuilds the visible rows from {@link #entries}, honouring the filter box. */
    private void refreshTable() {
        if (connectionTable == null) {
            return;
        }
        String filter = filterText == null ? "" : filterText.getText().trim().toLowerCase(Locale.ROOT);
        connectionTable.setRedraw(false);
        try {
            connectionTable.removeAll();
            for (Entry entry : entries) {
                if (!matches(entry, filter)) {
                    continue;
                }
                DBPDataSourceContainer dataSource = entry.dataSource;
                TableItem item = new TableItem(connectionTable, SWT.NONE);
                item.setImage(0, DBeaverIcons.getImage(dataSource.getDriver().getIcon()));
                item.setText(0, dataSource.getName());
                item.setText(1, dataSource.getDriver().getName());
                item.setText(2, getAddress(dataSource));
                DBPDataSourceFolder folder = dataSource.getFolder();
                item.setText(3, folder == null ? "" : folder.getFolderPath());
                if (dataSource.isSavePassword()) {
                    item.setText(4, "Saved - included");
                    item.setImage(4, DBeaverIcons.getImage(DBIcon.SMALL_INFO));
                } else {
                    item.setText(4, "Not saved - not included");
                    item.setImage(4, DBeaverIcons.getImage(DBIcon.SMALL_WARNING));
                }
                item.setData(entry);
                item.setChecked(entry.checked);
            }
            packColumns(connectionTable);
        } finally {
            connectionTable.setRedraw(true);
        }
        onSelectionChanged();
    }

    private static boolean matches(@NotNull Entry entry, @NotNull String filter) {
        if (filter.isEmpty()) {
            return true;
        }
        DBPDataSourceContainer dataSource = entry.dataSource;
        return contains(dataSource.getName(), filter)
            || contains(dataSource.getDriver().getName(), filter)
            || contains(getAddress(dataSource), filter);
    }

    private static boolean contains(@Nullable String value, @NotNull String filter) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(filter);
    }

    private void setAllChecked(boolean checked) {
        // Only what the filter currently shows - "select all" over hidden rows would be a nasty surprise
        for (TableItem item : connectionTable.getItems()) {
            item.setChecked(checked);
            if (item.getData() instanceof Entry entry) {
                entry.checked = checked;
            }
        }
        onSelectionChanged();
    }

    private void onSelectionChanged() {
        updateCounter();
        refreshFiles();
        updatePageCompletion();
    }

    private void updateCounter() {
        if (counterLabel == null || counterLabel.isDisposed()) {
            return;
        }
        int selected = getSelectedDataSources().size();
        int total = entries.size();
        int shown = connectionTable.getItemCount();
        String text = selected + " of " + total + " selected";
        if (shown < total) {
            text += "  (" + shown + " shown)";
        }
        counterLabel.setText(text);
        counterLabel.getParent().layout();
    }

    private void refreshFiles() {
        if (filesTable == null) {
            return;
        }
        Collection<ConnectionExportProcessor.ReferencedFile> files =
            ConnectionExportProcessor.scanReferencedFiles(getSelectedDataSources());

        filesTable.removeAll();
        for (ConnectionExportProcessor.ReferencedFile file : files) {
            TableItem item = new TableItem(filesTable, SWT.NONE);
            item.setText(0, file.connectionName());
            item.setText(1, file.label());
            item.setText(2, file.filePath());
            item.setText(3, file.status().getTitle());
            item.setImage(3, DBeaverIcons.getImage(
                file.status() == ConnectionExportProcessor.FileStatus.EMBEDDED
                    ? DBIcon.SMALL_INFO
                    : DBIcon.SMALL_WARNING));
        }
        packColumns(filesTable);

        filesGroup.setText("Key and certificate files (" + files.size() + ")");
        setGroupVisible(!files.isEmpty());
        warnAboutFiles(files);
    }

    private void setGroupVisible(boolean visible) {
        GridData gd = (GridData) filesGroup.getLayoutData();
        if (gd.exclude == !visible) {
            // Already in the requested state - laying out again would just flicker
            return;
        }
        gd.exclude = !visible;
        filesGroup.setVisible(visible);
        filesGroup.getParent().layout(true, true);
    }

    /** A file that cannot travel with the archive is the one thing on this page worth a header message. */
    private void warnAboutFiles(@NotNull Collection<ConnectionExportProcessor.ReferencedFile> files) {
        List<String> problems = new ArrayList<>();
        for (ConnectionExportProcessor.ReferencedFile file : files) {
            if (file.status() != ConnectionExportProcessor.FileStatus.EMBEDDED) {
                problems.add(file.connectionName() + " - " + file.label());
            }
        }
        if (problems.isEmpty()) {
            setMessage(null);
        } else {
            setMessage(
                problems.size() + " referenced file(s) will not travel with the archive - see the list below",
                IMessageProvider.WARNING);
        }
    }

    /** Packs to content, then caps whatever grew past its share so one long value cannot widen the dialog. */
    private static void packColumns(@NotNull Table table) {
        UIUtils.packColumns(table);
        int maxWidth = UIUtils.getFontHeight(table) * MAX_COLUMN_WIDTH_CHARS;
        for (TableColumn column : table.getColumns()) {
            if (column.getWidth() > maxWidth) {
                column.setWidth(maxWidth);
            }
        }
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
        for (Entry entry : entries) {
            if (entry.checked) {
                result.add(entry.dataSource);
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
