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
import org.eclipse.ui.IExportWizard;
import org.eclipse.ui.IWorkbench;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.app.DBPProject;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseNode;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIIcon;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.navigator.NavigatorUtils;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * NaviEaver: "Export Connections..." wizard - writes the selected connections, with credentials and
 * referenced key files, into a single passphrase-protected {@code *.nvconn} file.
 */
public class ExportConnectionsWizard extends Wizard implements IExportWizard {

    private ExportConnectionsPageSelect pageSelect;
    private ExportConnectionsPageOutput pageOutput;

    private final Set<DBPDataSourceContainer> initialSelection = new LinkedHashSet<>();
    private DBPProject initialProject;

    public ExportConnectionsWizard() {
    }

    public ExportConnectionsWizard(@Nullable List<DBPDataSourceContainer> dataSources) {
        if (dataSources != null && !dataSources.isEmpty()) {
            initialSelection.addAll(dataSources);
            initialProject = dataSources.get(0).getProject();
        }
    }

    @Override
    public void init(IWorkbench workbench, IStructuredSelection selection) {
        setWindowTitle("Export Connections");
        setNeedsProgressMonitor(true);
        setDefaultPageImageDescriptor(DBeaverIcons.getImageDescriptor(UIIcon.CONNECTIONS_EXPORT));
        if (initialSelection.isEmpty() && selection != null) {
            for (Object element : selection.toList()) {
                if (element instanceof DBNDatabaseNode dbNode) {
                    DBPDataSourceContainer container = dbNode.getDataSourceContainer();
                    if (container != null) {
                        initialSelection.add(container);
                    }
                }
            }
            if (!initialSelection.isEmpty()) {
                initialProject = initialSelection.iterator().next().getProject();
            }
        }
        if (initialProject == null) {
            initialProject = NavigatorUtils.getSelectedProject();
        }
    }

    @Override
    public void addPages() {
        super.addPages();
        pageSelect = new ExportConnectionsPageSelect(initialProject, initialSelection);
        pageOutput = new ExportConnectionsPageOutput();
        addPage(pageSelect);
        addPage(pageOutput);
    }

    @Override
    public boolean performFinish() {
        List<DBPDataSourceContainer> dataSources = pageSelect.getSelectedDataSources();
        DBPProject project = pageSelect.getSelectedProject();
        Path targetFile = pageOutput.getTargetFile();
        char[] passphrase = pageOutput.getPassphrase();
        if (project == null || targetFile == null) {
            return false;
        }

        ConnectionExportProcessor.ExportResult[] result = new ConnectionExportProcessor.ExportResult[1];
        try {
            UIUtils.run(getContainer(), true, true, monitor -> {
                try {
                    result[0] = ConnectionExportProcessor.exportConnections(
                        monitor, project.getDataSourceRegistry(), dataSources, targetFile, passphrase);
                } catch (Exception e) {
                    throw new InvocationTargetException(e);
                }
            });
        } catch (InterruptedException e) {
            return false;
        } catch (InvocationTargetException e) {
            DBWorkbench.getPlatformUI().showError(
                "Export failed", "Cannot export connections", e.getTargetException());
            return false;
        } finally {
            Arrays.fill(passphrase, '\0');
        }

        DBWorkbench.getPlatformUI().showMessageBox(
            "Connections exported",
            buildSummary(result[0], targetFile),
            false);
        return true;
    }

    @NotNull
    private static String buildSummary(
        @Nullable ConnectionExportProcessor.ExportResult result,
        @NotNull Path targetFile
    ) {
        if (result == null) {
            return "Connections were exported to " + targetFile;
        }
        StringBuilder message = new StringBuilder();
        message.append(result.connectionCount()).append(" connection(s) exported to\n").append(targetFile).append("\n\n");
        if (result.embeddedFileCount() > 0) {
            message.append(result.embeddedFileCount()).append(" key/certificate file(s) were embedded into the archive.\n");
        }
        List<String> warnings = new ArrayList<>();
        for (ConnectionExportProcessor.ReferencedFile file : result.files()) {
            if (file.status() != ConnectionExportProcessor.FileStatus.EMBEDDED) {
                warnings.add(file.connectionName() + " - " + file.label() + ": " + file.status().getTitle());
            }
        }
        if (!warnings.isEmpty()) {
            message.append("\nNot included:\n");
            for (String warning : warnings) {
                message.append("  - ").append(warning).append('\n');
            }
        }
        message.append("\nThe file contains saved passwords and private keys. ")
            .append("Send the passphrase through a different channel than the file itself.");
        return message.toString();
    }
}
