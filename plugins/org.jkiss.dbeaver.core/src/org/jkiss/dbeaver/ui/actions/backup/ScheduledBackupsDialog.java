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
package org.jkiss.dbeaver.ui.actions.backup;

import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.IMessageProvider;
import org.eclipse.jface.viewers.TableViewer;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.layout.RowLayout;
import org.eclipse.swt.program.Program;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.model.navigator.DBNNode;
import org.jkiss.dbeaver.model.task.DBTScheduler;
import org.jkiss.dbeaver.model.task.DBTSchedulerDescriptor;
import org.jkiss.dbeaver.model.task.DBTTask;
import org.jkiss.dbeaver.model.task.DBTTaskExecutionListener;
import org.jkiss.dbeaver.model.task.DBTTaskManager;
import org.jkiss.dbeaver.model.task.DBTTaskRun;
import org.jkiss.dbeaver.model.task.DBTTaskScheduleConfiguration;
import org.jkiss.dbeaver.model.task.DBTTaskScheduleInfo;
import org.jkiss.dbeaver.model.task.DBTTaskType;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIIcon;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.dialogs.BaseTitleDialog;
import org.jkiss.utils.CommonUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * NaviEaver: single "Scheduled Backups" screen. Merges the old create-dialog and manage-dialog into one
 * tabbed window (separate from DBeaver's Database Tasks view — only tasks carrying the
 * {@code navieaver.autoBackup} marker appear here):
 * <ul>
 *   <li><b>Backups</b> tab — schedules table (left) beside the generated dump files of the selected
 *       schedule (right), with quick Restore.</li>
 *   <li><b>Configure</b> tab — the {@link BackupConfigPanel} form used to create or edit a schedule.</li>
 * </ul>
 */
public class ScheduledBackupsDialog extends BaseTitleDialog implements BackupConfigPanel.Host {

    private static final Log log = Log.getLog(ScheduledBackupsDialog.class);
    private static final String MARKER = "navieaver.autoBackup";
    private static final SimpleDateFormat TS = new SimpleDateFormat("yyyy-MM-dd HH:mm");
    private static final String[] BACKUP_EXTENSIONS = {".sql", ".dump", ".backup", ".tar", ".gz", ".zip"};
    private static final String DEFAULT_MESSAGE =
        "Automatic backups that run in the background on a schedule.";

    private CTabFolder tabFolder;
    private CTabItem backupsTab;
    private CTabItem configTab;
    private BackupConfigPanel configPanel;

    // Schedules (left).
    private TableViewer schedulesViewer;
    private final List<DBTTask> scheduleRows = new ArrayList<>();
    private Button editButton;
    private Button deleteButton;
    private Button runButton;
    private Button openFolderButton;
    private Button toggleButton;

    // Files (right).
    private Label filesHeader;
    private TableViewer filesViewer;
    private final List<Path> fileRows = new ArrayList<>();
    private Button restoreButton;
    private Button openFileButton;
    private Button revealButton;
    private Button deleteFileButton;

    @Nullable
    private final AutoBackupHandler.BackupScope initialScope;

    /** Opens on the Backups (manage) tab. */
    public ScheduledBackupsDialog(Shell parentShell) {
        this(parentShell, null);
    }

    /** Opens on the Configure tab, pre-scoped to a new backup for {@code initialScope}. */
    public ScheduledBackupsDialog(Shell parentShell, @Nullable AutoBackupHandler.BackupScope initialScope) {
        super(parentShell, UIIcon.NAVIEAVER_LOGO);
        this.initialScope = initialScope;
    }

    @Override
    protected boolean isResizable() {
        return true;
    }

    @Override
    protected Composite createDialogArea(Composite parent) {
        getShell().setText("Scheduled Backups");
        Composite area = (Composite) super.createDialogArea(parent);
        setTitle("Scheduled Backups");
        setTitleImage(DBeaverIcons.getImage(UIIcon.NAVIEAVER_LOGO));
        setMessage(DEFAULT_MESSAGE);

        tabFolder = new CTabFolder(area, SWT.TOP | SWT.FLAT | SWT.BORDER);
        GridData folderGd = new GridData(GridData.FILL_BOTH);
        folderGd.widthHint = 940;
        folderGd.heightHint = 600;
        tabFolder.setLayoutData(folderGd);

        // Configure tab first (left), then Backups.
        createConfigTab(tabFolder);
        createBackupsTab(tabFolder);

        reload();

        if (initialScope != null) {
            configPanel.setTarget(initialScope, null);
            tabFolder.setSelection(configTab);
        } else {
            tabFolder.setSelection(backupsTab);
        }
        return area;
    }

    ///////////////////////////////////////////////////////////////////////
    // Backups (manage) tab

    private void createBackupsTab(CTabFolder folder) {
        backupsTab = new CTabItem(folder, SWT.NONE);
        backupsTab.setText("Backups");

        SashForm sash = new SashForm(folder, SWT.HORIZONTAL);
        backupsTab.setControl(sash);

        createSchedulesPane(sash);
        createFilesPane(sash);
        sash.setWeights(new int[]{52, 48});
    }

    private void createSchedulesPane(Composite parent) {
        Composite pane = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 8;
        layout.marginHeight = 8;
        pane.setLayout(layout);

        UIUtils.createControlLabel(pane, "Schedules");

        schedulesViewer = new TableViewer(pane, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table table = schedulesViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        table.setLayoutData(new GridData(GridData.FILL_BOTH));
        UIUtils.createTableColumn(table, SWT.LEFT, "Target");
        UIUtils.createTableColumn(table, SWT.LEFT, "Frequency");
        UIUtils.createTableColumn(table, SWT.LEFT, "Next run");
        UIUtils.createTableColumn(table, SWT.LEFT, "Last run");
        table.addSelectionListener(new org.eclipse.swt.events.SelectionAdapter() {
            @Override
            public void widgetSelected(org.eclipse.swt.events.SelectionEvent e) {
                onScheduleSelected();
            }
        });
        table.addListener(SWT.MouseDoubleClick, e -> editSelectedSchedule());

        Composite buttons = new Composite(pane, SWT.NONE);
        RowLayout rl = new RowLayout(SWT.HORIZONTAL);
        rl.wrap = true;
        rl.marginLeft = 0;
        rl.marginRight = 0;
        rl.pack = false;
        buttons.setLayout(rl);
        buttons.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        createRowButton(buttons, "New...", this::newSchedule);
        editButton = createRowButton(buttons, "Edit...", this::editSelectedSchedule);
        deleteButton = createRowButton(buttons, "Delete", this::deleteSelectedSchedule);
        runButton = createRowButton(buttons, "Run now", this::runSelectedSchedule);
        toggleButton = createRowButton(buttons, "Disable", this::toggleSelectedSchedule);
        openFolderButton = createRowButton(buttons, "Open folder", this::openScheduleFolder);
    }

    private void createFilesPane(Composite parent) {
        Composite pane = new Composite(parent, SWT.NONE);
        GridLayout layout = new GridLayout(1, false);
        layout.marginWidth = 8;
        layout.marginHeight = 8;
        pane.setLayout(layout);

        filesHeader = UIUtils.createControlLabel(pane, "Backup files");
        filesHeader.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

        filesViewer = new TableViewer(pane, SWT.BORDER | SWT.FULL_SELECTION | SWT.SINGLE);
        Table table = filesViewer.getTable();
        table.setHeaderVisible(true);
        table.setLinesVisible(true);
        table.setLayoutData(new GridData(GridData.FILL_BOTH));
        UIUtils.createTableColumn(table, SWT.LEFT, "Name");
        UIUtils.createTableColumn(table, SWT.RIGHT, "Size");
        UIUtils.createTableColumn(table, SWT.LEFT, "Created");
        table.addSelectionListener(new org.eclipse.swt.events.SelectionAdapter() {
            @Override
            public void widgetSelected(org.eclipse.swt.events.SelectionEvent e) {
                updateFileButtons();
            }
        });
        table.addListener(SWT.MouseDoubleClick, e -> openSelectedFile());

        Composite buttons = new Composite(pane, SWT.NONE);
        RowLayout rl = new RowLayout(SWT.HORIZONTAL);
        rl.wrap = true;
        rl.pack = false;
        buttons.setLayout(rl);
        buttons.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        restoreButton = createRowButton(buttons, "Restore...", this::restoreSelectedFile);
        openFileButton = createRowButton(buttons, "Open", this::openSelectedFile);
        revealButton = createRowButton(buttons, "Reveal in folder", this::revealSelectedFile);
        deleteFileButton = createRowButton(buttons, "Delete file", this::deleteSelectedFile);
    }

    private Button createRowButton(Composite parent, String text, Runnable action) {
        Button b = UIUtils.createPushButton(parent, text, null);
        b.addSelectionListener(new org.eclipse.swt.events.SelectionAdapter() {
            @Override
            public void widgetSelected(org.eclipse.swt.events.SelectionEvent e) {
                action.run();
            }
        });
        return b;
    }

    ///////////////////////////////////////////////////////////////////////
    // Configure tab

    private void createConfigTab(CTabFolder folder) {
        configTab = new CTabItem(folder, SWT.NONE);
        configTab.setText("Configure");

        Composite host = new Composite(folder, SWT.NONE);
        host.setLayout(new GridLayout(1, false));
        configTab.setControl(host);
        configPanel = new BackupConfigPanel(host, this);
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        // Only a Close button — schedule/file actions apply immediately; the Configure tab has its own Save.
        createButton(parent, IDialogConstants.CLOSE_ID, IDialogConstants.CLOSE_LABEL, true);
    }

    @Override
    protected void buttonPressed(int buttonId) {
        if (buttonId == IDialogConstants.CLOSE_ID) {
            setReturnCode(OK);
            close();
        } else {
            super.buttonPressed(buttonId);
        }
    }

    ///////////////////////////////////////////////////////////////////////
    // BackupConfigPanel.Host

    @Override
    public void setError(@Nullable String message) {
        if (message == null) {
            setMessage(DEFAULT_MESSAGE);
        } else {
            setMessage(message, IMessageProvider.ERROR);
        }
    }

    @Override
    public void onSaved(DBTTask task) {
        reload();
        tabFolder.setSelection(backupsTab);
        setMessage(DEFAULT_MESSAGE);
        selectSchedule(task);
    }

    ///////////////////////////////////////////////////////////////////////
    // Schedules data

    private void reload() {
        scheduleRows.clear();
        for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
            DBTTaskManager tm = project.getTaskManager();
            if (tm == null) {
                continue;
            }
            for (DBTTask task : tm.getAllTasks()) {
                Map<String, Object> props = task.getProperties();
                boolean isAutoBackup = props.containsKey(MARKER) || props.containsKey("navieaver.schedule");
                if (!isAutoBackup || isRestoreTask(task)) {
                    continue;
                }
                // Backfill the marker on tasks created before it existed, so they stay hidden from the
                // Database Tasks view and remain identifiable even after their schedule is removed.
                if (!props.containsKey(MARKER)) {
                    props.put(MARKER, true);
                    try {
                        tm.updateTaskConfiguration(task);
                    } catch (Exception e) {
                        log.debug("Can't backfill auto-backup marker", e);
                    }
                }
                scheduleRows.add(task);
            }
        }
        Table table = schedulesViewer.getTable();
        table.removeAll();
        for (DBTTask task : scheduleRows) {
            TableItem item = new TableItem(table, SWT.NONE);
            item.setText(new String[]{
                CommonUtils.notEmpty(task.getName()).replaceFirst("^Auto backup ", ""),
                frequencyText(task),
                nextRunText(task),
                lastRunText(task)
            });
        }
        UIUtils.packColumns(table, true);
        onScheduleSelected();
    }

    private static boolean isRestoreTask(DBTTask task) {
        String typeId = task.getType() == null ? "" : task.getType().getId();
        return typeId.toLowerCase(Locale.ROOT).contains("restore");
    }

    @Nullable
    private DBTTask getSelectedSchedule() {
        int idx = schedulesViewer.getTable().getSelectionIndex();
        return idx >= 0 && idx < scheduleRows.size() ? scheduleRows.get(idx) : null;
    }

    private void selectSchedule(DBTTask task) {
        int idx = scheduleRows.indexOf(task);
        if (idx >= 0) {
            schedulesViewer.getTable().setSelection(idx);
            onScheduleSelected();
        }
    }

    private void onScheduleSelected() {
        DBTTask task = getSelectedSchedule();
        boolean sel = task != null;
        editButton.setEnabled(sel);
        deleteButton.setEnabled(sel);
        runButton.setEnabled(sel);
        openFolderButton.setEnabled(sel && !CommonUtils.isEmpty(folderOf(task)));
        toggleButton.setEnabled(sel);
        if (sel) {
            toggleButton.setText(hasSchedule(task) ? "Disable" : "Enable");
            toggleButton.getParent().layout();
        }
        loadFilesFor(task);
    }

    @Nullable
    private static String folderOf(@Nullable DBTTask task) {
        return task == null ? null : CommonUtils.toString(task.getProperties().get("export.outputFolder"), null);
    }

    private static boolean hasSchedule(DBTTask task) {
        return task.getProperties().get("navieaver.schedule") instanceof Map;
    }

    ///////////////////////////////////////////////////////////////////////
    // Schedule actions

    private void newSchedule() {
        DBNNode node = AutoBackupHandler.pickTargetNode(getShell());
        if (node == null) {
            return;
        }
        try {
            AutoBackupHandler.BackupScope scope = AutoBackupHandler.resolveScope(node);
            if (scope == null || scope.databaseFullId == null) {
                DBWorkbench.getPlatformUI().showWarningMessageBox("Scheduled Backup",
                    "Pick a PostgreSQL or MySQL database or schema.");
                return;
            }
            configPanel.setTarget(scope, null);
            tabFolder.setSelection(configTab);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Scheduled Backup", "Can't resolve the selected target", e);
        }
    }

    private void editSelectedSchedule() {
        DBTTask task = getSelectedSchedule();
        if (task == null) {
            return;
        }
        AutoBackupHandler.BackupScope scope = AutoBackupHandler.scopeFromTask(task);
        if (scope == null) {
            DBWorkbench.getPlatformUI().showWarningMessageBox("Scheduled Backup",
                "Can't resolve the connection for this backup (it may have been deleted).");
            return;
        }
        configPanel.setTarget(scope, task);
        tabFolder.setSelection(configTab);
    }

    private void deleteSelectedSchedule() {
        DBTTask task = getSelectedSchedule();
        if (task == null) {
            return;
        }
        if (!UIUtils.confirmAction(getShell(), "Delete backup",
            "Delete scheduled backup “" + task.getName() + "”?\nExisting dump files are not removed.")) {
            return;
        }
        try {
            task.getProject().getTaskManager().deleteTaskConfiguration(task);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Delete backup", "Can't delete backup", e);
        }
        reload();
    }

    private void runSelectedSchedule() {
        DBTTask task = getSelectedSchedule();
        if (task == null) {
            return;
        }
        try {
            task.getProject().getTaskManager().scheduleTask(task, new SimpleListener("Manual backup run failed"));
            DBWorkbench.getPlatformUI().showNotification("Scheduled Backup",
                "Backup “" + task.getName() + "” started.", false, null);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Run backup", "Can't run backup", e);
        }
    }

    private void openScheduleFolder() {
        String folder = folderOf(getSelectedSchedule());
        if (!CommonUtils.isEmpty(folder)) {
            Program.launch(folder);
        }
    }

    private void toggleSelectedSchedule() {
        DBTTask task = getSelectedSchedule();
        if (task == null) {
            return;
        }
        DBTScheduler scheduler = getScheduler(task);
        if (scheduler == null) {
            DBWorkbench.getPlatformUI().showWarningMessageBox("Scheduled Backup",
                "Background scheduling is available on Windows only.");
            return;
        }
        try {
            if (hasSchedule(task)) {
                // Disable: remove the schedule but keep the task (stays hidden from Database Tasks view).
                scheduler.removeTaskSchedule(task, scheduler.getScheduledTaskInfo(task));
                reload();
            } else {
                // Enable: reopen the form to reconfigure a schedule.
                AutoBackupHandler.BackupScope scope = AutoBackupHandler.scopeFromTask(task);
                if (scope != null) {
                    configPanel.setTarget(scope, task);
                    tabFolder.setSelection(configTab);
                }
            }
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Scheduled Backup", "Can't change backup state", e);
        }
    }

    @Nullable
    private DBTScheduler getScheduler(DBTTask task) {
        try {
            DBTSchedulerDescriptor sd = task.getProject().getTaskManager().getRegistry().getActiveScheduler();
            return sd == null ? null : sd.getInstance();
        } catch (Exception e) {
            log.debug("Can't get scheduler", e);
            return null;
        }
    }

    ///////////////////////////////////////////////////////////////////////
    // Backup files (right pane)

    private void loadFilesFor(@Nullable DBTTask task) {
        fileRows.clear();
        Table table = filesViewer.getTable();
        table.removeAll();
        String folder = folderOf(task);
        if (task == null) {
            filesHeader.setText("Backup files");
        } else if (CommonUtils.isEmpty(folder)) {
            filesHeader.setText("Backup files — no folder configured");
        } else {
            Path dir = Paths.get(folder);
            if (Files.isDirectory(dir)) {
                try (Stream<Path> stream = Files.list(dir)) {
                    stream.filter(Files::isRegularFile)
                        .filter(ScheduledBackupsDialog::isBackupFile)
                        .sorted(Comparator.comparingLong(ScheduledBackupsDialog::lastModified).reversed())
                        .forEach(fileRows::add);
                } catch (IOException e) {
                    log.debug("Can't list backup folder " + folder, e);
                }
            }
            filesHeader.setText(fileRows.isEmpty()
                ? "Backup files — none found in " + folder
                : "Backup files (" + fileRows.size() + ")");
            for (Path p : fileRows) {
                TableItem item = new TableItem(table, SWT.NONE);
                item.setText(new String[]{
                    p.getFileName().toString(),
                    humanSize(sizeOf(p)),
                    TS.format(new java.util.Date(lastModified(p)))
                });
            }
        }
        UIUtils.packColumns(table, true);
        filesHeader.getParent().layout();
        updateFileButtons();
    }

    private static boolean isBackupFile(Path p) {
        String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String ext : BACKUP_EXTENSIONS) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private static long lastModified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    private static long sizeOf(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0;
        }
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
        }
        return String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024));
    }

    @Nullable
    private Path getSelectedFile() {
        int idx = filesViewer.getTable().getSelectionIndex();
        return idx >= 0 && idx < fileRows.size() ? fileRows.get(idx) : null;
    }

    private void updateFileButtons() {
        boolean sel = getSelectedFile() != null;
        restoreButton.setEnabled(sel && getSelectedSchedule() != null);
        openFileButton.setEnabled(sel);
        revealButton.setEnabled(sel);
        deleteFileButton.setEnabled(sel);
    }

    private void openSelectedFile() {
        Path file = getSelectedFile();
        if (file != null) {
            Program.launch(file.toString());
        }
    }

    private void revealSelectedFile() {
        Path file = getSelectedFile();
        if (file != null && file.getParent() != null) {
            Program.launch(file.getParent().toString());
        }
    }

    private void deleteSelectedFile() {
        Path file = getSelectedFile();
        if (file == null) {
            return;
        }
        if (!UIUtils.confirmAction(getShell(), "Delete backup file",
            "Permanently delete the dump file “" + file.getFileName() + "”?")) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            DBWorkbench.getPlatformUI().showError("Delete backup file", "Can't delete file", e);
        }
        loadFilesFor(getSelectedSchedule());
    }

    private void restoreSelectedFile() {
        Path file = getSelectedFile();
        DBTTask schedule = getSelectedSchedule();
        if (file == null || schedule == null) {
            return;
        }
        // Let the user choose the target DB (may differ from the source of the dump).
        DBNNode node = AutoBackupHandler.pickTargetNode(getShell());
        if (node == null) {
            return;
        }
        AutoBackupHandler.BackupScope target;
        try {
            target = AutoBackupHandler.resolveScope(node);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Restore", "Can't resolve the restore target", e);
            return;
        }
        if (target == null || target.databaseFullId == null) {
            DBWorkbench.getPlatformUI().showWarningMessageBox("Restore",
                "Pick a PostgreSQL or MySQL database as the restore target.");
            return;
        }
        String restoreType = AutoBackupHandler.restoreTaskType(target.container.getDriver().getProviderId());
        if (restoreType == null) {
            DBWorkbench.getPlatformUI().showWarningMessageBox("Restore",
                "Restore isn't supported for this database type.");
            return;
        }
        if (!UIUtils.confirmAction(getShell(), "Restore backup",
            "Restore “" + file.getFileName() + "”\ninto “" + target.getLabel() + "” (" + target.container.getName() + ")?\n\n"
                + "Existing data in the target may be overwritten.")) {
            return;
        }
        runRestore(target, restoreType, file);
    }

    private void runRestore(AutoBackupHandler.BackupScope target, String restoreType, Path file) {
        try {
            DBTTaskManager taskManager = target.container.getProject().getTaskManager();
            DBTTaskType taskType = taskManager.getRegistry().getTaskType(restoreType);
            if (taskType == null) {
                DBWorkbench.getPlatformUI().showWarningMessageBox("Restore",
                    "Restore task type '" + restoreType + "' is not available.");
                return;
            }
            Map<String, Object> props = AutoBackupHandler.buildRestoreProperties(target, restoreType, file.toString());
            DBTTask task = taskManager.createTask(taskType,
                "Restore " + target.getLabel() + " @ " + System.nanoTime(),
                "One-off restore by NaviEaver", null, props);
            taskManager.scheduleTask(task, new DBTTaskExecutionListener() {
                @Override
                public void taskStarted(DBTTask task) {
                }

                @Override
                public void taskFinished(DBTTask task, Object result, Throwable error, Object settings) {
                    // Remove the transient restore task so it never lingers in tasks.json.
                    try {
                        task.getProject().getTaskManager().deleteTaskConfiguration(task);
                    } catch (Exception e) {
                        log.debug("Can't delete transient restore task", e);
                    }
                    if (error != null) {
                        log.error("Restore failed", error);
                        DBWorkbench.getPlatformUI().showError("Restore", "Restore failed", error);
                    } else {
                        DBWorkbench.getPlatformUI().showNotification("Restore",
                            "Restore of “" + file.getFileName() + "” finished.", false, null);
                    }
                }

                @Override
                public void subTaskFinished(DBTTask task, Throwable error, Object settings) {
                }
            });
            DBWorkbench.getPlatformUI().showNotification("Restore",
                "Restoring “" + file.getFileName() + "” into " + target.getLabel() + "…", false, null);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Restore", "Can't start restore", e);
        }
    }

    ///////////////////////////////////////////////////////////////////////
    // Display helpers

    private String frequencyText(DBTTask task) {
        DBTScheduler scheduler = getScheduler(task);
        DBTTaskScheduleConfiguration cfg = null;
        if (scheduler != null) {
            try {
                cfg = scheduler.getScheduledTaskConfiguration(task);
            } catch (Exception e) {
                log.debug(e);
            }
        }
        if (cfg == null || cfg.frequency == null) {
            return "Paused";
        }
        String hhmm = cfg.startTime == null ? "" : new SimpleDateFormat("HH:mm").format(cfg.startTime);
        return switch (cfg.frequency) {
            case MINUTELY -> "Every " + cfg.repetitionInterval + " min";
            case HOURLY -> "Hourly at :" + String.format("%02d", cfg.executionMinute);
            case DAILY -> "Daily at " + hhmm;
            case WEEKLY -> "Weekly " + weekdays(cfg) + " " + hhmm;
            default -> cfg.frequency.name();
        };
    }

    private static String weekdays(DBTTaskScheduleConfiguration cfg) {
        if (CommonUtils.isEmpty(cfg.days)) {
            return "(every day)";
        }
        String[] names = {"", "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
        List<String> out = new ArrayList<>();
        for (Short d : cfg.days) {
            int v = d;
            if (v >= Calendar.SUNDAY && v <= Calendar.SATURDAY) {
                out.add(names[v]);
            }
        }
        return String.join(",", out);
    }

    private String nextRunText(DBTTask task) {
        DBTScheduler scheduler = getScheduler(task);
        if (scheduler == null) {
            return "";
        }
        DBTTaskScheduleInfo info = scheduler.getScheduledTaskInfo(task);
        return info == null ? "" : CommonUtils.notEmpty(info.getNextRunInfo());
    }

    private String lastRunText(DBTTask task) {
        DBTTaskRun run = task.getLastRun();
        if (run == null) {
            return "—";
        }
        String when = TS.format(run.getStartTime());
        return when + (run.isRunSuccess() ? "  ✓" : "  ✗ " + CommonUtils.notEmpty(run.getErrorMessage()));
    }

    /** Minimal execution listener that just logs failures. */
    private static class SimpleListener implements DBTTaskExecutionListener {
        private final String failMessage;

        SimpleListener(String failMessage) {
            this.failMessage = failMessage;
        }

        @Override
        public void taskStarted(DBTTask task) {
        }

        @Override
        public void taskFinished(DBTTask task, Object result, Throwable error, Object settings) {
            if (error != null) {
                log.error(failMessage, error);
            }
        }

        @Override
        public void subTaskFinished(DBTTask task, Throwable error, Object settings) {
        }
    }
}
