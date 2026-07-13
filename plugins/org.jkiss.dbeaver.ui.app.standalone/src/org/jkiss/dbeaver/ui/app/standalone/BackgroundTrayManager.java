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
package org.jkiss.dbeaver.ui.app.standalone;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.PlatformUI;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.model.task.DBTScheduler;
import org.jkiss.dbeaver.model.task.DBTSchedulerDescriptor;
import org.jkiss.dbeaver.model.task.DBTTaskManager;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.TrayIconHandler;
import org.jkiss.dbeaver.ui.UIUtils;

/**
 * NaviEaver: manages "minimize to system tray + run in background" for auto-backup.
 * <p>
 * When the user closes the main window while a background backup schedule exists (and the tray pref is
 * enabled), the window is hidden to the tray instead of exiting, so the in-app scheduler keeps firing.
 * The tray icon offers "Show" (restore) and "Exit" (really quit). Windows-only for now — see CLAUDE.md
 * for the macOS/Linux TODO.
 */
public class BackgroundTrayManager {

    private static final Log log = Log.getLog(BackgroundTrayManager.class);

    // Kept in sync with the Auto Backup dialog in org.jkiss.dbeaver.core (same InstanceScope node/key).
    public static final String PREFS_NODE = "org.jkiss.dbeaver.ui.app.standalone";
    public static final String PREF_MINIMIZE_TO_TRAY = "navieaver.autobackup.minimizeToTray";

    private static final BackgroundTrayManager INSTANCE = new BackgroundTrayManager();

    private TrayIconHandler trayHandler;
    private volatile boolean exiting;
    private boolean backgroundHintShown;
    private Shell hiddenShell;

    private BackgroundTrayManager() {
    }

    public static BackgroundTrayManager getInstance() {
        return INSTANCE;
    }

    /**
     * Decides whether closing the window should hide to tray (keeping backups running) rather than exit.
     */
    public boolean shouldHideToTray() {
        if (exiting) {
            return false;
        }
        if (!TrayIconHandler.isSupported()) {
            return false;
        }
        if (!isMinimizeToTrayEnabled()) {
            return false;
        }
        return hasActiveSchedules();
    }

    /**
     * Hides the given shell to the system tray and ensures the tray icon (with Show/Exit) is visible.
     */
    public void hideToTray(@NotNull Shell shell) {
        this.hiddenShell = shell;
        ensureTray();
        shell.setVisible(false);
        if (!backgroundHintShown && trayHandler != null) {
            backgroundHintShown = true;
            trayHandler.notify("NaviEaver is still running in the background — scheduled backups will continue. "
                + "Use the tray icon to show the window or exit.", IStatus.INFO);
        }
        log.debug("NaviEaver hidden to tray; background backup scheduler keeps running");
    }

    /**
     * Really exits the application (from the tray "Exit" item).
     */
    public void exitApplication() {
        exiting = true;
        UIUtils.asyncExec(() -> {
            try {
                if (!PlatformUI.getWorkbench().close()) {
                    // Close was vetoed elsewhere — reset so a later close can still hide to tray.
                    exiting = false;
                }
            } catch (Throwable e) {
                log.error("Error closing workbench from tray", e);
                exiting = false;
            }
        });
    }

    public boolean isExiting() {
        return exiting;
    }

    private synchronized void ensureTray() {
        if (trayHandler == null) {
            trayHandler = new TrayIconHandler();
            trayHandler.setExitAction(this::exitApplication);
            trayHandler.setShowAction(this::showFromTray);
            trayHandler.show();
        }
    }

    /**
     * Restores the window hidden by {@link #hideToTray}. Wired into the tray "Show" item / left-click,
     * because a shell hidden via {@code setVisible(false)} is not returned by the active-shell lookup.
     */
    public void showFromTray() {
        UIUtils.asyncExec(() -> {
            Shell shell = hiddenShell;
            if (shell == null || shell.isDisposed()) {
                // Fall back to the current workbench shell if we lost the reference.
                var window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
                if (window == null && PlatformUI.getWorkbench().getWorkbenchWindowCount() > 0) {
                    window = PlatformUI.getWorkbench().getWorkbenchWindows()[0];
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

    public synchronized void disposeTray() {
        if (trayHandler != null) {
            trayHandler.hide();
            trayHandler = null;
        }
    }

    private boolean isMinimizeToTrayEnabled() {
        return InstanceScope.INSTANCE.getNode(PREFS_NODE).getBoolean(PREF_MINIMIZE_TO_TRAY, false);
    }

    public static void setMinimizeToTrayEnabled(boolean enabled) {
        try {
            var node = InstanceScope.INSTANCE.getNode(PREFS_NODE);
            node.putBoolean(PREF_MINIMIZE_TO_TRAY, enabled);
            node.flush();
        } catch (Throwable e) {
            log.debug("Can't persist minimize-to-tray preference", e);
        }
    }

    private boolean hasActiveSchedules() {
        try {
            for (DBPProject project : DBWorkbench.getPlatform().getWorkspace().getProjects()) {
                DBTTaskManager taskManager = project.getTaskManager();
                if (taskManager == null) {
                    continue;
                }
                DBTSchedulerDescriptor schedulerDescriptor = taskManager.getRegistry().getActiveScheduler();
                if (schedulerDescriptor == null) {
                    return false;
                }
                DBTScheduler scheduler = schedulerDescriptor.getInstance();
                if (scheduler != null && !scheduler.getAllScheduledTasks().isEmpty()) {
                    return true;
                }
                // Registry-level scheduler is shared across projects — one check is enough.
                return false;
            }
        } catch (Throwable e) {
            log.debug("Can't determine active backup schedules", e);
        }
        return false;
    }
}
