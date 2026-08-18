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

import org.eclipse.core.resources.*;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IAdaptable;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.preference.IPreferenceStore;
import org.eclipse.jface.util.IPropertyChangeListener;
import org.eclipse.swt.dnd.DropTargetAdapter;
import org.eclipse.swt.dnd.FileTransfer;
import org.eclipse.swt.graphics.Point;
import org.eclipse.swt.graphics.Rectangle;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.*;
import org.eclipse.ui.application.ActionBarAdvisor;
import org.eclipse.ui.application.IActionBarConfigurer;
import org.eclipse.ui.application.IWorkbenchWindowConfigurer;
import org.eclipse.ui.internal.WorkbenchPlugin;
import org.eclipse.ui.internal.ide.IDEInternalPreferences;
import org.eclipse.ui.internal.ide.IDEWorkbenchPlugin;
import org.eclipse.ui.internal.ide.application.IDEWorkbenchWindowAdvisor;
import org.eclipse.ui.internal.progress.ProgressManagerUtil;
import org.eclipse.ui.internal.registry.EditorRegistry;
import org.eclipse.ui.part.EditorInputTransfer;
import org.eclipse.ui.part.MarkerTransfer;
import org.eclipse.ui.part.ResourceTransfer;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.DBeaverPreferences;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.core.DesktopPlatform;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.app.*;
import org.jkiss.dbeaver.model.config.ProductConfigRegistry;
import org.jkiss.dbeaver.model.impl.config.ProductConfigUtils;
import org.jkiss.dbeaver.model.runtime.features.DBRFeatureRegistry;
import org.jkiss.dbeaver.registry.DataSourceProviderRegistry;
import org.jkiss.dbeaver.registry.WorkbenchHandlerRegistry;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.UIExecutionQueue;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.actions.datasource.DataSourceHandler;
import org.jkiss.dbeaver.ui.app.config.ProductConfigWizard;
import org.jkiss.dbeaver.ui.app.config.ProductConfigWizardDialog;
import org.jkiss.dbeaver.ui.app.standalone.internal.WorkbenchPatcher;
import org.jkiss.dbeaver.ui.editors.DatabaseEditorPreferences;
import org.jkiss.dbeaver.ui.editors.EditorUtils;
import org.jkiss.dbeaver.ui.navigator.actions.NavigatorHandlerLinkEditor;
import org.jkiss.dbeaver.ui.navigator.database.NavigatorViewBase;
import java.util.StringJoiner;

public class ApplicationWorkbenchWindowAdvisor extends IDEWorkbenchWindowAdvisor implements DBPProjectListener, IResourceChangeListener {
    private static final Log log = Log.getLog(ApplicationWorkbenchWindowAdvisor.class);


    private IEditorPart lastActiveEditor = null;
    private IPerspectiveDescriptor lastPerspective = null;

    private IWorkbenchPage lastActivePage;
    private IAdaptable lastInput;
    private IPropertyChangeListener propertyChangeListener;
    private final IPropertyListener editorPropertyListener = (source, propId) -> {
        if (propId == IWorkbenchPartConstants.PROP_TITLE) {
            if (lastActiveEditor != null) {
                recomputeTitle();
            }
        }
    };

    public ApplicationWorkbenchWindowAdvisor(
        @NotNull ApplicationWorkbenchAdvisor advisor,
        @NotNull IWorkbenchWindowConfigurer configurer
    ) {
        super(advisor, configurer);

        if (DBeaverApplication.WORKSPACE_MIGRATED) {
            refreshProjects();
        }

        DBPPlatformDesktop.getInstance().getWorkspace().addProjectListener(this);

        ResourcesPlugin.getWorkspace().addResourceChangeListener(this);
    }

    private void refreshProjects() {
        // Refresh all projects
        for (IProject project : ResourcesPlugin.getWorkspace().getRoot().getProjects()) {
            try {
                project.refreshLocal(IResource.DEPTH_INFINITE, new NullProgressMonitor());
            } catch (CoreException e) {
                log.error("Error refreshing project '" + project.getName() + "'", e);
            }
        }
    }

    @Override
    public void dispose() {
        if (propertyChangeListener != null) {
            IDEWorkbenchPlugin.getDefault().getPreferenceStore().removePropertyChangeListener(propertyChangeListener);
            propertyChangeListener = null;
        }

        ResourcesPlugin.getWorkspace().removeResourceChangeListener(this);
        // Remove project listener
        DBPPlatform platform = DBWorkbench.getPlatform();
        if (platform != null) {
            DBPWorkspaceEclipse workspace = DBPPlatformDesktop.getInstance().getWorkspace();
            workspace.removeProjectListener(this);
        }

        super.dispose();
    }

    @NotNull
    @Override
    public ActionBarAdvisor createActionBarAdvisor(@NotNull IActionBarConfigurer configurer) {
        log.debug("Create actions");
        return new ApplicationActionBarAdvisor(configurer);
    }

    @Override
    public boolean preWindowShellClose() {
        // NaviEaver: if auto-backup is scheduled and "minimize to tray" is on, hide the window to the
        // system tray instead of exiting, so the in-app backup scheduler keeps running in the background.
        BackgroundTrayManager trayManager = BackgroundTrayManager.getInstance();
        if (trayManager.shouldHideToTray()) {
            Shell shell = getWindowConfigurer().getWindow().getShell();
            if (shell != null) {
                trayManager.hideToTray(shell);
                return false;
            }
        }
        return true;
    }

    @Override
    public void preWindowOpen() {
        log.debug("Configure workbench window");

        // Show Product Config, if applicable
        showProductConfigDialog();

        DesktopPlatform platform = DBWorkbench.getPlatform(DesktopPlatform.class);
        platform.postInitialize();

        //super.preWindowOpen();
        // Set timeout for short jobs (like SQL queries)
        // Jobs longer than this will show progress dialog
        ProgressManagerUtil.SHORT_OPERATION_TIME = 100;

        // Configure window
        Rectangle displaySize = Display.getCurrent().getPrimaryMonitor().getBounds();
        IWorkbenchWindowConfigurer configurer = getWindowConfigurer();
        configurer.setInitialSize(new Point(displaySize.width * 3 / 4, displaySize.height * 3 / 4));
        configurer.setShowCoolBar(true);
        // Eclipse system status line removed — DBeaver/NaviEaver shows its own row-count /
        // query-timing indicators in the result-set bottom bar; the system bar (ICT, en_US)
        // is redundant chrome.
        configurer.setShowStatusLine(false);
        // NaviEaver: only one perspective is used — drop the bottom-right perspective dropdown.
        configurer.setShowPerspectiveBar(false);
        configurer.setShowProgressIndicator(true);
        configurer.configureEditorAreaDropListener(new EditorAreaDropAdapter());

        configurer.addEditorAreaTransfer(EditorInputTransfer.getInstance());
        configurer.addEditorAreaTransfer(ResourceTransfer.getInstance());
        configurer.addEditorAreaTransfer(FileTransfer.getInstance());
        configurer.addEditorAreaTransfer(MarkerTransfer.getInstance());
        configurer.configureEditorAreaDropListener(new org.eclipse.ui.internal.ide.EditorAreaDropAdapter(
            configurer.getWindow()));

        // Show heap usage
        //PlatformUI.getPreferenceStore().setValue(IWorkbenchPreferenceConstants.SHOW_MEMORY_MONITOR, true);
        hookTitleUpdateListeners(configurer);

        // Initialize drivers in the very beginning
        DataSourceProviderRegistry.getInstance();
    }

    private void showProductConfigDialog() {
        if (!ProductConfigUtils.isAvailable() || !ProductConfigRegistry.getInstance().hasNewFeatures()) {
            // Only show when the persisted configuration lacks any features defined in the registry, e.g. fresh start
            return;
        }
        runWithSplashHidden(() -> {
            var dialog = new ProductConfigWizardDialog(
                getWindowConfigurer().getWindow(),
                ProductConfigWizard.Origin.AUTOMATIC
            );
            if (dialog.open() == IDialogConstants.CANCEL_ID) {
                DBRFeatureRegistry.getInstance().endTracking();
                System.exit(0);
            }
        });
    }

    private static void runWithSplashHidden(@NotNull Runnable runnable) {
        var splash = WorkbenchPlugin.getSplashShell(Display.getCurrent());
        if (splash != null && !splash.isDisposed()) {
            splash.setVisible(false);
        }
        try {
            runnable.run();
        } finally {
            if (splash != null && !splash.isDisposed()) {
                splash.setVisible(true);
            }
        }
    }

    /**
     * Hooks the listeners needed on the window
     */
    private void hookTitleUpdateListeners(@NotNull IWorkbenchWindowConfigurer configurer) {
        // hook up the listeners to update the window title
        configurer.getWindow().addPageListener(new IPageListener() {
            @Override
            public void pageActivated(IWorkbenchPage page) {
                updateTitle(false);
            }

            @Override
            public void pageClosed(IWorkbenchPage page) {
                updateTitle(false);
            }

            @Override
            public void pageOpened(IWorkbenchPage page) {
                // do nothing
            }
        });
        configurer.getWindow().addPerspectiveListener(new PerspectiveAdapter() {
            @Override
            public void perspectiveActivated(IWorkbenchPage page,
                                             IPerspectiveDescriptor perspective) {
                updateTitle(false);
            }

            @Override
            public void perspectiveSavedAs(IWorkbenchPage page,
                                           IPerspectiveDescriptor oldPerspective,
                                           IPerspectiveDescriptor newPerspective) {
                updateTitle(false);
            }

            @Override
            public void perspectiveDeactivated(IWorkbenchPage page,
                                               IPerspectiveDescriptor perspective) {
                updateTitle(false);
            }
        });
        configurer.getWindow().getPartService().addPartListener(
            new IPartListener2() {
                @Override
                public void partActivated(IWorkbenchPartReference ref) {
                    if (ref instanceof IEditorReference) {
                        updateTitle(false);
                    }
                }

                @Override
                public void partBroughtToTop(IWorkbenchPartReference ref) {
                    if (ref instanceof IEditorReference) {
                        updateTitle(false);
                    }
                }

                @Override
                public void partClosed(IWorkbenchPartReference ref) {
                    updateTitle(false);
                    handlePartClosed(ref);
                }

                @Override
                public void partDeactivated(IWorkbenchPartReference ref) {
                    // do nothing
                }

                @Override
                public void partOpened(IWorkbenchPartReference ref) {
                    // do nothing
                }

                @Override
                public void partHidden(IWorkbenchPartReference ref) {
                    if (ref.getPart(false) == lastActiveEditor
                        && lastActiveEditor != null) {
                        updateTitle(true);
                    }
                }

                @Override
                public void partVisible(IWorkbenchPartReference ref) {
                    if (ref.getPart(false) == lastActiveEditor
                        && lastActiveEditor != null) {
                        updateTitle(false);
                    }
                }

                @Override
                public void partInputChanged(IWorkbenchPartReference ref) {
                    // do nothing
                }
            });

        // Listen for changes of the workspace name.
        propertyChangeListener = event -> {
            String property = event.getProperty();
            if (IDEInternalPreferences.WORKSPACE_NAME.equals(property)
                || IDEInternalPreferences.SHOW_LOCATION.equals(property)
                || IDEInternalPreferences.SHOW_LOCATION_NAME.equals(property)
                || IDEInternalPreferences.SHOW_PERSPECTIVE_IN_TITLE.equals(property)
                || IDEInternalPreferences.SHOW_PRODUCT_IN_TITLE.equals(property)) {
                // Make sure the title is actually updated by
                // setting last active page.
                lastActivePage = null;
                updateTitle(false);
            }
        };
        IDEWorkbenchPlugin.getDefault().getPreferenceStore().addPropertyChangeListener(propertyChangeListener);
    }

    @Override
    public void postWindowCreate() {
        log.debug("Initialize workbench window");
        super.postWindowCreate();
        recomputeTitle();


        try {
            DBeaverCommandLine.getInstance().executeCommandLineCommands(
                DBeaverApplication.getInstance().getInstanceServer(),
                true,
                false,
                Platform.getApplicationArgs()
            );
        } catch (Exception e) {
            log.error("Error processing command line", e);
        }
    }

    protected void initWorkbenchWindows() {
        UIExecutionQueue.queueExec(() -> {
            for (var descriptor : WorkbenchHandlerRegistry.getInstance().getWorkbenchWindowInitializers()) {
                try {
                    descriptor.newInstance().initializeWorkbenchWindow(getWindowConfigurer());
                } catch (DBException e) {
                    log.error("Error creating workbench window initializer", e);
                }
            }
        });
    }

    @Override
    public void postWindowOpen() {
        log.debug("Finish initialization");
        super.postWindowOpen();

        closeEmptyEditors();

        try {
            ApplicationCSSManager.updateApplicationCSS(Display.getCurrent());
        } catch (Throwable e) {
            log.warn(e);
        }

        if (!DBWorkbench.getPlatform().getPreferenceStore().getBoolean(DBeaverPreferences.UI_SHOW_ZOOM_RESTART_PROMPT)) {
            Shell shell = getWindowConfigurer().getWindow().getShell();
            if (shell != null) {
                WorkbenchPatcher.removeZoomRestartPrompt(shell);
            }
        }

        initWorkbenchWindows();

        // One-shot hide of "Files" (Project Explorer) and "Projects" (Project Navigator)
        // views for workspaces that had them docked from a prior DBeaver run. Each fires
        // independently and stores its own preference flag — users can re-open either
        // view via Window > Show View later and it stays open across launches.
        hideViewOnce(FILES_VIEW_ID, FILES_HIDDEN_PREF, "Files panel");
        hideViewOnce(PROJECTS_VIEW_ID, PROJECTS_HIDDEN_PREF, "Projects tab");

        // Eclipse 4's e4xmi application model overrides the IWorkbenchWindowConfigurer
        // setShowStatusLine(false) we set in preWindowOpen, so the bottom trim (ICT /
        // en_US / perspective dropdown) keeps rendering. Walk the e4 model and force-hide
        // the bottom trim bar so the workspace gets back the vertical space.
        hideBottomTrim();

        // Strip Eclipse-IDE menu/coolbar clusters that NaviEaver doesn't use (Window menu,
        // Search menu, Save/Cut/Copy/Paste/Undo/Redo icon row). Shortcuts still work.
        pruneWorkbenchChrome();

        // setShowPerspectiveBar(false) in preWindowOpen is honored by the legacy IDE shell,
        // but Eclipse 4's LegacyIDE addon re-injects the PerspectiveSwitcher MToolControl
        // and the Quick Access SearchField into the top trim before we get here. Walk the
        // e4 model and hide them.
        hideLegacyTopTrim();

        // One-shot: after the workbench restores its editor tabs, expand the Connections
        // tree to the active editor's table and select it — same effect as Ctrl+Shift+,
        // (Link with editor), but applied once at startup. Subsequent tab switches don't
        // sync automatically; user can still invoke Link-with-editor manually.
        syncNavigatorWithActiveEditorOnce();
    }

    private void syncNavigatorWithActiveEditorOnce() {
        UIExecutionQueue.queueExec(() -> {
            try {
                IWorkbenchWindow window = getWindowConfigurer().getWindow();
                if (window == null) {
                    log.debug("Startup nav-sync: no active workbench window");
                    return;
                }
                IWorkbenchPage page = window.getActivePage();
                if (page == null) {
                    log.debug("Startup nav-sync: no active workbench page");
                    return;
                }

                if (!attemptNavSync(window, page)) {
                    // Active editor's input is still lazy (ProgressEditorPart hasn't
                    // materialized it yet). Register a one-shot listener that fires
                    // exactly when the input swap happens, then unregisters itself
                    // BEFORE doing the actual work. Removing first prevents re-entrance
                    // via the partActivated event that page.activate(editor) fires at
                    // the end of attemptNavSync — re-entry was thrashing focus on
                    // ResultSetViewer mid-load and delaying the "loading…" overlay.
                    final org.eclipse.ui.IPartListener2[] holder = new org.eclipse.ui.IPartListener2[1];
                    holder[0] = new org.eclipse.ui.IPartListener2() {
                        @Override
                        public void partInputChanged(IWorkbenchPartReference ref) {
                            if (!(ref instanceof IEditorReference)) return;
                            IEditorPart ed = page.getActiveEditor();
                            if (ed == null
                                || ed.getEditorInput() instanceof org.jkiss.dbeaver.ui.editors.ILazyEditorInput) {
                                return;
                            }
                            page.removePartListener(holder[0]);
                            attemptNavSync(window, page);
                        }
                    };
                    page.addPartListener(holder[0]);
                    log.debug("Startup nav-sync: active editor still lazy — listening for input swap");
                }
            } catch (Throwable e) {
                log.warn("Could not sync navigator with active editor on startup", e);
            }
        });
    }

    /**
     * Try to sync the navigator with the current active editor. Returns {@code true} if
     * a real (non-lazy) editor input was found and a navigator node was revealed;
     * {@code false} if the input is still a lazy placeholder and we should retry later.
     */
    private boolean attemptNavSync(@NotNull IWorkbenchWindow window, @NotNull IWorkbenchPage page) {
        IEditorPart activeEditor = page.getActiveEditor();
        if (activeEditor == null) {
            return false;
        }
        org.eclipse.ui.IEditorInput input = activeEditor.getEditorInput();
        if (input instanceof org.jkiss.dbeaver.ui.editors.ILazyEditorInput) {
            // Lazy — not yet materialized. Skip; listener will retry.
            return false;
        }
        // Restore the Connections view from minimized/trim state by activating it,
        // then give focus back to the editor so the user lands where they expect.
        // VIEW_ACTIVATE (vs VIEW_VISIBLE) is what actually un-minimizes a trimmed
        // part stack — VIEW_VISIBLE alone leaves it on the trim bar.
        try {
            page.showView(
                org.jkiss.dbeaver.ui.navigator.database.DatabaseNavigatorView.VIEW_ID,
                null,
                IWorkbenchPage.VIEW_ACTIVATE);
        } catch (Throwable showErr) {
            log.info("Startup nav-sync: VIEW_ACTIVATE failed: " + showErr.getMessage());
        }
        NavigatorViewBase navigatorView = null;
        IViewReference ref = page.findViewReference(
            org.jkiss.dbeaver.ui.navigator.database.DatabaseNavigatorView.VIEW_ID);
        if (ref != null && ref.getView(false) instanceof NavigatorViewBase nv) {
            navigatorView = nv;
        }
        if (navigatorView == null) {
            log.debug("Startup nav-sync: navigator view not yet instantiated");
            return false;
        }
        log.debug("Startup nav-sync: revealing node for editor '" + activeEditor.getTitle()
            + "' (input=" + input.getClass().getSimpleName() + ")");
        NavigatorHandlerLinkEditor.linkEditorWithNavigator(window, navigatorView, activeEditor, false);
        // Restore focus to the editor (we just took it with VIEW_ACTIVATE).
        try {
            page.activate(activeEditor);
        } catch (Throwable e) {
            log.debug("Startup nav-sync: could not re-activate editor: " + e.getMessage());
        }
        return true;
    }

    /**
     * Remove Eclipse-IDE chrome that's not relevant to the database workflow:
     * <ul>
     *   <li>Top menu bar: drop {@code Window} and {@code Search} menus</li>
     *   <li>Top coolbar: drop the file / edit / navigate / help icon clusters</li>
     * </ul>
     * Commands keep working via their keyboard shortcuts (Ctrl+S, Ctrl+Z etc.) — we only
     * remove the visual surface, not the underlying handlers.
     */
    private void pruneWorkbenchChrome() {
        try {
            IWorkbenchWindow window = getWindowConfigurer().getWindow();
            if (!(window instanceof org.eclipse.ui.internal.WorkbenchWindow wb)) return;

            org.eclipse.jface.action.IMenuManager menuBar = wb.getMenuBarManager();
            if (menuBar != null) {
                for (String id : new String[]{
                    "window",                    // Eclipse Window menu
                    "org.eclipse.search.menu",   // Eclipse Search menu
                }) {
                    org.eclipse.jface.action.IContributionItem item = menuBar.find(id);
                    if (item != null) menuBar.remove(item);
                }
                menuBar.update(true);
            }

            org.eclipse.jface.action.ICoolBarManager coolBar = wb.getCoolBarManager2();
            if (coolBar != null) {
                for (String id : new String[]{
                    "org.eclipse.ui.workbench.file",
                    "org.eclipse.ui.workbench.edit",
                    "org.eclipse.ui.workbench.navigate",
                    "org.eclipse.ui.workbench.help",
                    "org.eclipse.search.searchActionSet",
                }) {
                    org.eclipse.jface.action.IContributionItem item = coolBar.find(id);
                    if (item != null) coolBar.remove(item);
                }
                coolBar.update(true);
            }
        } catch (Throwable e) {
            log.debug("Could not prune workbench chrome: " + e.getMessage());
        }
    }

    private static final String FILES_VIEW_ID = "org.jkiss.dbeaver.core.projectExplorer";
    private static final String FILES_HIDDEN_PREF = "navieaver.filesPanel.autoHidden";
    private static final String PROJECTS_VIEW_ID = "org.jkiss.dbeaver.core.projectNavigator";
    private static final String PROJECTS_HIDDEN_PREF = "navieaver.projectsTab.autoHidden";

    private void hideBottomTrim() {
        try {
            IWorkbenchWindow window = getWindowConfigurer().getWindow();
            if (!(window instanceof org.eclipse.ui.internal.WorkbenchWindow wbWindow)) return;
            org.eclipse.e4.ui.workbench.modeling.EModelService modelService =
                wbWindow.getService(org.eclipse.e4.ui.workbench.modeling.EModelService.class);
            if (modelService == null) return;
            org.eclipse.e4.ui.model.application.ui.basic.MWindow model = wbWindow.getModel();
            if (model == null) return;
            // Hide the StatusLine element (where ICT / en_US / general status messages live).
            org.eclipse.e4.ui.model.application.ui.MUIElement statusLine =
                modelService.find(org.eclipse.ui.internal.WorkbenchWindow.STATUS_LINE_ID, model);
            if (statusLine != null) {
                statusLine.setToBeRendered(false);
                statusLine.setVisible(false);
            }
            // Hide the bottom trim CONTAINER itself (perspective dropdown, build progress,
            // etc.) so the whole bottom strip disappears, not just the status line content.
            org.eclipse.e4.ui.model.application.ui.MUIElement bottomTrim =
                modelService.find("org.eclipse.ui.trim.status", model);
            if (bottomTrim != null) {
                bottomTrim.setToBeRendered(false);
                bottomTrim.setVisible(false);
                if (bottomTrim.getWidget() instanceof org.eclipse.swt.widgets.Composite comp) {
                    org.eclipse.swt.widgets.Composite parent = comp.getParent();
                    comp.setVisible(false);
                    if (parent != null) parent.layout(true, true);
                }
            }
        } catch (Throwable e) {
            log.debug("Could not hide bottom trim: " + e.getMessage());
        }
    }

    /**
     * Walk the e4 application model and force-hide the legacy IDE trim controls that
     * Eclipse 4 re-injects despite preWindowOpen settings: the PerspectiveSwitcher
     * (top-right "DBeaver" tab + "Open Perspective" pulldown) and the Quick Access
     * SearchField (the "Access commands and other items" text input).
     * <p>
     * Eclipse 4 sometimes finishes wiring these MToolControls after postWindowOpen, so
     * the actual hide is dispatched via {@link UIUtils#asyncExec} and re-run on the next
     * UI tick — that way we sweep up controls added by perspective listeners as well.
     * In addition to flipping {@code toBeRendered}/{@code visible} we also detach the
     * element from its parent container, which is what actually removes the widget on
     * stubborn legacy contributions where {@code setToBeRendered(false)} alone leaves
     * the SWT control on screen.
     */
    private void hideLegacyTopTrim() {
        Runnable sweep = () -> {
            try {
                IWorkbenchWindow window = getWindowConfigurer().getWindow();
                if (!(window instanceof org.eclipse.ui.internal.WorkbenchWindow wbWindow)) return;
                org.eclipse.e4.ui.workbench.modeling.EModelService modelService =
                    wbWindow.getService(org.eclipse.e4.ui.workbench.modeling.EModelService.class);
                if (modelService == null) return;
                org.eclipse.e4.ui.model.application.ui.basic.MWindow model = wbWindow.getModel();
                if (model == null) return;
                // Cast a wide net — perspective bar can show up as MToolControl, MToolBar,
                // MTrimBar, or even a generic MUIElement depending on Eclipse version /
                // contribution mechanism. Match on elementId/URI substrings.
                java.util.List<org.eclipse.e4.ui.model.application.ui.MUIElement> elements =
                    modelService.findElements(model, null, org.eclipse.e4.ui.model.application.ui.MUIElement.class);
                for (org.eclipse.e4.ui.model.application.ui.MUIElement el : elements) {
                    String eid = el.getElementId();
                    String eidLower = eid == null ? "" : eid.toLowerCase();
                    String uriLower = "";
                    if (el instanceof org.eclipse.e4.ui.model.application.ui.menu.MToolControl tc) {
                        String uri = tc.getContributionURI();
                        if (uri != null) uriLower = uri.toLowerCase();
                    }
                    boolean shouldHide =
                        uriLower.contains("perspectiveswitcher") ||
                        uriLower.contains("perspectivespacer") ||
                        uriLower.contains("perspectivebar") ||
                        eidLower.contains("perspective") ||
                        uriLower.contains("quickaccess") ||
                        uriLower.contains("searchfield") ||
                        eidLower.contains("searchfield") ||
                        eidLower.contains("quickaccess");
                    // Don't blow away the workbench's own MPerspectiveStack / MPerspective
                    // (those are content, not chrome) or actual editor MPart instances.
                    if (el instanceof org.eclipse.e4.ui.model.application.ui.advanced.MPerspective
                        || el instanceof org.eclipse.e4.ui.model.application.ui.advanced.MPerspectiveStack
                        || el instanceof org.eclipse.e4.ui.model.application.ui.basic.MPart) {
                        continue;
                    }
                    if (shouldHide) {
                        el.setToBeRendered(false);
                        el.setVisible(false);
                        org.eclipse.e4.ui.model.application.ui.MElementContainer<?> parent = el.getParent();
                        if (parent != null) {
                            parent.getChildren().remove(el);
                        }
                    }
                }
            } catch (Throwable e) {
                log.debug("Could not hide legacy top trim: " + e.getMessage());
            }
        };
        // Run once synchronously to catch elements already in the model, then again on
        // the next UI tick to sweep up anything Eclipse adds after postWindowOpen.
        sweep.run();
        UIUtils.asyncExec(sweep);
    }

    private void hideViewOnce(String viewId, String prefKey, String label) {
        var prefs = org.eclipse.core.runtime.preferences.InstanceScope.INSTANCE
            .getNode("org.jkiss.dbeaver.ui.app.standalone");
        if (prefs.getBoolean(prefKey, false)) {
            return;
        }
        try {
            IWorkbenchWindow window = getWindowConfigurer().getWindow();
            if (window == null) return;
            IWorkbenchPage page = window.getActivePage();
            if (page == null) return;
            IViewReference ref = page.findViewReference(viewId);
            if (ref != null) {
                page.hideView(ref);
            }
            prefs.putBoolean(prefKey, true);
            prefs.flush();
        } catch (Throwable e) {
            log.debug("Could not auto-hide " + label + ": " + e.getMessage());
        }
    }

    @Override
    public void handleActiveProjectChange(@NotNull DBPProject oldValue, @NotNull DBPProject newValue) {
        UIUtils.asyncExec(this::recomputeTitle);
    }

    @Override
    public void resourceChanged(IResourceChangeEvent event) {
        if (event.getType() == IResourceChangeEvent.POST_CHANGE) {
            // Checker for active editor's file change
            try {
                event.getDelta().accept(delta -> {
                    IResource resource = delta.getResource();
                    if (resource instanceof IFile) {
                        if ((IResourceDelta.MOVED_TO & delta.getFlags()) != 0) {
                            IWorkbenchWindow workbenchWindow = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
                            if (workbenchWindow != null) {
                                IWorkbenchPage activePage = workbenchWindow.getActivePage();
                                if (activePage != null) {
                                    IEditorPart activeEditor = activePage.getActiveEditor();
                                    if (activeEditor != null) {
                                        IFile file = EditorUtils.getFileFromInput(activeEditor.getEditorInput());
                                        if (file != null && file.equals(resource)) {
                                            UIUtils.asyncExec(this::recomputeTitle);
                                        }
                                    }
                                }
                            }

                        }
                        return false;
                    }
                    return true;
                });
            } catch (Exception e) {
                log.error(e);
            }
        }
    }

    public class EditorAreaDropAdapter extends DropTargetAdapter {
    }

    /**
     * Closes all empty editors that has no persisted state associated with it.
     * <p>
     * This can be achieved by causing the workbench to persist its state without
     * actually closing the application (e.g. using workbench auto-save feature),
     * and then force-closing the application (via task manager, etc.), so exit
     * hooks are not called. In fact, we do manually close non-persistable editors
     * using such hook, so empty editors do not appear under normal circumstances.
     * <p>
     * Since such editors lack any data, Eclipse doesn't know what editor it is,
     * and marks it with {@link EditorRegistry#EMPTY_EDITOR_ID}.
     */
    private void closeEmptyEditors() {
        for (IWorkbenchPage page : getWindowConfigurer().getWindow().getPages()) {
            for (IEditorReference reference : page.getEditorReferences()) {
                if (EditorRegistry.EMPTY_EDITOR_ID.equals(reference.getId())) {
                    page.closeEditors(new IEditorReference[]{reference}, false);
                }
            }
        }
    }

    private void handlePartClosed(@NotNull IWorkbenchPartReference ref) {
        if (!DBWorkbench.getPlatform().getPreferenceStore().getBoolean(DatabaseEditorPreferences.PROP_DISCONNECT_ON_EDITORS_CLOSE)) {
            return;
        }
        if (!(ref instanceof IEditorReference editor)) {
            // Not an editor
            return;
        }
        DBPDataSourceContainer container;
        try {
            container = EditorUtils.getInputDataSource(editor.getEditorInput());
        } catch (PartInitException ignored) {
            container = null;
        }
        if (container != null && !hasEditorsForDataSource(container)) {
            log.debug("Last editor for '" + container.getName() + "' was closed. Closing connection");
            DataSourceHandler.disconnectDataSource(container, null);
        }
    }

    private boolean hasEditorsForDataSource(@NotNull DBPDataSourceContainer container) {
        for (IWorkbenchWindow window : PlatformUI.getWorkbench().getWorkbenchWindows()) {
            for (IWorkbenchPage page : window.getPages()) {
                for (IEditorReference ref : page.getEditorReferences()) {
                    if (isEditorForDataSource(ref, container)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private boolean isEditorForDataSource(@NotNull IEditorReference ref, @NotNull DBPDataSourceContainer container) {
        try {
            return EditorUtils.getInputDataSource(ref.getEditorInput()) == container;
        } catch (PartInitException ignored) {
            return false;
        }
    }

    private void updateTitle(boolean editorHidden) {
        IWorkbenchWindowConfigurer configurer = getWindowConfigurer();
        IWorkbenchWindow window = configurer.getWindow();
        IEditorPart activeEditor = null;
        IWorkbenchPage currentPage = window.getActivePage();
        IPerspectiveDescriptor persp = null;
        IAdaptable input = null;

        if (currentPage != null) {
            activeEditor = currentPage.getActiveEditor();
            persp = currentPage.getPerspective();
            input = currentPage.getInput();
        }

        if (editorHidden) {
            activeEditor = null;
        }

        // Nothing to do if the editor hasn't changed
        if (activeEditor == lastActiveEditor && currentPage == lastActivePage
            && persp == lastPerspective && input == lastInput) {
            return;
        }

        if (lastActiveEditor != null) {
            lastActiveEditor.removePropertyListener(editorPropertyListener);
        }

        if (window.isClosing()) {
            return;
        }

        lastActiveEditor = activeEditor;
        lastActivePage = currentPage;
        lastPerspective = persp;
        lastInput = input;

        if (activeEditor != null) {
            activeEditor.addPropertyListener(editorPropertyListener);
        }

        recomputeTitle();
    }

    private void recomputeTitle() {
        IWorkbenchWindowConfigurer configurer = getWindowConfigurer();
        String oldTitle = configurer.getTitle();
        String newTitle = computeTitle();
        if (!newTitle.equals(oldTitle)) {
            configurer.setTitle(newTitle);
        }
    }

    protected String computeTitle() {
        // Use hardcoded pref constants to avoid E4.7 compile dependency
        IPreferenceStore ps = IDEWorkbenchPlugin.getDefault().getPreferenceStore();
        StringJoiner sj = new StringJoiner(" - "); //$NON-NLS-1$

        if (ps.getBoolean("SHOW_LOCATION_NAME")) {
            String workspaceName = ps.getString("WORKSPACE_NAME");
            if (workspaceName != null && workspaceName.length() > 0) {
                sj.add(workspaceName);
            }
        }
        if (ps.getBoolean("SHOW_LOCATION")) {
            String workspaceLocation = Platform.getLocation().toOSString();
            sj.add(workspaceLocation);
        }

        if (ps.getBoolean("SHOW_PERSPECTIVE_IN_TITLE")) {
            DBPProject activeProject = DBWorkbench.getPlatform().getWorkspace().getActiveProject();
            if (activeProject != null) {
                sj.add(activeProject.getName()); //$NON-NLS-1$
            }
        }
        if (ps.getBoolean("SHOW_PRODUCT_IN_TITLE")) {
            sj.add(computeProductTitle());
        }
        IWorkbenchWindow window = getWindowConfigurer().getWindow();
        if (window != null) {
            IWorkbenchPage activePage = window.getActivePage();
            if (activePage != null) {
                IEditorPart activeEditor = activePage.getActiveEditor();
                if (activeEditor != null) {
                    sj.add(activeEditor.getTitle());
                }
            }
        }
        return sj.toString();
    }

    @NotNull
    protected String computeProductTitle() {
        return "NaviEaver 0.0.5 (Powered by DBeaver)";
    }

}

