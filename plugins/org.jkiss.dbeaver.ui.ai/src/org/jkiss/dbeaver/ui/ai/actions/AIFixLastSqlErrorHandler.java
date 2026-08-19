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

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import org.jkiss.dbeaver.ui.editors.sql.SQLEditor;
import org.jkiss.utils.CommonUtils;

/**
 * NaviEaver: "Fix with AI" in the SQL editor, for whatever failed last.
 * <p>
 * Works from the record {@link AISqlErrorTracker} keeps rather than from anything on screen, so it is
 * available for a single statement or a whole script, in a saved file or an unsaved console, and
 * whether the failure was shown in the result panel or in the modal execution-error dialog. Those
 * presentation paths do not all offer a place to hang a button, and one of them offers no SQL context
 * at all.
 */
public class AIFixLastSqlErrorHandler extends AbstractHandler {

    @Nullable
    @Override
    public Object execute(@NotNull ExecutionEvent event) {
        IEditorPart editorPart = HandlerUtil.getActiveEditor(event);
        if (!(editorPart instanceof SQLEditor editor)) {
            return null;
        }
        AISqlErrorTracker tracker = editor.findAddIn(AISqlErrorTracker.class);
        AISqlErrorTracker.FailedStatement failure = tracker == null ? null : tracker.getLastFailure();
        if (failure == null) {
            DBWorkbench.getPlatformUI().showMessageBox(
                "Fix with AI",
                "No failed statement to fix - nothing in this editor has failed yet.",
                false);
            return null;
        }

        StringBuilder prompt = new StringBuilder(
            "This statement failed. Explain why and give me a corrected version.\n\n");
        prompt.append(AIActionUtils.fencedBlock("Statement", failure.sql())).append("\n");
        prompt.append(AIActionUtils.fencedBlock("Error reported by the driver", failure.errorMessage()));

        AIActionUtils.askInChat(prompt.toString(), editor.getDataSourceContainer(), "Fix SQL error with AI");
        return null;
    }

    @Override
    public void setEnabled(@Nullable Object evaluationContext) {
        setBaseEnabled(hasFailure(evaluationContext));
    }

    /**
     * Drives the menu item's enablement, so it is greyed out until something has actually failed.
     */
    private static boolean hasFailure(@Nullable Object evaluationContext) {
        if (evaluationContext == null) {
            return false;
        }
        Object activeEditor = HandlerUtil.getVariable(evaluationContext, "activeEditor");
        if (!(activeEditor instanceof SQLEditor editor)) {
            return false;
        }
        AISqlErrorTracker tracker = editor.findAddIn(AISqlErrorTracker.class);
        if (tracker == null || tracker.getLastFailure() == null) {
            return false;
        }
        return CommonUtils.isNotEmpty(tracker.getLastFailure().sql());
    }
}
