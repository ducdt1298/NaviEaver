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
package org.jkiss.dbeaver.ui.app.config.pages;

import org.eclipse.e4.ui.css.swt.theme.ITheme;
import org.eclipse.e4.ui.css.swt.theme.IThemeEngine;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.ui.PlatformUI;
import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.app.config.nls.ProductConfigMessages;
import org.jkiss.dbeaver.ui.forms.UIObservable;
import org.jkiss.dbeaver.ui.forms.UIObservables;
import org.jkiss.dbeaver.ui.forms.UIPanelBuilder;

import java.util.function.Consumer;

/**
 * NaviEaver: theme choice only.
 * <p>
 * The "preferred database structure view in navigator" section - Simplified / Full / Custom, with
 * its Customize dialog and its docs link - was removed. It asked a first-run user to commit to a
 * database-metadata question before they have connected to anything, and the same choice is
 * available per connection and in the preferences afterwards. Consequence worth knowing: the wizard
 * no longer calls {@code DataSourceNavigatorSettings.setDefaultSettings}, so new connections keep
 * whatever default the platform already has instead of one picked here.
 */
public class ProductConfigAppearancePage extends ProductConfigWizardPage {
    private final IThemeEngine themeEngine;
    private final UIObservable<ITheme> currentTheme;

    public ProductConfigAppearancePage() {
        super(ProductConfigMessages.appearance_title, ProductConfigMessages.appearance_description);

        themeEngine = PlatformUI.getWorkbench().getService(IThemeEngine.class);
        currentTheme = UIObservable.of(themeEngine.getActiveTheme(), ITheme.class);
        currentTheme.addChangeListener((ignored, theme) -> {
            themeEngine.setTheme(theme, false);
            getWizard().markForRestart();
        });
    }

    @Override
    public void createControl(@NotNull Composite parent) {
        setControl(UIPanelBuilder.build(parent, buildPanel()));
    }

    @Override
    public boolean isPageApplicable() {
        return DBWorkbench.getPlatform().getApplication().isStandalone();
    }

    @Override
    public void applySettings() {
        // The only difference from the change listener is that we persist the theme here
        themeEngine.setTheme(currentTheme.get(), true);
    }

    @NotNull
    private Consumer<UIPanelBuilder> buildPanel() {
        return pb -> pb
            .margins(10, 10)
            .row(rb -> rb.label(ProductConfigMessages.appearance_theme_header))
            .row(rb -> rb.panel(pb1 -> pb1.indent(buildThemePanel())));
    }

    /**
     * NaviEaver: every theme the platform offers is selectable. Dark used to be disabled here
     * because the fork's own UI - the filter and sort panels above all - painted itself with
     * hard-coded light literals. That palette now comes from the theme colour registry
     * (ResultSetThemeSettings) and has a dark counterpart in e4-dark_dbeaver_prefstyle.css.
     */
    @NotNull
    private Consumer<UIPanelBuilder> buildThemePanel() {
        return pb -> {
            for (ITheme theme : themeEngine.getThemes()) {
                pb.row(rb -> rb.radioButton(
                    theme.getLabel(),
                    bb -> bb.selected(UIObservables.equals(currentTheme, theme))));
            }
        };
    }
}
