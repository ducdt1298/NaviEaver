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

import org.eclipse.core.runtime.IStatus;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.exec.DBCException;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.sql.DBSQLException;
import org.jkiss.dbeaver.model.sql.SQLQueryContainer;
import org.jkiss.dbeaver.model.sql.SQLScriptElement;
import org.jkiss.dbeaver.model.struct.DBSDataContainer;
import org.jkiss.dbeaver.ui.controls.resultset.IResultSetContainer;
import org.jkiss.dbeaver.ui.controls.resultset.IResultSetErrorAction;
import org.jkiss.utils.CommonUtils;

/**
 * NaviEaver: "Fix with AI" button on the result-set error panel - the equivalent of DBeaver PRO's
 * Fix SQL Errors.
 * <p>
 * Contributed through {@code org.jkiss.dbeaver.resultset.error}, an extension point CE declares and
 * uses exactly once (for "Go to error"), so this needs no change to any CE file. The button appears
 * in {@code ErrorDetailsPart} next to "Show Log" and "Details".
 * <p>
 * Caveat worth knowing: when the {@code RESULT_SET_SHOW_ERRORS_IN_DIALOG} preference is on, errors go
 * to a modal dialog instead of the error panel, and this button is never shown.
 */
public class AIFixSqlErrorAction implements IResultSetErrorAction {

    @Override
    public boolean isVisible(@NotNull IResultSetContainer container, @NotNull IStatus status) {
        // Nothing to fix without a statement to show the model.
        return CommonUtils.isNotEmpty(extractSql(container, status));
    }

    @Override
    public void perform(@NotNull IResultSetContainer container, @NotNull IStatus status) {
        String sql = extractSql(container, status);
        String message = extractErrorMessage(status);

        StringBuilder prompt = new StringBuilder("This statement failed. Explain why and give me a corrected version.\n\n");
        if (CommonUtils.isNotEmpty(sql)) {
            prompt.append(AIActionUtils.fencedBlock("Statement", sql));
        }
        if (CommonUtils.isNotEmpty(message)) {
            prompt.append("\n").append(AIActionUtils.fencedBlock("Error reported by the driver", message));
        }
        AIActionUtils.askInChat(prompt.toString(), resolveContainer(container), "Fix SQL error with AI");
    }

    /** The connection the failing statement ran on, so the chat can reach its schema. */
    @Nullable
    private static DBPDataSourceContainer resolveContainer(@NotNull IResultSetContainer container) {
        DBCExecutionContext executionContext = container.getExecutionContext();
        return executionContext == null ? null : executionContext.getDataSource().getContainer();
    }

    /**
     * Recovers the failing statement the same way {@code ResultSetViewer} does when it builds the
     * error panel: the exception carries it for real SQL failures, otherwise fall back to the
     * container's current query.
     */
    @Nullable
    private static String extractSql(@NotNull IResultSetContainer container, @NotNull IStatus status) {
        Throwable error = status.getException();
        if (error instanceof DBSQLException sqlError && CommonUtils.isNotEmpty(sqlError.getSqlQuery())) {
            return sqlError.getSqlQuery();
        }
        DBSDataContainer dataContainer = container.getDataContainer();
        if (dataContainer instanceof SQLQueryContainer queryContainer) {
            SQLScriptElement query = queryContainer.getQuery();
            if (query != null) {
                return query.getText();
            }
        }
        return null;
    }

    @Nullable
    private static String extractErrorMessage(@NotNull IStatus status) {
        Throwable error = status.getException();
        if (error != null) {
            // A DBCException wraps the driver's own message; that inner text is what diagnoses the fault.
            Throwable root = error;
            while (root.getCause() != null && root instanceof DBCException) {
                root = root.getCause();
            }
            String rootMessage = root.getMessage();
            if (CommonUtils.isNotEmpty(rootMessage)) {
                return rootMessage;
            }
        }
        return status.getMessage();
    }
}
