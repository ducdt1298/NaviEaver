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

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionContextDefaults;
import org.jkiss.dbeaver.model.navigator.DBNDataSource;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseNode;
import org.jkiss.dbeaver.model.navigator.DBNModel;
import org.jkiss.dbeaver.model.navigator.DBNNode;
import org.jkiss.dbeaver.model.navigator.DBNProject;
import org.jkiss.dbeaver.model.navigator.DBNProjectDatabases;
import org.jkiss.dbeaver.model.struct.DBSInstance;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSCatalog;
import org.jkiss.dbeaver.model.struct.rdb.DBSSchema;
import org.jkiss.dbeaver.model.task.DBTTask;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.navigator.NavigatorUtils;
import org.jkiss.dbeaver.ui.navigator.dialogs.ObjectBrowserDialog;
import org.jkiss.utils.CommonUtils;

import java.util.List;
import java.util.Map;

/**
 * NaviEaver: "Auto Backup..." context-menu action on navigator connection / database / schema nodes.
 * Resolves the backup scope, then opens {@link AutoBackupDialog} to configure the schedule and output.
 */
public class AutoBackupHandler extends AbstractHandler {

    private static final Log log = Log.getLog(AutoBackupHandler.class);

    // Datasource provider id -> backup task type id.
    private static final Map<String, String> PROVIDER_BACKUP_TASKS = Map.of(
        "postgresql", "pgDatabaseBackup",
        "mysql", "mysqlDatabaseBackup"
    );

    // Datasource provider id -> restore task type id (for quick restore of a dump file).
    private static final Map<String, String> PROVIDER_RESTORE_TASKS = Map.of(
        "postgresql", "pgDatabaseRestore",
        "mysql", "mysqlDatabaseRestore"
    );

    @Override
    public Object execute(ExecutionEvent event) throws ExecutionException {
        ISelection selection = HandlerUtil.getCurrentSelection(event);
        DBNNode node = NavigatorUtils.getSelectedNode(selection);
        if (node == null || !isSupported(node)) {
            return null;
        }
        openForNode(HandlerUtil.getActiveShell(event), node);
        return null;
    }

    /**
     * Resolves the backup scope for a navigator node and opens the Auto Backup dialog. Shared by the
     * navigator context action and the Scheduled Backups manager's "New..." button.
     */
    public static void openForNode(@NotNull org.eclipse.swt.widgets.Shell shell, @NotNull DBNNode node) {
        if (!isSupported(node)) {
            DBWorkbench.getPlatformUI().showWarningMessageBox(
                "Scheduled Backup",
                "Automatic backup is not supported for this object. Pick a PostgreSQL or MySQL database or schema.");
            return;
        }
        BackupScope scope;
        try {
            scope = resolveScope(node);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("Scheduled Backup", "Can't determine backup target", e);
            return;
        }
        if (scope == null || scope.databaseFullId == null) {
            DBWorkbench.getPlatformUI().showWarningMessageBox(
                "Scheduled Backup",
                "Could not resolve a database to back up. Connect first, then pick a specific database or schema.");
            return;
        }
        // Open the unified Scheduled Backups screen on its Configure tab, pre-scoped to this target.
        new ScheduledBackupsDialog(shell, scope).open();
    }

    /**
     * Restore task type id for a datasource provider, or {@code null} if restore isn't supported.
     */
    @Nullable
    public static String restoreTaskType(@Nullable String providerId) {
        return providerId == null ? null : PROVIDER_RESTORE_TASKS.get(providerId);
    }

    /**
     * Builds the generic (ext-independent) properties map for a one-off restore of {@code filePath} into
     * {@code target}. Mirrors how backup builds its map; keys verified against the native restore settings
     * classes (PostgreDatabaseRestoreSettings / MySQLScriptExecuteSettings + AbstractNativeToolSettings).
     */
    @NotNull
    public static Map<String, Object> buildRestoreProperties(
        @NotNull BackupScope target, @NotNull String restoreTaskTypeId, @NotNull String filePath)
    {
        // Store with backslashes: a "C:/..." value is parsed as a URI (scheme "C") and fails validation.
        String file = filePath.replace('/', '\\');
        Map<String, Object> props = new java.util.LinkedHashMap<>();
        // Marker so any transient restore task stays hidden from the Database Tasks view.
        props.put("navieaver.autoBackup", true);
        props.put("project", target.container.getProject().getName());
        props.put("dataSource", target.container.getId());
        // Generic target list read by AbstractNativeToolSettings (target catalog/database full ids).
        props.put("databaseObjects", List.of(target.databaseFullId));

        if ("pgDatabaseRestore".equals(restoreTaskTypeId)) {
            props.put("pg.restore.inputFile", file);
            props.put("pg.restore.database", target.databaseFullId);
            // Plain .sql dumps restore via psql (PLAIN); archive dumps via pg_restore (CUSTOM).
            props.put("pg.format", file.toLowerCase(java.util.Locale.ROOT).endsWith(".sql") ? "PLAIN" : "CUSTOM");
        } else {
            // MySQL: streams the file into the mysql client; target catalog comes from databaseObjects.
            props.put("inputFile", file);
        }
        return props;
    }

    /**
     * Opens the navigator object browser to pick a backup target (connection / database / schema).
     * Shared by the manager's "New..." and the Auto Backup dialog's "Change..." button.
     */
    @Nullable
    public static DBNNode pickTargetNode(@NotNull org.eclipse.swt.widgets.Shell shell) {
        DBPProject project = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        if (project == null) {
            return null;
        }
        DBNModel navModel = project.getNavigatorModel();
        if (navModel == null) {
            return null;
        }
        DBNProject projectNode = navModel.getRoot().getProjectNode(project);
        DBNProjectDatabases rootNode = projectNode == null ? null : projectNode.getDatabases();
        if (rootNode == null) {
            return null;
        }
        return ObjectBrowserDialog.selectObject(
            shell,
            "Select a database or schema to back up",
            rootNode,
            null,
            new Class[]{DBSInstance.class, DBSObjectContainer.class},
            new Class[]{DBPDataSource.class, DBSCatalog.class, DBSSchema.class},
            null);
    }

    /**
     * Resolves the {@link BackupScope} (connection, task type, database + optional schema) from a
     * navigator node. Returns {@code null} if the node is unsupported or no database can be resolved.
     */
    @Nullable
    public static BackupScope resolveScope(@NotNull DBNNode node) throws Exception {
        DBPDataSourceContainer container = getContainer(node);
        if (container == null) {
            return null;
        }
        String taskTypeId = PROVIDER_BACKUP_TASKS.get(container.getDriver().getProviderId());
        if (taskTypeId == null) {
            return null;
        }

        DBSCatalog[] catalog = new DBSCatalog[1];
        DBSSchema[] schema = new DBSSchema[1];

        if (node instanceof DBNDataSource) {
            // Connection node — resolve the connection's default (or first) database.
            UIUtils.runInProgressService(monitor -> {
                try {
                    catalog[0] = resolveDefaultCatalog(monitor, container);
                } catch (DBException e) {
                    throw new java.lang.reflect.InvocationTargetException(e);
                }
            });
        } else if (node instanceof DBNDatabaseNode dbNode) {
            DBSObject object = dbNode.getObject();
            if (object instanceof DBSSchema s) {
                schema[0] = s;
                catalog[0] = DBUtils.getParentOfType(DBSCatalog.class, s);
            } else if (object instanceof DBSCatalog c) {
                catalog[0] = c;
            }
        }

        if (catalog[0] == null) {
            return null;
        }
        BackupScope scope = new BackupScope();
        scope.container = container;
        scope.taskTypeId = taskTypeId;
        scope.databaseFullId = DBUtils.getObjectFullId(catalog[0]);
        scope.databaseName = catalog[0].getName();
        scope.schemaName = schema[0] != null ? schema[0].getName() : null;
        return scope;
    }

    @Nullable
    private static DBSCatalog resolveDefaultCatalog(@NotNull org.jkiss.dbeaver.model.runtime.DBRProgressMonitor monitor, @NotNull DBPDataSourceContainer container) throws DBException {
        DBPDataSource dataSource = container.getDataSource();
        if (dataSource == null) {
            // Connection not open yet — open it so we can enumerate databases.
            monitor.subTask("Connecting to " + container.getName());
            container.connect(monitor, true, true);
            dataSource = container.getDataSource();
            if (dataSource == null) {
                throw new DBException("Could not open connection '" + container.getName() + "'");
            }
        }
        DBCExecutionContext context = dataSource.getDefaultInstance().getDefaultContext(monitor, true);
        DBCExecutionContextDefaults defaults = context.getContextDefaults();
        if (defaults != null && defaults.getDefaultCatalog() != null) {
            return defaults.getDefaultCatalog();
        }
        if (dataSource instanceof DBSObjectContainer soc) {
            for (DBSObject child : soc.getChildren(monitor)) {
                if (child instanceof DBSCatalog c) {
                    return c;
                }
            }
        }
        return null;
    }

    public static boolean isSupported(@Nullable DBNNode node) {
        DBPDataSourceContainer container = getContainer(node);
        if (container == null || !PROVIDER_BACKUP_TASKS.containsKey(container.getDriver().getProviderId())) {
            return false;
        }
        if (node instanceof DBNDataSource) {
            return true;
        }
        if (node instanceof DBNDatabaseNode dbNode) {
            DBSObject object = dbNode.getObject();
            return object instanceof DBSCatalog || object instanceof DBSSchema;
        }
        return false;
    }

    @Nullable
    private static DBPDataSourceContainer getContainer(@Nullable DBNNode node) {
        if (node instanceof DBNDatabaseNode dbNode) {
            return dbNode.getDataSourceContainer();
        }
        return null;
    }

    /**
     * Reconstructs a {@link BackupScope} from an existing auto-backup task's properties — used by the
     * Scheduled Backups manager to open the dialog in EDIT mode without a navigator node.
     */
    @Nullable
    @SuppressWarnings("unchecked")
    public static BackupScope scopeFromTask(@NotNull DBTTask task) {
        Map<String, Object> props = task.getProperties();
        String dsId = CommonUtils.toString(props.get("dataSource"), null);
        if (dsId == null) {
            return null;
        }
        DBPDataSourceContainer container = task.getProject().getDataSourceRegistry().getDataSource(dsId);
        if (container == null) {
            return null;
        }
        BackupScope scope = new BackupScope();
        scope.container = container;
        scope.taskTypeId = task.getType().getId();
        Object exportObjects = props.get("exportObjects");
        if (exportObjects instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof Map<?, ?> e0) {
            Object dbId = e0.containsKey("database") ? e0.get("database") : e0.get("catalog");
            scope.databaseFullId = CommonUtils.toString(dbId, null);
            scope.databaseName = scope.databaseFullId == null ? "" : DBUtils.getObjectNameFromId(scope.databaseFullId);
            Object schemas = e0.get("schemas");
            if (schemas instanceof List<?> sl && !sl.isEmpty()) {
                scope.schemaName = CommonUtils.toString(sl.get(0), null);
            }
        }
        return scope;
    }

    /**
     * Resolved backup target passed to the dialog.
     */
    public static class BackupScope {
        public DBPDataSourceContainer container;
        public String taskTypeId;
        public String databaseFullId;
        public String databaseName;
        @Nullable
        public String schemaName;

        @NotNull
        public String getLabel() {
            return schemaName != null ? databaseName + "." + schemaName : databaseName;
        }
    }
}
