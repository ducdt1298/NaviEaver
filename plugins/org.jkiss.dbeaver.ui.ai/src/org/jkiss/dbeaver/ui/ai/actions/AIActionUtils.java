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
package org.jkiss.dbeaver.ui.ai.actions;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.UIExecutionQueue;
import org.jkiss.dbeaver.ui.ai.chat.controls.AIChatControl;
import org.jkiss.dbeaver.ui.ai.chat.AIChatView;

/**
 * NaviEaver: shared plumbing for the PRO-equivalent AI actions - "Fix with AI", "Explain with AI"
 * and "Describe with AI".
 * <p>
 * All three do the same thing once their context is gathered: open the AI Chat view and send one
 * prepared prompt. {@code AIChatView.show()} and {@code AIChatControl.submitPrompt(String)} are both
 * public and had no callers in CE - these are the seams DBeaver PRO uses, left in place.
 * <p>
 * {@code submitPrompt} is deliberately preferred over staging text in the prompt box: it already
 * handles the metadata-transfer confirmation and opens the preference page when the engine is not
 * configured, and staging would need a new accessor on {@code AIChatControl}.
 */
public final class AIActionUtils {

    private static final Log log = Log.getLog(AIActionUtils.class);

    private AIActionUtils() {
    }

    /**
     * Opens the AI Chat view, binds it to {@code container}, and sends {@code prompt} as a user
     * message.
     * <p>
     * Binding the connection is not cosmetic. Without it the chat opens with "No connection", which
     * leaves {@code AIDatabaseContext} empty - and the schema tools the prompts rely on
     * ({@code listTableNames}, {@code getTableDetails}) then fail with "No database connection", so
     * the model has to guess at the structure it was told to read.
     *
     * @param container the connection the question is about; may be null when there is none to bind
     * @param errorTitle title for the error dialog if the chat view cannot be opened
     */
    public static void askInChat(
        @NotNull String prompt,
        @Nullable DBPDataSourceContainer container,
        @NotNull String errorTitle
    ) {
        try {
            AIChatControl chat = AIChatView.show().getChat();
            if (container == null) {
                chat.submitPrompt(prompt);
                return;
            }
            // Queued, not called directly. Showing the view fires partActivated, and the view's own
            // AIChatViewHandler answers that by queueing updateActiveConversation() - which takes the
            // chat's datasource from the *active editor*, and sets it to null when that editor is not
            // a datasource provider. Binding synchronously here would be overwritten a moment later,
            // which is what left the chat on "No connection" after a navigator right-click. Queueing
            // puts this behind that update instead.
            UIExecutionQueue.queueExec(() -> {
                if (chat.isDisposed()) {
                    return;
                }
                try {
                    chat.setDataSource(container);
                    chat.submitPrompt(prompt);
                } catch (DBException e) {
                    log.error("Error binding AI chat to " + container.getName(), e);
                    DBWorkbench.getPlatformUI().showError(errorTitle, "Could not open the AI Chat view", e);
                }
            });
        } catch (DBException e) {
            log.error("Error opening AI chat", e);
            DBWorkbench.getPlatformUI().showError(errorTitle, "Could not open the AI Chat view", e);
        }
    }

    /**
     * Renders a labelled block for a prompt. Fenced so the model does not mistake a long SQL
     * statement or plan dump for instructions addressed to it.
     */
    @NotNull
    public static String fencedBlock(@NotNull String label, @NotNull String content) {
        return label + ":\n```\n" + content.strip() + "\n```\n";
    }
}
