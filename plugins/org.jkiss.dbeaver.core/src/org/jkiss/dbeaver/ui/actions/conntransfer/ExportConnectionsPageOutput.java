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
package org.jkiss.dbeaver.ui.actions.conntransfer;

import org.eclipse.jface.dialogs.IMessageProvider;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.SelectionAdapter;
import org.eclipse.swt.events.SelectionEvent;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Group;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.eclipse.swt.widgets.Text;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBIcon;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.dialogs.ActiveWizardPage;
import org.jkiss.dbeaver.ui.dialogs.DialogUtils;
import org.jkiss.utils.CommonUtils;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

public class ExportConnectionsPageOutput extends ActiveWizardPage<ExportConnectionsWizard> {

    private static final String DEFAULT_FILE_NAME = "navieaver-connections";

    /** Keeps the security note - the longest text on this page - from deciding how wide the wizard is. */
    private static final int TEXT_WIDTH_CHARS = 46;

    private Text fileText;
    private Text passphraseText;
    private Text confirmText;
    private Button showPassphraseCheck;
    private ProgressBar strengthBar;
    private Label strengthLabel;
    private Label matchLabel;
    private char passphraseEchoChar;

    protected ExportConnectionsPageOutput() {
        super("Output file");
        setTitle("Output file and passphrase");
        setDescription("The archive is encrypted with a passphrase you choose.");
    }

    @Override
    public void createControl(Composite parent) {
        Composite composite = UIUtils.createComposite(parent, 1);
        composite.setLayoutData(new GridData(GridData.FILL_BOTH));

        createFileGroup(composite);
        createPassphraseGroup(composite);

        createWrappedWarning(
            composite,
            "The archive contains saved database and SSH passwords and, when used, the contents of private key "
                + "and certificate files. Anyone who has both the file and the passphrase gets full access to "
                + "these connections - send the passphrase through a different channel than the file itself.");

        setControl(composite);
        updatePageCompletion();
    }

    private void createFileGroup(@NotNull Composite parent) {
        Group fileGroup = createGroup(parent, "Target file", 3);

        fileText = UIUtils.createLabelText(fileGroup, "File", suggestFileName(), SWT.BORDER);
        GridData fileGd = new GridData(GridData.FILL_HORIZONTAL);
        // A Text asks for as much width as its content - and the content here is an absolute path
        fileGd.widthHint = UIUtils.getFontHeight(fileGroup) * 30;
        fileText.setLayoutData(fileGd);
        fileText.addModifyListener(e -> updatePageCompletion());
        UIUtils.createDialogButton(fileGroup, "Browse ...", new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                File file = DialogUtils.selectFileForSave(
                    getShell(),
                    "Export connections",
                    new String[]{ConnectionTransferConstants.FILE_MASK, "*"},
                    new String[]{ConnectionTransferConstants.FILE_TYPE_NAME, "All files"},
                    DEFAULT_FILE_NAME + ConnectionTransferConstants.FILE_EXT);
                if (file != null) {
                    fileText.setText(file.getAbsolutePath());
                }
            }
        });

        UIUtils.createInfoLabel(
            fileGroup,
            "The " + ConnectionTransferConstants.FILE_EXT + " extension is added automatically.",
            GridData.FILL_HORIZONTAL,
            3);
    }

    private void createPassphraseGroup(@NotNull Composite parent) {
        Group passGroup = createGroup(parent, "Passphrase", 3);

        passphraseText = UIUtils.createLabelText(passGroup, "Passphrase", "", SWT.BORDER | SWT.PASSWORD);
        passphraseText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        passphraseEchoChar = passphraseText.getEchoChar();
        passphraseText.addModifyListener(e -> updatePageCompletion());

        showPassphraseCheck = UIUtils.createCheckbox(passGroup, "Show", "Reveal what you typed", false, 1);
        showPassphraseCheck.addSelectionListener(new SelectionAdapter() {
            @Override
            public void widgetSelected(SelectionEvent e) {
                char echo = showPassphraseCheck.getSelection() ? '\0' : passphraseEchoChar;
                passphraseText.setEchoChar(echo);
                confirmText.setEchoChar(echo);
            }
        });

        confirmText = UIUtils.createLabelText(passGroup, "Confirm", "", SWT.BORDER | SWT.PASSWORD);
        confirmText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        confirmText.addModifyListener(e -> updatePageCompletion());
        matchLabel = new Label(passGroup, SWT.NONE);
        GridData matchGd = new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING);
        matchGd.widthHint = UIUtils.getFontHeight(passGroup) * 6;
        matchLabel.setLayoutData(matchGd);

        UIUtils.createControlLabel(passGroup, "Strength");
        strengthBar = new ProgressBar(passGroup, SWT.HORIZONTAL | SWT.SMOOTH);
        strengthBar.setMinimum(0);
        strengthBar.setMaximum(100);
        strengthBar.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
        strengthLabel = new Label(passGroup, SWT.NONE);
        GridData strengthGd = new GridData(GridData.HORIZONTAL_ALIGN_BEGINNING);
        strengthGd.widthHint = UIUtils.getFontHeight(passGroup) * 6;
        strengthLabel.setLayoutData(strengthGd);
    }

    /**
     * A path the user can accept as-is. Only the file name is opinionated - the folder is wherever the last
     * file dialog left off, falling back to the user home.
     */
    @NotNull
    private static String suggestFileName() {
        File folder = DialogUtils.getCurDialogFolder() == null ? null : new File(DialogUtils.getCurDialogFolder());
        if (folder == null || !folder.isDirectory()) {
            folder = new File(System.getProperty("user.home", "."));
        }
        return new File(folder, DEFAULT_FILE_NAME + ConnectionTransferConstants.FILE_EXT).getAbsolutePath();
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
        String passphrase = passphraseText.getText();
        updateStrength(passphrase);
        updateMatch(passphrase);

        if (CommonUtils.isEmpty(fileText.getText().trim())) {
            setMessage("Specify the target file", IMessageProvider.NONE);
            setErrorMessage(null);
            return false;
        }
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
        // Overwriting is allowed, but silently replacing an existing archive would be a bad surprise
        Path target = getTargetFile();
        if (target != null && Files.exists(target)) {
            setMessage("The file already exists and will be overwritten", IMessageProvider.WARNING);
        } else {
            setMessage(null);
        }
        return true;
    }

    private void updateStrength(@NotNull String passphrase) {
        if (strengthBar == null || strengthBar.isDisposed()) {
            return;
        }
        int score = scorePassphrase(passphrase);
        strengthBar.setSelection(score);
        final String title;
        final int state;
        if (passphrase.isEmpty()) {
            title = "";
            state = SWT.NORMAL;
        } else if (score < 40) {
            title = "Weak";
            state = SWT.ERROR;
        } else if (score < 70) {
            title = "Fair";
            state = SWT.PAUSED;
        } else {
            title = "Strong";
            state = SWT.NORMAL;
        }
        // Colours the bar on Windows; a no-op elsewhere, where the title carries the message on its own
        strengthBar.setState(state);
        strengthLabel.setText(title);
    }

    private void updateMatch(@NotNull String passphrase) {
        if (matchLabel == null || matchLabel.isDisposed()) {
            return;
        }
        if (passphrase.isEmpty() || confirmText.getText().isEmpty()) {
            matchLabel.setText("");
        } else {
            matchLabel.setText(passphrase.equals(confirmText.getText()) ? "Match" : "No match");
        }
    }

    /**
     * A deliberately simple 0-100 heuristic - length dominates, character variety adds to it. It only drives
     * the indicator; the hard rule is the minimum length checked in {@link #determinePageCompletion()}.
     */
    private static int scorePassphrase(@NotNull String passphrase) {
        if (passphrase.isEmpty()) {
            return 0;
        }
        int score = Math.min(50, passphrase.length() * 3);
        boolean lower = false;
        boolean upper = false;
        boolean digit = false;
        boolean other = false;
        for (char c : passphrase.toCharArray()) {
            if (Character.isLowerCase(c)) {
                lower = true;
            } else if (Character.isUpperCase(c)) {
                upper = true;
            } else if (Character.isDigit(c)) {
                digit = true;
            } else {
                other = true;
            }
        }
        int classes = (lower ? 1 : 0) + (upper ? 1 : 0) + (digit ? 1 : 0) + (other ? 1 : 0);
        score += classes * 12;
        if (passphrase.length() >= 16) {
            score += 10;
        }
        return Math.min(100, score);
    }

    /**
     * {@code UIUtils.createWarningLabel} renders a CLabel, which never wraps - a paragraph of text in one
     * would set the width of the whole wizard. This keeps the icon but lets the text flow.
     */
    private static void createWrappedWarning(@NotNull Composite parent, @NotNull String text) {
        Composite panel = UIUtils.createComposite(parent, 2);
        panel.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

        Label icon = new Label(panel, SWT.NONE);
        icon.setImage(DBeaverIcons.getImage(DBIcon.SMALL_WARNING));
        icon.setLayoutData(new GridData(SWT.CENTER, SWT.BEGINNING, false, false));

        Label message = new Label(panel, SWT.WRAP);
        message.setText(text);
        GridData gd = new GridData(GridData.FILL_HORIZONTAL);
        gd.widthHint = UIUtils.getFontHeight(parent) * TEXT_WIDTH_CHARS;
        message.setLayoutData(gd);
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
