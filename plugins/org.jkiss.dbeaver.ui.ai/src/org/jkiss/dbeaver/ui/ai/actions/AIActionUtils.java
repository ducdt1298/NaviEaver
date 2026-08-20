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
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.ai.AIContextSettings;
import org.jkiss.dbeaver.model.ai.AIDatabaseScope;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.UIExecutionQueue;
import org.jkiss.dbeaver.ui.ai.chat.AIChatUtils;
import org.jkiss.dbeaver.ui.ai.chat.controls.AIChatControl;
import org.jkiss.dbeaver.ui.ai.chat.AIChatView;
import org.jkiss.utils.CommonUtils;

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
        askInChat(prompt, container, null, errorTitle);
    }

    /**
     * As above, but also narrows the chat's database scope to {@code scopeObject} so the schema tools
     * are allowed to read it.
     * <p>
     * Binding the connection alone is not enough. The scope defaults to
     * {@link AIDatabaseScope#CURRENT_DATABASE}, and the functions enforce it: for an object outside
     * the connection's <em>currently active</em> database, {@code listSchemaNames} and
     * {@code listTableNames} refuse the call with "Container 'x' is not in scope. Access restricted."
     * So asking about a schema in one database while the SQL editor sits on another could not work,
     * however the prompt was worded - the model was told to read the structure and then denied every
     * attempt.
     * <p>
     * Scoping to the object itself is what the user would otherwise do by hand through the chat's
     * scope selector, and it covers the whole subtree: {@code AIDatabaseContext} derives the custom
     * catalog and schema sets with {@code DBStructUtils.getObjectCatalog/getObjectSchema}, which
     * return the object itself when it is already a catalog or a schema, and
     * {@code AIUtils.isObjectInScope} accepts a child whose parent is in the custom list.
     *
     * @param scopeObject the object the question is about; null leaves the scope as configured
     */
    public static void askInChat(
        @NotNull String prompt,
        @Nullable DBPDataSourceContainer container,
        @Nullable DBSObject scopeObject,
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
                    // After setDataSource, which replaces the active settings wholesale, and before
                    // submitPrompt, which reads them.
                    applyCustomScope(chat, scopeObject);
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
     * Pins the chat's scope to a single object.
     * <p>
     * Mutates whichever settings instance {@code submitPrompt} will read - the conversation's own
     * override when it has one, the active completion settings otherwise - because picking the wrong
     * one would leave the scope unchanged for the request that needs it. Persisted through the same
     * helper the manual scope picker uses, so the change is visible in the chat's scope selector
     * rather than being invisible state.
     */
    private static void applyCustomScope(@NotNull AIChatControl chat, @Nullable DBSObject scopeObject) {
        if (scopeObject == null) {
            return;
        }
        String objectId = DBUtils.getObjectFullId(scopeObject);
        if (CommonUtils.isEmpty(objectId)) {
            return;
        }
        // A datasource-level object is not a container the CUSTOM scope can express: AIDatabaseContext
        // resolves custom entities into catalog and schema sets, and a datasource belongs to neither, so
        // pinning CUSTOM here would leave both sets empty and every metadata tool would then refuse the
        // whole connection. CURRENT_DATASOURCE says the same thing in the vocabulary the scope checks use.
        boolean wholeDataSource = scopeObject instanceof DBPDataSource
            || scopeObject instanceof DBPDataSourceContainer;
        AIContextSettings settings = chat.getActiveConversation() == null
            ? null
            : chat.getActiveConversation().getCustomSettings();
        if (settings == null) {
            settings = chat.getCompletionSettings();
        }
        if (settings == null) {
            // No settings yet means no connection was bound; the tools would fail for that reason
            // instead, and there is nothing here to scope.
            return;
        }
        if (wholeDataSource) {
            settings.setScope(AIDatabaseScope.CURRENT_DATASOURCE);
            settings.setCustomObjectIds(new String[0]);
        } else {
            settings.setScope(AIDatabaseScope.CUSTOM);
            settings.setCustomObjectIds(new String[]{objectId});
        }
        AIChatUtils.saveContextSettings(chat.getActiveConversation(), settings);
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
