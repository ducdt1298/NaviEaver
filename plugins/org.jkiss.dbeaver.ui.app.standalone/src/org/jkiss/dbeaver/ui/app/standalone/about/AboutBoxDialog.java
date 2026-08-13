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
package org.jkiss.dbeaver.ui.app.standalone.about;

import org.eclipse.core.runtime.IProduct;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.resource.JFaceColors;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.graphics.*;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.*;
import org.eclipse.ui.plugin.AbstractUIPlugin;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.core.CoreMessages;
import org.jkiss.dbeaver.model.impl.app.ApplicationRegistry;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.controls.decorations.HolidayDecorations;
import org.jkiss.dbeaver.ui.dialogs.InformationDialog;
import org.jkiss.dbeaver.utils.GeneralUtils;
import org.jkiss.utils.CommonUtils;

import java.io.InputStream;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Locale;

/**
 * About box
 */
public class AboutBoxDialog extends InformationDialog
{
    public static final String PRODUCT_PROP_SUB_TITLE = "subTitle"; //$NON-NLS-1$
    public static final String PRODUCT_PROP_COPYRIGHT = "copyright"; //$NON-NLS-1$

    private final Font NAME_FONT, TITLE_FONT, LEGAL_FONT;
    private static final Log log = Log.getLog(AboutBoxDialog.class);

    private Image splashImage;

    public AboutBoxDialog(Shell shell)
    {
        super(shell);
        final FontData[] data = JFaceResources.getDialogFont().getFontData();

        data[0].height += 1;
        TITLE_FONT = new Font(shell.getDisplay(), data);

        data[0].height += 4;
        data[0].setStyle(data[0].getStyle() | SWT.BOLD);
        NAME_FONT = new Font(shell.getDisplay(), data);

        final FontData[] legalData = JFaceResources.getDialogFont().getFontData();
        legalData[0].height = Math.max(7, legalData[0].height - 1);
        LEGAL_FONT = new Font(shell.getDisplay(), legalData);
    }

    @Override
    protected boolean isBanner() {
        return true;
    }

    @Override
    public boolean close() {
        NAME_FONT.dispose();
        TITLE_FONT.dispose();
        LEGAL_FONT.dispose();

        if (splashImage != null) {
            UIUtils.dispose(splashImage);
            splashImage = null;
        }
        return super.close();
    }

    @Override
    protected void configureShell(Shell newShell) {
        super.configureShell(newShell);
        newShell.setText(CoreMessages.dialog_about_title);
    }

    @Override
    protected Control createDialogArea(Composite parent)
    {
        Color background = JFaceColors.getBannerBackground(parent.getDisplay());
        //Color foreground = JFaceColors.getBannerForeground(parent.getDisplay());
        parent.setBackground(background);

        Composite group = new Composite(parent, SWT.NONE);
        group.setBackground(background);
        GridLayout layout = new GridLayout(1, false);
        layout.marginHeight = 20;
        layout.marginWidth = 20;
        group.setLayout(layout);
        group.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));

        GridData gd;

        IProduct product = Platform.getProduct();

        {
            Label nameLabel = new Label(group, SWT.NONE);
            nameLabel.setBackground(background);
            nameLabel.setFont(NAME_FONT);
            nameLabel.setText(product.getName());
            gd = new GridData(GridData.FILL_HORIZONTAL);
            gd.horizontalAlignment = GridData.CENTER;
            nameLabel.setLayoutData(gd);
        }

        Label titleLabel = new Label(group, SWT.NONE);
        titleLabel.setBackground(background);
        titleLabel.setFont(TITLE_FONT);
        titleLabel.setText(product.getProperty(PRODUCT_PROP_SUB_TITLE));
        gd = new GridData(GridData.FILL_HORIZONTAL);
        gd.horizontalAlignment = GridData.CENTER;
        titleLabel.setLayoutData(gd);
        // NaviEaver: previously a double-click on the subtitle opened the Eclipse Installation
        // Details dialog (which exposes Check-for-Updates / Software-Sites tabs). Removed —
        // internal-only build, user shouldn't be able to reach upstream update UI.

        if (splashImage == null) {
            try {
                URL splashResource = ApplicationRegistry.getInstance().getApplication().getContributorBundle().getResource("splash.png");
                if (splashResource != null) {
                    try (InputStream is = splashResource.openStream()) {
                        Image img = new Image(getShell().getDisplay(), is);

                        splashImage = new Image(img.getDevice(), 400, 200);
                        GC gc = new GC(splashImage);
                        gc.setAntialias(SWT.ON);
                        gc.setInterpolation(SWT.HIGH);
                        gc.drawImage(img, 0, 0,
                            img.getBounds().width, img.getBounds().height,
                            0, 0, splashImage.getBounds().width, splashImage.getBounds().height);
                        gc.dispose();
                        img.dispose();
                    }
                }
            } catch (Exception e) {
                log.debug(e);
            }
        }

        {
            Image aboutImage = AbstractUIPlugin.imageDescriptorFromPlugin(
                Platform.getProduct().getDefiningBundle().getSymbolicName(),
            "icons/navieaver_about.png").createImage();
            parent.addDisposeListener(e -> aboutImage.dispose());

            final Image image = splashImage != null ? splashImage : aboutImage;
            final Canvas canvas = new Canvas(group, SWT.DOUBLE_BUFFERED | SWT.NO_BACKGROUND) {
                @Override
                public Point computeSize(int wHint, int hHint, boolean changed) {
                    final Rectangle bounds = image.getBounds();
                    return new Point(bounds.width, bounds.height);
                }
            };
            canvas.setLayoutData(new GridData(SWT.CENTER, SWT.BEGINNING, true, true));
            canvas.addPaintListener(e -> e.gc.drawImage(image, 0, 0));
            HolidayDecorations.install(canvas);
        }

        Text versionLabel = new Text(group, SWT.NONE);
        versionLabel.setEditable(false);
        versionLabel.setBackground(background);
        versionLabel.setText(
            CoreMessages.dialog_about_label_version + "0.0.5"
            + "  ·  Engine: DBeaver " + GeneralUtils.getPlainVersion());
        gd = new GridData(GridData.FILL_HORIZONTAL);
        gd.horizontalAlignment = GridData.CENTER;
        versionLabel.setLayoutData(gd);

        Label releaseTimeLabel = new Label(group, SWT.NONE);
        releaseTimeLabel.setBackground(background);
        releaseTimeLabel.setText("Release date: " + new SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(GeneralUtils.getProductReleaseDate()));
        gd = new GridData(GridData.FILL_HORIZONTAL);
        gd.horizontalAlignment = GridData.CENTER;
        releaseTimeLabel.setLayoutData(gd);

        Label separator = new Label(group, SWT.SEPARATOR | SWT.HORIZONTAL);
        gd = new GridData(GridData.FILL_HORIZONTAL);
        gd.verticalIndent = 8;
        separator.setLayoutData(gd);

        Color legalForeground = parent.getDisplay().getSystemColor(SWT.COLOR_DARK_GRAY);

        // Copyright split into centered lines on " — ".
        // Keeps plugin.xml's copyright as a single line (used for Windows .exe metadata)
        // while presenting it as a more readable multi-line block here.
        String copyrightText = product.getProperty(PRODUCT_PROP_COPYRIGHT);
        if (copyrightText == null) {
            copyrightText = "";
        }
        boolean firstLine = true;
        for (String line : copyrightText.split(" — ")) {
            Label authorLabel = new Label(group, SWT.NONE);
            authorLabel.setBackground(background);
            authorLabel.setForeground(legalForeground);
            authorLabel.setFont(LEGAL_FONT);
            authorLabel.setText(line.trim());
            gd = new GridData(GridData.FILL_HORIZONTAL);
            gd.horizontalAlignment = GridData.CENTER;
            if (firstLine) {
                gd.verticalIndent = 6;
                firstLine = false;
            }
            authorLabel.setLayoutData(gd);
        }

        Label licenseLabel = new Label(group, SWT.NONE);
        licenseLabel.setBackground(background);
        licenseLabel.setForeground(legalForeground);
        licenseLabel.setFont(LEGAL_FONT);
        licenseLabel.setText("Licensed under the Apache License, Version 2.0");
        gd = new GridData(GridData.FILL_HORIZONTAL);
        gd.horizontalAlignment = GridData.CENTER;
        licenseLabel.setLayoutData(gd);

        String infoDetails = DBWorkbench.getPlatform().getApplication().getInfoDetails();
        if (!CommonUtils.isEmpty(infoDetails)) {
            Text extraText = new Text(group, SWT.MULTI | SWT.BORDER | SWT.READ_ONLY | SWT.WRAP | SWT.V_SCROLL);
            extraText.setLayoutData(new GridData(GridData.FILL_HORIZONTAL));
            extraText.setText(infoDetails);
        }

        Dialog.applyDialogFont(group);

        return parent;
    }

}