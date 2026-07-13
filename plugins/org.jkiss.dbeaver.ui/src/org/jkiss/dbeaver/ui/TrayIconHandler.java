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
package org.jkiss.dbeaver.ui;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.swt.widgets.Shell;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.utils.GeneralUtils;
import org.jkiss.dbeaver.utils.RuntimeUtils;

import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Tray icon handler
 */
public class TrayIconHandler {

    private static final Log log = Log.getLog(TrayIconHandler.class);

    // AWT tray icon. SWT TrayItem do not support displayMessage function
    private TrayIcon trayItem;

    // NaviEaver: optional "Exit" action, wired by the background-tray manager so the tray menu can
    // fully quit the app when it is running in the background. When null, no Exit item is shown.
    private Runnable exitAction;

    // NaviEaver: optional "Show" action, wired by the background-tray manager to restore the exact shell
    // it hid. Needed because a hidden (setVisible(false)) shell is not returned by getActiveWorkbenchShell().
    private Runnable showAction;

    public static boolean isSupported() {
        return SystemTray.isSupported();
    }

    /**
     * NaviEaver: sets the action invoked by the tray "Exit" menu item. Must be set before {@link #show()}.
     */
    public void setExitAction(Runnable exitAction) {
        this.exitAction = exitAction;
    }

    /**
     * NaviEaver: sets the action invoked by the tray "Show" item / left-click. When set it takes over from
     * the default active-shell lookup (which fails for a hidden shell).
     */
    public void setShowAction(Runnable showAction) {
        this.showAction = showAction;
    }

    public void show()
    {
        if (trayItem != null) {
            return;
        }

        Path logoFile;
        try {
            logoFile = RuntimeUtils.getPlatformFile(UIIcon.NAVIEAVER_LOGO.getLocation());
        } catch (IOException e) {
            log.error(e);
            return;
        }
        trayItem = new TrayIcon(Toolkit.getDefaultToolkit().getImage(logoFile.toAbsolutePath().toString()));
        trayItem.setImageAutoSize(true);
        {
            PopupMenu popupMenu = new PopupMenu();
            MenuItem showItem = new MenuItem("Show NaviEaver");
            showItem.addActionListener(e -> showMainWindow());
            popupMenu.add(showItem);
            if (exitAction != null) {
                MenuItem exitItem = new MenuItem("Exit NaviEaver");
                exitItem.addActionListener(e -> exitAction.run());
                popupMenu.add(exitItem);
            }
            trayItem.setPopupMenu(popupMenu);
        }
        trayItem.addActionListener(e -> {
        });
        trayItem.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e)
            {
                if (e.getButton() == MouseEvent.BUTTON1) {
                    showMainWindow();
                }
            }
        });


        // Add tooltip and menu to tray icon
        trayItem.setToolTip(GeneralUtils.getProductTitle());

        // Add the trayIcon to system tray/notification
        // area
        try {
            SystemTray.getSystemTray().add(trayItem);
        } catch (AWTException e) {
            log.error(e);
        }
    }

    private void showMainWindow() {
        if (showAction != null) {
            // The tray manager knows the exact shell it hid — let it restore that one.
            showAction.run();
            return;
        }
        UIUtils.asyncExec(() -> {
            Shell shell = UIUtils.getActiveWorkbenchShell();
            if (shell == null) {
                // A hidden (setVisible(false)) shell is not "active" — scan all top-level shells instead.
                for (Shell s : org.eclipse.swt.widgets.Display.getDefault().getShells()) {
                    if (s != null && !s.isDisposed()) {
                        shell = s;
                        if (!s.isVisible()) {
                            break; // prefer a hidden one — that's the window we minimized to tray
                        }
                    }
                }
            }
            if (shell != null && !shell.isDisposed()) {
                // NaviEaver: when running in the background the shell is hidden (setVisible(false)),
                // not just minimized — restore both cases.
                if (!shell.isVisible()) {
                    shell.setVisible(true);
                }
                if (shell.getMinimized()) {
                    shell.setMinimized(false);
                }
                shell.forceActive();
            }
        });
    }

    public void hide()
    {
        if (trayItem != null) {
            SystemTray.getSystemTray().remove(trayItem);
            trayItem = null;
        }
    }

    public void notify(String message, int status)
    {
        try {
            if (trayItem == null) {
                try {
                    show();
                } catch (Exception e) {
                    log.warn("Can't show tray item", e);
                    return;
                }
            }
            TrayIcon.MessageType type = switch (status) {
                case IStatus.INFO -> TrayIcon.MessageType.INFO;
                case IStatus.ERROR -> TrayIcon.MessageType.ERROR;
                case IStatus.WARNING -> TrayIcon.MessageType.WARNING;
                default -> TrayIcon.MessageType.NONE;
            };
            trayItem.displayMessage(GeneralUtils.getProductTitle(), message, type);
        } catch (Throwable e) {
            log.error("Error showing tray notification", e);
        }
    }

}
