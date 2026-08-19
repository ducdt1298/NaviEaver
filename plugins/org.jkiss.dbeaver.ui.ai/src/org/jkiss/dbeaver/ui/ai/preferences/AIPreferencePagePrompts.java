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
package org.jkiss.dbeaver.ui.ai.preferences;

import org.eclipse.core.runtime.IAdaptable;
import org.eclipse.jface.layout.GridLayoutFactory;
import org.eclipse.jface.viewers.*;
import org.eclipse.jface.window.ToolTip;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.TextStyle;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;
import org.eclipse.ui.IWorkbenchPropertyPage;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.ai.AISettings;
import org.jkiss.dbeaver.model.ai.registry.AIPromptGeneratorDescriptor;
import org.jkiss.dbeaver.model.ai.registry.AIPromptGeneratorRegistry;
import org.jkiss.dbeaver.model.ai.registry.AISettingsManager;
import org.jkiss.dbeaver.ui.BaseThemeSettings;
import org.jkiss.dbeaver.ui.DBeaverIcons;
import org.jkiss.dbeaver.ui.UITextUtils;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.ai.AIAssistant;
import org.jkiss.dbeaver.model.ai.AIPromptGenerator;
import org.jkiss.dbeaver.model.ai.registry.AIAssistantRegistry;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.ai.internal.AIUIMessages;
import org.jkiss.dbeaver.ui.controls.ListContentProvider;
import org.jkiss.dbeaver.ui.preferences.AbstractPrefPage;
import org.jkiss.utils.StringUtils;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AIPreferencePagePrompts extends AbstractPrefPage implements IWorkbenchPreferencePage, IWorkbenchPropertyPage {
    private static final Log log = Log.getLog(AIPreferencePagePrompts.class);

    public static final String PAGE_ID = "org.jkiss.dbeaver.preferences.ai.prompts";

    private final AISettingsManager settingsManager;
    private final AISettings settings;

    private final Map<String, String> customInstructions = new LinkedHashMap<>();

    private AIPromptGeneratorDescriptor activeGenerator;
    private Viewer promptsViewer;
    private Text instructionsText;
    /**
     * NaviEaver: read-only view of the prompt the tool actually sends. Upstream only offered the
     * custom-instructions box, so the default prompt - the part that does the real work - was
     * invisible and the panel looked empty on a fresh install.
     */
    private Text defaultPromptText;

    public AIPreferencePagePrompts() {
        this.settingsManager = AISettingsManager.getInstance();
        this.settings = settingsManager.getSettings();
        this.customInstructions.putAll(settingsManager.getSettings().getCustomInstructions());
    }

    @Override
    public void init(@NotNull IWorkbench workbench) {
        // do nothing
    }

    @NotNull
    @Override
    public IAdaptable getElement() {
        return settings;
    }

    @Override
    public void setElement(@NotNull IAdaptable element) {
        // do nothing
    }

    @NotNull
    @Override
    protected Control createPreferenceContent(@NotNull Composite parent) {
        var generators = AIPromptGeneratorRegistry.getInstance().getAllPromptGenerator().stream()
            .sorted(Comparator.comparing(AIPromptGeneratorDescriptor::getLabel))
            .toList();

        var sash = new SashForm(parent, SWT.HORIZONTAL | SWT.SMOOTH);
        promptsViewer = createViewer(sash, generators);
        instructionsText = createEditor(sash);

        sash.setSashWidth(6);
        sash.setWeights(30, 70);

        UIUtils.createInfoLabel(parent, AIUIMessages.gpt_preference_page_prompts_hint);

        promptsViewer.setSelection(new StructuredSelection(generators.getFirst()));

        return sash;
    }

    @Override
    public boolean performOk() {
        var instructions = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : customInstructions.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                instructions.put(entry.getKey(), entry.getValue());
            }
        }

        settings.setCustomInstructions(instructions);
        settingsManager.saveSettings();

        return super.performOk();
    }

    @Override
    protected void performDefaults() {
        customInstructions.clear();
        activeGenerator = null;
        instructionsText.setText("");
        promptsViewer.refresh();
    }

    @NotNull
    private Viewer createViewer(@NotNull Composite parent, @NotNull List<AIPromptGeneratorDescriptor> generators) {
        var viewer = new TableViewer(parent, SWT.BORDER | SWT.H_SCROLL | SWT.V_SCROLL);
        viewer.setContentProvider(new ListContentProvider());
        viewer.setLabelProvider(new DelegatingStyledCellLabelProvider(new ViewerLabelProvider()));
        viewer.setInput(generators);
        viewer.addSelectionChangedListener(event -> {
            IStructuredSelection selection = event.getStructuredSelection();
            if (!selection.isEmpty()) {
                var descriptor = (AIPromptGeneratorDescriptor) selection.getFirstElement();
                onGeneratorChanged(descriptor);
            }
        });
        ColumnViewerToolTipSupport.enableFor(viewer, ToolTip.NO_RECREATE);

        return viewer;
    }

    @NotNull
    private Text createEditor(@NotNull Composite parent) {
        var contents = new Composite(parent, SWT.NONE);
        contents.setLayout(GridLayoutFactory.fillDefaults().create());

        // NaviEaver: the built-in prompt on top, read-only, so it is visible at all; the editable
        // additions below it. The split is 60/40 because the default prompt is much the longer text.
        UIUtils.createControlLabel(contents, "Built-in prompt (read-only)");
        defaultPromptText = new Text(contents, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL | SWT.READ_ONLY);
        GridData defaultGd = new GridData(SWT.FILL, SWT.FILL, true, true);
        defaultGd.heightHint = 220;
        // A wrapping Text with no widthHint reports its full unwrapped text as its preferred width,
        // and the preference dialog honours that - which is what blew the page open. The hint caps
        // the preferred size; FILL still lets it grow with the dialog.
        defaultGd.widthHint = 420;
        defaultPromptText.setLayoutData(defaultGd);

        UIUtils.createControlLabel(contents, "Your additional instructions");
        var editor = new Text(contents, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        GridData editorGd = new GridData(SWT.FILL, SWT.FILL, true, true);
        editorGd.heightHint = 140;
        editorGd.widthHint = 420;
        editor.setLayoutData(editorGd);
        editor.addModifyListener(e -> onInstructionsChanged(editor.getText().strip()));

        return editor;
    }

    /**
     * NaviEaver: renders the prompt a generator produces, so the user can see what is actually sent.
     * <p>
     * Built with a null database context - the page has no live connection - so the datasource-specific
     * section is absent here while everything else (general rules, output formats, join hint) matches
     * what the engine receives. The generator itself appends the saved custom instructions, which is
     * why the preview is refreshed from settings rather than from the edit box.
     */
    private void updateDefaultPromptPreview(@NotNull AIPromptGeneratorDescriptor generator) {
        if (defaultPromptText == null || defaultPromptText.isDisposed()) {
            return;
        }
        try {
            AIPromptGenerator promptGenerator = generator.createGenerator();
            AIAssistant assistant = AIAssistantRegistry.getInstance()
                .getAssistant(DBWorkbench.getPlatform().getWorkspace());
            defaultPromptText.setText(promptGenerator.build(assistant, null));
        } catch (Exception e) {
            log.debug("Cannot render prompt preview for '" + generator.getId() + "'", e);
            defaultPromptText.setText("Could not render this prompt: " + e.getMessage());
        }
    }

    private void onGeneratorChanged(@NotNull AIPromptGeneratorDescriptor generator) {
        activeGenerator = generator;
        instructionsText.setText(getCustomInstructions(generator));
        updateDefaultPromptPreview(generator);
    }

    private void onInstructionsChanged(@NotNull String instructions) {
        if (activeGenerator != null) {
            var previous = customInstructions.put(activeGenerator.getId(), instructions);
            if (previous == null || !previous.equals(instructions)) {
                promptsViewer.refresh();
            }
        }
    }

    private boolean isModified(@NotNull AIPromptGeneratorDescriptor generator) {
        return !getCustomInstructions(generator).isEmpty();
    }

    @NotNull
    private String getCustomInstructions(@NotNull AIPromptGeneratorDescriptor generator) {
        return customInstructions.getOrDefault(generator.getId(), "");
    }

    private final class ViewerLabelProvider extends ColumnLabelProvider implements DelegatingStyledCellLabelProvider.IStyledLabelProvider {
        private static final StyledString.Styler ITALIC_STYLER = new StyledString.Styler() {
            @Override
            public void applyStyles(@NotNull TextStyle style) {
                style.font = BaseThemeSettings.instance.treeAndTableFontItalic;
            }
        };

        @NotNull
        @Override
        public StyledString getStyledText(Object element) {
            var descriptor = (AIPromptGeneratorDescriptor) element;
            var modified = isModified(descriptor);
            return new StyledString(descriptor.getLabel(), modified ? ITALIC_STYLER : null);
        }

        @Nullable
        @Override
        public Image getImage(@NotNull Object element) {
            var descriptor = (AIPromptGeneratorDescriptor) element;
            return descriptor.getIcon() != null ? DBeaverIcons.getImage(descriptor.getIcon()) : null;
        }

        @Override
        public String getToolTipText(Object element) {
            var descriptor = (AIPromptGeneratorDescriptor) element;
            String description = descriptor.getDescription();
            if (description != null) {
                description = StringUtils.wrap(description, UITextUtils.TOOLTIP_WRAP_LENGTH);
            }
            return description;
        }
    }
}
