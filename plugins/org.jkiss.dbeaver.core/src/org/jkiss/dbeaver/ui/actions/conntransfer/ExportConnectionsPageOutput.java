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

import org.eclipse.jface.dialogs.IMessageProvider;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.dialogs.ActiveWizardPage;
import org.jkiss.dbeaver.ui.dialogs.DialogUtils;
import org.jkiss.utils.CommonUtils;

import java.io.File;
import java.nio.file.Path;

/**
 * NaviEaver: second page of the export wizard - target file and the passphrase protecting it.
 */
public class ExportConnectionsPageOutput extends ActiveWizardPage<ExportConnectionsWizard> {

    private Text fileText;
    private Text passphraseText;
    private Text confirmText;

    protected ExportConnectionsPageOutput() {
        super("Output file");
        setTitle("Output file and passphrase");
        setDescription("The archive is encrypted with a passphrase you choose.");
    }

    @Override
    public void createControl(Composite parent) {
        Composite composite = UIUtils.createComposite(parent, 1);
        composite.setLayoutData(new GridData(GridData.FILL_BOTH));

        Group fileGroup = createGroup(composite, "Target file", 3);
        fileText = UIUtils.createLabelText(fileGroup, "File", "", SWT.BORDER);
        fileText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        fileText.addModifyListener(e -> updatePageCompletion());
        UIUtils.createDialogButton(fileGroup, "Browse ...", new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                File file = DialogUtils.selectFileForSave(
                    getShell(),
                    "Export connections",
                    new String[]{ConnectionTransferConstants.FILE_MASK, "*"},
                    new String[]{ConnectionTransferConstants.FILE_TYPE_NAME, "All files"},
                    "connections" + ConnectionTransferConstants.FILE_EXT);
                if (file != null) {
                    fileText.setText(file.getAbsolutePath());
                }
            }
        });

        Group passGroup = createGroup(composite, "Passphrase", 2);
        passphraseText = UIUtils.createLabelText(passGroup, "Passphrase", "", SWT.BORDER | SWT.PASSWORD);
        passphraseText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        passphraseText.addModifyListener(e -> updatePageCompletion());
        confirmText = UIUtils.createLabelText(passGroup, "Confirm passphrase", "", SWT.BORDER | SWT.PASSWORD);
        confirmText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        confirmText.addModifyListener(e -> updatePageCompletion());

        Label warning = new Label(composite, SWT.WRAP);
        warning.setText(
            "The archive contains saved database and SSH passwords and, when used, the contents of private key\n" +
            "and certificate files. Anyone who has both the file and the passphrase gets full access to these\n" +
            "connections - send the passphrase through a different channel than the file itself.");
        GridData warningGd = new GridData(GridData.FILL_HORIZONTAL);
        warning.setLayoutData(warningGd);

        setControl(composite);
        updatePageCompletion();
    }

    @Nullable
    public Path getTargetFile() {
        String fileName = fileText == null ? null : fileText.getText().trim();
        if (CommonUtils.isEmpty(fileName)) {
            return null;
        }
        if (!fileName.toLowerCase().endsWith(ConnectionTransferConstants.FILE_EXT)) {
            fileName += ConnectionTransferConstants.FILE_EXT;
        }
        return Path.of(fileName);
    }

    public char[] getPassphrase() {
        return passphraseText == null ? new char[0] : passphraseText.getTextChars();
    }

    @Override
    protected boolean determinePageCompletion() {
        if (fileText == null) {
            return false;
        }
        if (CommonUtils.isEmpty(fileText.getText().trim())) {
            setMessage("Specify the target file", IMessageProvider.NONE);
            setErrorMessage(null);
            return false;
        }
        String passphrase = passphraseText.getText();
        if (passphrase.length() < ConnectionTransferConstants.MIN_PASSPHRASE_LENGTH) {
            setErrorMessage("Passphrase must be at least "
                + ConnectionTransferConstants.MIN_PASSPHRASE_LENGTH + " characters long");
            return false;
        }
        if (!passphrase.equals(confirmText.getText())) {
            setErrorMessage("Passphrases do not match");
            return false;
        }
        setErrorMessage(null);
        setMessage(null);
        return true;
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
}
