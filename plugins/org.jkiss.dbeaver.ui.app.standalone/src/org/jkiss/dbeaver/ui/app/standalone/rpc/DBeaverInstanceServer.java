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

package org.jkiss.dbeaver.ui.app.standalone.rpc;


import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.app.DBPPlatformDesktop;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.model.cli.ApplicationInstanceServer;
import org.jkiss.dbeaver.model.cli.CLIProcessResult;
import org.jkiss.dbeaver.model.cli.InstanceServerProperties;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.ActionUtils;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.actions.datasource.DataSourceHandler;
import org.jkiss.dbeaver.ui.app.standalone.DBeaverApplication;
import org.jkiss.dbeaver.ui.app.standalone.DBeaverCommandLine;
import org.jkiss.dbeaver.ui.editors.EditorUtils;
import org.jkiss.dbeaver.ui.editors.sql.handlers.SQLEditorHandlerOpenEditor;
import org.jkiss.dbeaver.ui.editors.sql.handlers.SQLNavigatorContext;
import org.jkiss.dbeaver.utils.DataSourceUtils;
import org.jkiss.dbeaver.utils.GeneralUtils;
import org.jkiss.dbeaver.utils.SystemVariablesResolver;
import org.jkiss.utils.CommonUtils;
import org.jkiss.utils.HttpConstants;
import org.jkiss.utils.rest.RestClient;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * DBeaver instance controller.
 */
public class DBeaverInstanceServer extends ApplicationInstanceServer<IInstanceController> implements IInstanceController {

    private static final Log log = Log.getLog(DBeaverInstanceServer.class);
    private DBPDataSourceContainer dataSourceContainer = null;

    private final List<File> filesToConnect = new ArrayList<>();

    private DBeaverInstanceServer() throws IOException {
        super(IInstanceController.class);
    }

    @NotNull
    public static DBeaverInstanceServer createServer() throws IOException {
        return new DBeaverInstanceServer();
    }

    @Nullable
    public static IInstanceController createClient() {
        return createClient(null);
    }

    /**
     * NaviEaver: finds ANY other live NaviEaver instance registered for the given workspace and returns a
     * reachable client to it. Unlike {@link #createClient(Path)} (which only checks the current process's own
     * registry entry), this scans every registered PID except our own — so a freshly launched second instance
     * can hand off to the one already holding the workspace (e.g. minimized to the tray) instead of failing to
     * lock and showing a conflict dialog.
     */
    @Nullable
    public static IInstanceController createReachableClient(@Nullable Path workspacePath) {
        final Path path = getConfigPath(workspacePath);
        if (Files.notExists(path)) {
            return null;
        }
        java.util.Properties props = new java.util.Properties();
        try (Reader reader = Files.newBufferedReader(path)) {
            props.load(reader);
        } catch (IOException e) {
            log.debug("Can't read instance registry: " + e.getMessage());
            return null;
        }
        long selfPid = ProcessHandle.current().pid();
        String prefix = InstanceServerProperties.PROPERTY_INSTANCE + ".";
        java.util.Set<Long> pids = new java.util.LinkedHashSet<>();
        for (String key : props.stringPropertyNames()) {
            if (key.startsWith(prefix)) {
                int dot = key.indexOf('.', prefix.length());
                if (dot > 0) {
                    try {
                        pids.add(Long.parseLong(key.substring(prefix.length(), dot)));
                    } catch (NumberFormatException ignored) {
                        // skip malformed key
                    }
                }
            }
        }
        for (Long pid : pids) {
            if (pid == selfPid) {
                continue;
            }
            InstanceServerProperties sp = InstanceServerProperties.readFrom(props, pid);
            if (sp == null) {
                continue;
            }
            IInstanceController client = connectAndPing(sp);
            if (client != null) {
                return client;
            }
        }
        return null;
    }

    @Nullable
    public static IInstanceController createClient(@Nullable Path workspacePath) {
        final Path path = getConfigPath(workspacePath);

        InstanceServerProperties serverProperties = deserializeProperties(path);
        if (serverProperties == null) {
            return null;
        }
        return connectAndPing(serverProperties);
    }

    @Nullable
    private static IInstanceController connectAndPing(@NotNull InstanceServerProperties serverProperties) {
        final IInstanceController instance = RestClient
            .builder(URI.create("http://localhost:" + serverProperties.port()), IInstanceController.class)
            .setSslContext(initCustomSslContext())
            .setHeaders(Map.of(HttpConstants.HEADER_AUTHORIZATION, HttpConstants.BEARER_PREFIX + serverProperties.password()))
            .create();

        try {
            final long payload = System.currentTimeMillis();
            final long response = instance.ping(payload);

            if (response != payload) {
                throw new IllegalStateException("Invalid ping response: " + response + ", was expecting " + payload);
            }
        } catch (Throwable e) {
            log.debug("Error accessing instance server: " + e.getMessage());
            return null;
        }

        return instance;
    }

    @Nullable
    private static InstanceServerProperties deserializeProperties(@NotNull Path path) {
        if (Files.notExists(path)) {
            log.trace("No instance controller is available");
            return null;
        }

        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(path)) {
            properties.load(reader);
        } catch (IOException e) {
            log.error("Error reading instance controller configuration: " + e.getMessage());
            return null;
        }

        long pid = ProcessHandle.current().pid();
        String port = properties.getProperty(InstanceServerProperties.portKey(pid));
        String password = properties.getProperty(InstanceServerProperties.passwordKey(pid));
        String startedAt = properties.getProperty(InstanceServerProperties.startedAtKey(pid), "0");

        if (CommonUtils.isEmptyTrimmed(port)) {
            log.error("No port specified for the instance controller to connect to");
            return null;
        }
        if (CommonUtils.isEmptyTrimmed(password)) {
            log.error("No password specified for the instance controller to connect to");
            return null;
        }

        try {
            return new InstanceServerProperties(Integer.parseInt(port), password, Long.parseLong(startedAt));
        } catch (NumberFormatException e) {
            log.error("Invalid instance controller configuration: " + e.getMessage());
            return null;
        }
    }

    /**
     * init custom ssl context to avoid default trust store initialization before an application starts
     */
    @Nullable
    private static SSLContext initCustomSslContext() {
        try {
            var factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(KeyStore.getInstance(KeyStore.getDefaultType()));
            var ssl = SSLContext.getInstance("TLS");
            ssl.init(null, factory.getTrustManagers(), null);
            return ssl;
        } catch (Exception e) {
            log.error("Error init custom ssl context: " + e.getMessage(), e);
            return null;
        }
    }

    @NotNull
    @Override
    public CLIProcessResult handleCommandLine(@NotNull String[] args) {
        try {
            return DBeaverCommandLine.getInstance().executeCommandLineCommands(
                this,
                !DBeaverApplication.getInstance().isHeadlessMode(),
                true,
                args
            );
        } catch (Exception e) {
            return new CLIProcessResult(CLIProcessResult.PostAction.ERROR, "Error executing command: " + e.getMessage());
        }
    }

    @Override
    public long ping(long payload) {
        return payload;
    }

    @Override
    public void openExternalFiles(@NotNull String[] fileNames) {
        UIUtils.asyncExec(() -> {
            List<Path> paths = EditorUtils.openExternalFiles(fileNames, dataSourceContainer);
            filesToConnect.addAll(paths.stream().map(Path::toFile).toList());
        });
    }

    @Override
    public void openDatabaseConnection(@NotNull String connectionSpec) {
        // Do not log it (#3788)
        //log.debug("Open external database connection [" + connectionSpec + "]");
        InstanceConnectionParameters instanceConParameters = new InstanceConnectionParameters();
        DBPProject activeProject = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
        if (activeProject == null) {
            log.error("No active project in workspace");
            return;
        }
        dataSourceContainer = DataSourceUtils.getDataSourceBySpec(
            activeProject,
            GeneralUtils.replaceVariables(connectionSpec, SystemVariablesResolver.INSTANCE),
            instanceConParameters,
            false,
            instanceConParameters.isCreateNewConnection()
        );
        if (dataSourceContainer == null) {
            filesToConnect.clear();
            return;
        }
        if (!CommonUtils.isEmpty(filesToConnect)) {
            for (File file : filesToConnect) {
                EditorUtils.setFileDataSource(file, new SQLNavigatorContext(dataSourceContainer));
            }
        }
        if (instanceConParameters.isOpenConsole()) {
            final IWorkbenchWindow workbenchWindow = UIUtils.getActiveWorkbenchWindow();
            UIUtils.syncExec(() -> {
                SQLEditorHandlerOpenEditor.openSQLConsole(workbenchWindow, new SQLNavigatorContext(dataSourceContainer), dataSourceContainer.getName(), "");
                workbenchWindow.getShell().forceActive();

            });
        } else if (instanceConParameters.isMakeConnect()) {
            DataSourceHandler.connectToDataSource(null, dataSourceContainer, null);
        }
        filesToConnect.clear();
    }

    @Override
    public void quit() {
        log.info("Program termination requested");

        new Job("Terminate application") {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                System.exit(-1);
                return Status.OK_STATUS;
            }
        }.schedule(1000);
    }

    @Override
    public void closeAllEditors() {
        log.debug("Close all open editor tabs");

        UIUtils.syncExec(() -> {
            IWorkbenchWindow window = UIUtils.getActiveWorkbenchWindow();
            IWorkbenchPage page = window.getActivePage();
            if (page != null) {
                page.closeAllEditors(false);
            }
        });
    }

    @Override
    public void executeWorkbenchCommand(@NotNull String commandId) {
        log.debug("Execute workbench command " + commandId);
        ActionUtils.runCommand(commandId, UIUtils.getActiveWorkbenchWindow());
    }

    @Override
    public void fireGlobalEvent(@NotNull String eventId, @NotNull Map<String, Object> properties) {
        DBPPlatformDesktop.getInstance().getGlobalEventManager().fireGlobalEvent(eventId, properties);
    }

    @Override
    public void bringToFront() {
        UIUtils.syncExec(() -> {
            Shell shell = UIUtils.getActiveShell();
            if (shell == null) {
                // NaviEaver: a shell hidden to the tray (setVisible(false)) is not "active" — find the
                // workbench window's shell so a second launch can restore it instead of conflicting.
                org.eclipse.ui.IWorkbench workbench = org.eclipse.ui.PlatformUI.getWorkbench();
                org.eclipse.ui.IWorkbenchWindow window = workbench == null ? null : workbench.getActiveWorkbenchWindow();
                if (window == null && workbench != null && workbench.getWorkbenchWindowCount() > 0) {
                    window = workbench.getWorkbenchWindows()[0];
                }
                shell = window == null ? null : window.getShell();
            }
            if (shell != null && !shell.isDisposed()) {
                if (!shell.isVisible()) {
                    shell.setVisible(true);
                }
                if (shell.getMinimized()) {
                    shell.setMinimized(false);
                }
                shell.setActive();
                shell.forceActive();
            }
        });
    }
}