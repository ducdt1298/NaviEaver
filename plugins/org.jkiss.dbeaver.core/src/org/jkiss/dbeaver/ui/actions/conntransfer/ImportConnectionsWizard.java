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

import org.eclipse.jface.viewers.IStructuredSelection;
import org.eclipse.jface.wizard.Wizard;
import org.eclipse.ui.IImportWizard;
import org.eclipse.ui.IWorkbench;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIIcon;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.navigator.NavigatorUtils;

import java.lang.reflect.InvocationTargetException;
import java.util.List;

/**
 * NaviEaver: "Import Connections..." wizard - reads a passphrase-protected {@code *.nvconn} archive and
 * merges the selected connections into a project.
 */
public class ImportConnectionsWizard extends Wizard implements IImportWizard {

    private ImportConnectionsPageFile pageFile;
    private ImportConnectionsPageSelect pageSelect;

    private DBPProject initialProject;
    private ConnectionImportProcessor.ArchiveContents contents;

    public ImportConnectionsWizard() {
    }

    public ImportConnectionsWizard(@Nullable DBPProject project) {
        this.initialProject = project;
    }

    @Override
    public void init(IWorkbench workbench, IStructuredSelection selection) {
        setWindowTitle("Import Connections");
        setNeedsProgressMonitor(true);
        setDefaultPageImageDescriptor(DBeaverIcons.getImageDescriptor(UIIcon.CONNECTIONS_IMPORT));
        if (initialProject == null) {
            initialProject = NavigatorUtils.getSelectedProject();
        }
    }

    @Override
    public void addPages() {
        super.addPages();
        pageFile = new ImportConnectionsPageFile();
        pageSelect = new ImportConnectionsPageSelect(initialProject);
        addPage(pageFile);
        addPage(pageSelect);
    }

    void setArchiveContents(@Nullable ConnectionImportProcessor.ArchiveContents contents) {
        this.contents = contents;
    }

    @Nullable
    ConnectionImportProcessor.ArchiveContents getArchiveContents() {
        return contents;
    }

    @Override
    public boolean performFinish() {
        if (contents == null) {
            return false;
        }
        DBPProject project = pageSelect.getTargetProject();
        if (project == null) {
            return false;
        }
        List<ConnectionImportProcessor.ImportEntry> selected = pageSelect.getSelectedEntries();
        ConnectionImportProcessor.ImportSummary[] summary = new ConnectionImportProcessor.ImportSummary[1];
        try {
            UIUtils.run(getContainer(), true, true, monitor -> {
                try {
                    summary[0] = ConnectionImportProcessor.apply(
                        monitor,
                        project.getDataSourceRegistry(),
                        contents,
                        selected,
                        pageSelect.getTargetFolder(),
                        pageSelect.getConflictPolicy());
                } catch (Exception e) {
                    throw new InvocationTargetException(e);
                }
            });
        } catch (InterruptedException e) {
            return false;
        } catch (InvocationTargetException e) {
            DBWorkbench.getPlatformUI().showError(
                "Import failed", "Cannot import connections", e.getTargetException());
            return false;
        }

        DBWorkbench.getPlatformUI().showMessageBox("Connections imported", buildSummary(summary[0]), false);
        return true;
    }

    @NotNull
    private static String buildSummary(@Nullable ConnectionImportProcessor.ImportSummary summary) {
        if (summary == null) {
            return "Connections were imported.";
        }
        StringBuilder message = new StringBuilder();
        message.append("Added: ").append(summary.added()).append('\n');
        message.append("Updated: ").append(summary.updated()).append('\n');
        message.append("Skipped: ").append(summary.skipped());
        if (!summary.missingDrivers().isEmpty()) {
            message.append("\n\nThese connections use a driver that is not installed here.\n")
                .append("Install the driver, or change it in the connection settings before connecting:\n");
            for (String driver : summary.missingDrivers()) {
                message.append("  - ").append(driver).append('\n');
            }
        }
        return message.toString();
    }
}
