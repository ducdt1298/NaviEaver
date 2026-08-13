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

import org.eclipse.jface.wizard.IWizardPage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Text;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.dialogs.ActiveWizardPage;
import org.jkiss.dbeaver.ui.dialogs.DialogUtils;
import org.jkiss.utils.CommonUtils;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * NaviEaver: first page of the import wizard - archive file and its passphrase. The archive is decrypted
 * when the user leaves the page, so a wrong passphrase is reported before anything is changed.
 */
public class ImportConnectionsPageFile extends ActiveWizardPage<ImportConnectionsWizard> {

    private Text fileText;
    private Text passphraseText;

    protected ImportConnectionsPageFile() {
        super("Archive file");
        setTitle("Connection archive");
        setDescription("Select the *.nvconn file and enter the passphrase it was protected with.");
    }

    @Override
    public void createControl(Composite parent) {
        Composite composite = UIUtils.createComposite(parent, 1);
        composite.setLayoutData(new GridData(GridData.FILL_BOTH));

        Group group = new Group(composite, SWT.NONE);
        group.setText("Archive");
        GridLayout layout = new GridLayout(3, false);
        layout.marginWidth = 10;
        layout.marginHeight = 8;
        layout.horizontalSpacing = 8;
        layout.verticalSpacing = 6;
        group.setLayout(layout);
        group.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

        fileText = UIUtils.createLabelText(group, "File", "", SWT.BORDER);
        fileText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        fileText.addModifyListener(e -> {
            resetLoadedArchive();
            updatePageCompletion();
        });
        UIUtils.createDialogButton(group, "Browse ...", new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                File file = DialogUtils.openFile(
                    getShell(),
                    new String[]{ConnectionTransferConstants.FILE_MASK, "*"});
                if (file != null) {
                    fileText.setText(file.getAbsolutePath());
                }
            }
        });

        passphraseText = UIUtils.createLabelText(group, "Passphrase", "", SWT.BORDER | SWT.PASSWORD);
        passphraseText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        passphraseText.addModifyListener(e -> {
            resetLoadedArchive();
            updatePageCompletion();
        });
        UIUtils.createEmptyLabel(group, 1, 1);

        setControl(composite);
        updatePageCompletion();
    }

    private void resetLoadedArchive() {
        // Any edit invalidates what was decrypted before
        getWizard().setArchiveContents(null);
    }

    /**
     * Deliberately does not call {@link #getNextPage()} - the default implementation does, and decrypting
     * the archive on every button state update would run the key derivation over and over.
     */
    @Override
    public boolean canFlipToNextPage() {
        return isPageComplete();
    }

    @Override
    public IWizardPage getNextPage() {
        if (!readArchive()) {
            return null;
        }
        return super.getNextPage();
    }

    /**
     * Decrypts the archive unless it is already decrypted - any edit of the file or the passphrase drops
     * the previous result.
     *
     * @return true when the wizard holds valid archive contents
     */
    private boolean readArchive() {
        if (getWizard().getArchiveContents() != null) {
            return true;
        }
        String fileName = fileText.getText().trim();
        char[] passphrase = passphraseText.getTextChars();
        try {
            getWizard().setArchiveContents(ConnectionImportProcessor.read(Path.of(fileName), passphrase));
            setErrorMessage(null);
            return true;
        } catch (Exception e) {
            getWizard().setArchiveContents(null);
            setErrorMessage(e.getMessage() == null ? "Cannot read connection archive" : e.getMessage());
            return false;
        } finally {
            Arrays.fill(passphrase, '\0');
        }
    }

    @Override
    protected boolean determinePageCompletion() {
        if (fileText == null) {
            return false;
        }
        if (CommonUtils.isEmpty(fileText.getText().trim())) {
            setErrorMessage(null);
            return false;
        }
        if (passphraseText.getCharCount() == 0) {
            setErrorMessage(null);
            return false;
        }
        return true;
    }
}
