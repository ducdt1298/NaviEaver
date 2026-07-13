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

import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CLabel;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Spinner;
import org.eclipse.swt.widgets.Text;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBIcon;
import org.jkiss.dbeaver.model.DBPImage;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.model.navigator.DBNNode;
import org.jkiss.dbeaver.model.task.DBTScheduler;
import org.jkiss.dbeaver.model.task.DBTSchedulerDescriptor;
import org.jkiss.dbeaver.model.task.DBTTask;
import org.jkiss.dbeaver.model.task.DBTTaskExecutionListener;
import org.jkiss.dbeaver.model.task.DBTTaskManager;
import org.jkiss.dbeaver.model.task.DBTTaskScheduleConfiguration;
import org.jkiss.dbeaver.model.task.DBTTaskType;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.actions.backup.AutoBackupHandler.BackupScope;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NaviEaver: reusable "configure a scheduled backup" form. Extracted from the old AutoBackupDialog so the
 * same form can live inside a tab of {@link ScheduledBackupsDialog}. Builds the Target / Schedule /
 * Destination / Options sections plus Save / Reset buttons; validation is surfaced through the {@link Host}
 * on the enclosing dialog's header band. Handles both "new" and "edit an existing task" modes and switches
 * PostgreSQL/MySQL specifics live when the target changes.
 */
public class BackupConfigPanel {

    private static final Log log = Log.getLog(BackupConfigPanel.class);

    // InstanceScope node/key shared with BackgroundTrayManager in org.jkiss.dbeaver.ui.app.standalone.
    private static final String TRAY_PREFS_NODE = "org.jkiss.dbeaver.ui.app.standalone";
    private static final String TRAY_PREF_KEY = "navieaver.autobackup.minimizeToTray";

    private static final String[] FREQ_LABELS = {"Every N minutes", "Hourly", "Daily", "Weekly"};
    private static final DBTTaskScheduleConfiguration.Frequency[] FREQ_VALUES = {
        DBTTaskScheduleConfiguration.Frequency.MINUTELY,
        DBTTaskScheduleConfiguration.Frequency.HOURLY,
        DBTTaskScheduleConfiguration.Frequency.DAILY,
        DBTTaskScheduleConfiguration.Frequency.WEEKLY
    };
    private static final String[] DAY_LABELS = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
    private static final int[] DAY_VALUES = {
        Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY,
        Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
    };

    /** Hooks into the enclosing dialog (header-band messages, tab switching, shell). */
    public interface Host {
        void setError(@Nullable String message);   // null clears the error / restores the default message
        void onSaved(DBTTask task);                 // called after a successful save
        Shell getShell();
    }

    private final Host host;
    private BackupScope scope;
    @Nullable
    private DBTTask existingTask;

    private CLabel targetLabel;
    private Text folderText;
    private Combo frequencyCombo;
    private Spinner intervalSpinner;
    private Spinner hourSpinner;
    private Spinner minuteSpinner;
    private final Button[] dayButtons = new Button[DAY_LABELS.length];
    private Label formatLabel;
    private Combo formatCombo;
    private Button runNowCheck;
    private Button minimizeToTrayCheck;
    private Button saveButton;

    public BackupConfigPanel(Composite parent, Host host) {
        this.host = host;
        createContents(parent);
    }

    private void createContents(Composite parent) {
        Composite content = new Composite(parent, SWT.NONE);
        GridLayout contentLayout = new GridLayout(1, false);
        contentLayout.marginWidth = 12;
        contentLayout.marginHeight = 12;
        contentLayout.verticalSpacing = 10;
        content.setLayout(contentLayout);
        content.setLayoutData(new GridData(GridData.FILL_BOTH));

        createTargetSection(content);
        createScheduleSection(content);
        createDestinationSection(content);
        createOptionsSection(content);
        createButtonRow(content);

        updateEnablement();
    }

    private void createTargetSection(Composite parent) {
        Group group = createGroup(parent, "Target", 2);
        targetLabel = new CLabel(group, SWT.NONE);
        GridData gd = new GridData(GridData.FILL_HORIZONTAL);
        gd.verticalAlignment = SWT.CENTER;
        targetLabel.setLayoutData(gd);
        Button change = UIUtils.createPushButton(group, "Change...", null);
        change.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                openChangeTarget();
            }
        });
    }

    private void updateTargetLabel() {
        if (scope == null) {
            targetLabel.setText("(no target selected)");
            targetLabel.setImage(null);
            targetLabel.getParent().layout();
            return;
        }
        DBPImage icon = scope.schemaName != null ? DBIcon.TREE_SCHEMA : DBIcon.TREE_DATABASE;
        targetLabel.setImage(DBeaverIcons.getImage(icon));
        String conn = scope.container != null ? scope.container.getName() : "";
        StringBuilder path = new StringBuilder();
        if (!CommonUtils.isEmpty(conn)) {
            path.append(conn).append("  ›  ");
        }
        path.append(scope.databaseName);
        if (scope.schemaName != null) {
            path.append("  ›  ").append(scope.schemaName);
        }
        targetLabel.setText(path.toString());
        targetLabel.setToolTipText(scope.databaseFullId);
        targetLabel.getParent().layout();
    }

    private void openChangeTarget() {
        DBNNode node = AutoBackupHandler.pickTargetNode(host.getShell());
        if (node == null) {
            return;
        }
        try {
            BackupScope newScope = AutoBackupHandler.resolveScope(node);
            if (newScope == null || newScope.databaseFullId == null) {
                host.setError("That object can't be used as a backup target — pick a database or schema.");
                return;
            }
            this.scope = newScope;
            updateTargetLabel();
            updateFormatVisibility();
            validate();
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Scheduled Backup", "Can't resolve the selected target", e);
        }
    }

    private void createScheduleSection(Composite parent) {
        Group group = createGroup(parent, "Schedule", 2);

        frequencyCombo = UIUtils.createLabelCombo(group, "Frequency", SWT.READ_ONLY | SWT.DROP_DOWN);
        for (String label : FREQ_LABELS) {
            frequencyCombo.add(label);
        }
        frequencyCombo.select(0);
        frequencyCombo.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                updateEnablement();
                validate();
            }
        });

        intervalSpinner = UIUtils.createLabelSpinner(group, "Every (minutes)", 30, 1, 60 * 24 * 7);

        UIUtils.createControlLabel(group, "At time");
        Composite timeRow = UIUtils.createComposite(group, 3);
        timeRow.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        hourSpinner = new Spinner(timeRow, SWT.BORDER);
        hourSpinner.setValues(2, 0, 23, 0, 1, 1);
        UIUtils.createControlLabel(timeRow, ":");
        minuteSpinner = new Spinner(timeRow, SWT.BORDER);
        minuteSpinner.setValues(0, 0, 59, 0, 1, 5);

        UIUtils.createControlLabel(group, "On days");
        Composite daysRow = UIUtils.createComposite(group, DAY_LABELS.length);
        daysRow.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        for (int i = 0; i < DAY_LABELS.length; i++) {
            boolean weekday = DAY_VALUES[i] != Calendar.SATURDAY && DAY_VALUES[i] != Calendar.SUNDAY;
            dayButtons[i] = UIUtils.createCheckbox(daysRow, DAY_LABELS[i], weekday);
            dayButtons[i].addSelectionListener(new SelectionAdapter() {
                @Override
                public void widgetSelected(SelectionEvent e) {
                    validate();
                }
            });
        }
    }

    private void createDestinationSection(Composite parent) {
        Group group = createGroup(parent, "Destination", 3);

        UIUtils.createControlLabel(group, "Folder");
        folderText = new Text(group, SWT.BORDER);
        folderText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        folderText.setText(defaultFolder());
        folderText.addModifyListener(e -> validate());
        Button browse = UIUtils.createPushButton(group, "Browse...", null);
        browse.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                DirectoryDialog dd = new DirectoryDialog(host.getShell());
                dd.setText("Select backup output folder");
                String current = folderText.getText();
                if (!CommonUtils.isEmpty(current)) {
                    dd.setFilterPath(current);
                }
                String chosen = dd.open();
                if (chosen != null) {
                    folderText.setText(chosen);
                }
            }
        });

        // Format row is always built but only shown for PostgreSQL (toggled by updateFormatVisibility()).
        formatLabel = UIUtils.createControlLabel(group, "Format");
        formatCombo = new Combo(group, SWT.READ_ONLY | SWT.DROP_DOWN);
        formatCombo.add("PLAIN");
        formatCombo.add("CUSTOM");
        formatCombo.select(0);
        GridData fgd = new GridData(GridData.FILL_HORIZONTAL);
        fgd.horizontalSpan = 2;
        formatCombo.setLayoutData(fgd);
    }

    private void updateFormatVisibility() {
        boolean pg = scope != null && "pgDatabaseBackup".equals(scope.taskTypeId);
        formatLabel.setVisible(pg);
        ((GridData) formatLabel.getLayoutData()).exclude = !pg;
        formatCombo.setVisible(pg);
        ((GridData) formatCombo.getLayoutData()).exclude = !pg;
        formatLabel.getParent().layout();
    }

    private void createOptionsSection(Composite parent) {
        Group group = createGroup(parent, "Options", 1);
        runNowCheck = UIUtils.createCheckbox(group, "Run the first backup now", true);
        minimizeToTrayCheck = UIUtils.createCheckbox(group,
            "Keep NaviEaver running in the system tray when the window is closed", true);
    }

    private void createButtonRow(Composite parent) {
        Composite row = new Composite(parent, SWT.NONE);
        GridLayout rl = new GridLayout(2, false);
        rl.marginWidth = 0;
        rl.marginHeight = 0;
        row.setLayout(rl);
        GridData rgd = new GridData(SWT.END, SWT.CENTER, true, false);
        row.setLayoutData(rgd);
        Button reset = UIUtils.createPushButton(row, "Reset", null);
        reset.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                if (existingTask != null) {
                    prefillFromTask();
                } else {
                    resetToDefaults();
                }
                validate();
            }
        });
        saveButton = UIUtils.createPushButton(row, "Save backup", null);
        saveButton.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                save();
            }
        });
        host.getShell().setDefaultButton(saveButton);
    }

    private static Group createGroup(Composite parent, String title, int columns) {
        Group group = new Group(parent, SWT.NONE);
        group.setText(title);
        GridLayout layout = new GridLayout(columns, false);
        layout.marginWidth = 10;
        layout.marginHeight = 8;
        layout.horizontalSpacing = 8;
        layout.verticalSpacing = 6;
        group.setLayout(layout);
        group.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        return group;
    }

    ///////////////////////////////////////////////////////////////////////
    // Public API used by the dialog

    /**
     * Points the form at a target. Pass an existing task to edit it (prefill), or {@code null} to configure
     * a new backup for {@code scope}.
     */
    public void setTarget(BackupScope scope, @Nullable DBTTask existingTask) {
        this.scope = scope;
        this.existingTask = existingTask;
        updateTargetLabel();
        updateFormatVisibility();
        if (existingTask != null) {
            prefillFromTask();
        } else {
            resetToDefaults();
        }
        validate();
    }

    ///////////////////////////////////////////////////////////////////////
    // Enablement / validation

    private void updateEnablement() {
        DBTTaskScheduleConfiguration.Frequency freq = FREQ_VALUES[frequencyCombo.getSelectionIndex()];
        boolean interval = freq == DBTTaskScheduleConfiguration.Frequency.MINUTELY;
        boolean usesMinute = freq != DBTTaskScheduleConfiguration.Frequency.MINUTELY;
        boolean usesHour = freq == DBTTaskScheduleConfiguration.Frequency.DAILY
            || freq == DBTTaskScheduleConfiguration.Frequency.WEEKLY;
        boolean weekly = freq == DBTTaskScheduleConfiguration.Frequency.WEEKLY;

        intervalSpinner.setEnabled(interval);
        hourSpinner.setEnabled(usesHour);
        minuteSpinner.setEnabled(usesMinute);
        for (Button b : dayButtons) {
            b.setEnabled(weekly);
        }
    }

    private void validate() {
        String error = null;
        if (scope == null || scope.databaseFullId == null) {
            error = "Choose a database or schema to back up.";
        } else if (CommonUtils.isEmpty(folderText.getText().trim())) {
            error = "Choose an output folder for the backup files.";
        } else if (FREQ_VALUES[frequencyCombo.getSelectionIndex()] == DBTTaskScheduleConfiguration.Frequency.WEEKLY
            && !anyDaySelected()) {
            error = "Select at least one weekday.";
        }
        host.setError(error);
        if (saveButton != null) {
            saveButton.setEnabled(error == null);
        }
    }

    private boolean anyDaySelected() {
        for (Button b : dayButtons) {
            if (b.getSelection()) {
                return true;
            }
        }
        return false;
    }

    private String defaultFolder() {
        String home = System.getProperty("user.home");
        return home == null ? "" : (home + "\\NaviEaverBackups");
    }

    private void resetToDefaults() {
        folderText.setText(defaultFolder());
        frequencyCombo.select(0);
        intervalSpinner.setSelection(30);
        hourSpinner.setSelection(2);
        minuteSpinner.setSelection(0);
        for (int i = 0; i < dayButtons.length; i++) {
            boolean weekday = DAY_VALUES[i] != Calendar.SATURDAY && DAY_VALUES[i] != Calendar.SUNDAY;
            dayButtons[i].setSelection(weekday);
        }
        formatCombo.select(0);
        runNowCheck.setSelection(true);
        minimizeToTrayCheck.setSelection(true);
        updateEnablement();
    }

    private void prefillFromTask() {
        Map<String, Object> props = existingTask.getProperties();
        Object folder = props.get("export.outputFolder");
        if (folder != null) {
            folderText.setText(CommonUtils.toString(folder));
        }
        String fmt = CommonUtils.toString(props.get("pg.format"), "PLAIN");
        int idx = formatCombo.indexOf(fmt);
        formatCombo.select(idx >= 0 ? idx : 0);

        DBTTaskScheduleConfiguration cfg = loadScheduleConfig();
        if (cfg != null && cfg.frequency != null) {
            for (int i = 0; i < FREQ_VALUES.length; i++) {
                if (FREQ_VALUES[i] == cfg.frequency) {
                    frequencyCombo.select(i);
                    break;
                }
            }
            if (cfg.repetitionInterval > 0) {
                intervalSpinner.setSelection(cfg.repetitionInterval);
            }
            if (cfg.startTime != null) {
                Calendar c = Calendar.getInstance();
                c.setTime(cfg.startTime);
                hourSpinner.setSelection(c.get(Calendar.HOUR_OF_DAY));
                minuteSpinner.setSelection(c.get(Calendar.MINUTE));
            } else if (cfg.frequency == DBTTaskScheduleConfiguration.Frequency.HOURLY) {
                minuteSpinner.setSelection(cfg.executionMinute);
            }
            if (!CommonUtils.isEmpty(cfg.days)) {
                for (int i = 0; i < dayButtons.length; i++) {
                    dayButtons[i].setSelection(cfg.days.contains((short) DAY_VALUES[i]));
                }
            }
        }
        runNowCheck.setSelection(false);
        updateEnablement();
    }

    @Nullable
    private DBTTaskScheduleConfiguration loadScheduleConfig() {
        try {
            DBTSchedulerDescriptor sd = existingTask.getProject().getTaskManager().getRegistry().getActiveScheduler();
            if (sd != null) {
                DBTScheduler scheduler = sd.getInstance();
                if (scheduler != null) {
                    return scheduler.getScheduledTaskConfiguration(existingTask);
                }
            }
        } catch (Exception e) {
            log.debug("Can't load existing schedule for prefill", e);
        }
        return null;
    }

    ///////////////////////////////////////////////////////////////////////
    // Save

    /** Persists the task + schedule. Returns true on success (host is notified). */
    public boolean save() {
        if (scope == null || scope.databaseFullId == null) {
            host.setError("Choose a database or schema to back up.");
            return false;
        }
        String folder = folderText.getText().trim();
        // Store folder with backslashes: DBFFileSystemManager.getPathFromString treats a "C:/..." value as
        // a URI (scheme "C") and fails ("File system schema 'C' not recognized"); "C:\..." is a plain path.
        folder = folder.replace('/', '\\');

        DBTTaskScheduleConfiguration.Frequency freq = FREQ_VALUES[frequencyCombo.getSelectionIndex()];
        DBTTaskScheduleConfiguration cfg = buildScheduleConfig(freq);

        DBTTask savedTask;
        try {
            DBPProject project = scope.container.getProject();
            DBTTaskManager taskManager = project.getTaskManager();
            DBTTaskType taskType = taskManager.getRegistry().getTaskType(scope.taskTypeId);
            if (taskType == null) {
                host.setError("Backup task type '" + scope.taskTypeId + "' is not available.");
                return false;
            }

            Map<String, Object> props = buildTaskProperties(folder);
            DBTTask task = existingTask;
            if (task == null) {
                String label = "Auto backup " + scope.getLabel();
                task = taskManager.getTaskByName(label);
            }
            if (task != null) {
                task.setProperties(props);
                taskManager.updateTaskConfiguration(task);
            } else {
                task = taskManager.createTask(taskType, "Auto backup " + scope.getLabel(),
                    "Scheduled by NaviEaver", null, props);
            }
            savedTask = task;

            DBTSchedulerDescriptor schedulerDescriptor = taskManager.getRegistry().getActiveScheduler();
            if (schedulerDescriptor != null) {
                DBTScheduler scheduler = schedulerDescriptor.getInstance();
                if (scheduler != null) {
                    scheduler.setTaskSchedule(task, cfg);
                }
            } else {
                DBWorkbench.getPlatformUI().showWarningNotification("Scheduled Backup",
                    "Background scheduling is currently available on Windows only. The backup was saved but will not run automatically on this OS.");
            }

            setMinimizeToTrayPref(minimizeToTrayCheck.getSelection());

            if (runNowCheck.getSelection()) {
                runTaskNow(taskManager, task);
            }
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Scheduled Backup", "Failed to configure the scheduled backup", e);
            return false;
        }

        host.onSaved(savedTask);
        return true;
    }

    private DBTTaskScheduleConfiguration buildScheduleConfig(DBTTaskScheduleConfiguration.Frequency freq) {
        DBTTaskScheduleConfiguration cfg = new DBTTaskScheduleConfiguration();
        cfg.frequency = freq;
        switch (freq) {
            case MINUTELY -> cfg.repetitionInterval = intervalSpinner.getSelection();
            case HOURLY -> cfg.executionMinute = minuteSpinner.getSelection();
            case DAILY -> cfg.startTime = timeOfDay();
            case WEEKLY -> {
                cfg.startTime = timeOfDay();
                List<Short> days = new ArrayList<>();
                for (int i = 0; i < dayButtons.length; i++) {
                    if (dayButtons[i].getSelection()) {
                        days.add((short) DAY_VALUES[i]);
                    }
                }
                cfg.days = days;
            }
            default -> {
            }
        }
        return cfg;
    }

    private java.util.Date timeOfDay() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, hourSpinner.getSelection());
        c.set(Calendar.MINUTE, minuteSpinner.getSelection());
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTime();
    }

    private Map<String, Object> buildTaskProperties(String folder) {
        Map<String, Object> props = new LinkedHashMap<>();
        // NaviEaver: marker so this task is managed only by the "Scheduled Backups" screen and hidden
        // from the generic Database Tasks view (DatabaseTasksTree filters on this key).
        props.put("navieaver.autoBackup", true);
        // Native-tool settings resolve the connection from these keys (AbstractNativeToolSettings
        // load/saveSettings); without them settings.getDataSourceContainer() is null -> NPE at runtime.
        props.put("project", scope.container.getProject().getName());
        props.put("dataSource", scope.container.getId());
        props.put("export.outputFolder", folder);
        props.put("export.outputFilePattern", "dump-${database}-${timestamp}.sql");

        Map<String, Object> entry = new LinkedHashMap<>();
        List<Map<String, Object>> exportObjects = new ArrayList<>();
        exportObjects.add(entry);
        props.put("exportObjects", exportObjects);

        if ("pgDatabaseBackup".equals(scope.taskTypeId)) {
            entry.put("database", scope.databaseFullId);
            if (scope.schemaName != null) {
                entry.put("schemas", List.of(scope.schemaName));
            }
            props.put("pg.format", formatCombo.getText());
        } else {
            // MySQL: catalog-scoped, no schema layer.
            entry.put("catalog", scope.databaseFullId);
        }
        return props;
    }

    private void runTaskNow(DBTTaskManager taskManager, DBTTask task) {
        try {
            taskManager.scheduleTask(task, new DBTTaskExecutionListener() {
                @Override
                public void taskStarted(DBTTask task) {
                }

                @Override
                public void taskFinished(DBTTask task, Object result, Throwable error, Object settings) {
                    if (error != null) {
                        log.error("Initial backup run failed", error);
                    }
                }

                @Override
                public void subTaskFinished(DBTTask task, Throwable error, Object settings) {
                }
            });
        } catch (Exception e) {
            log.error("Can't start initial backup", e);
        }
    }

    private static void setMinimizeToTrayPref(boolean enabled) {
        try {
            var node = InstanceScope.INSTANCE.getNode(TRAY_PREFS_NODE);
            node.putBoolean(TRAY_PREF_KEY, enabled);
            node.flush();
        } catch (Exception e) {
            log.debug("Can't persist minimize-to-tray preference", e);
        }
    }
}
