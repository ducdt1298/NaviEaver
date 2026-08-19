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
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.preferences.DBPPreferenceListener.PreferenceChangeEvent;
import org.jkiss.dbeaver.model.preferences.DBPPreferenceStore;
import org.jkiss.dbeaver.model.sql.SQLQuery;
import org.jkiss.dbeaver.model.sql.SQLQueryResult;
import org.jkiss.dbeaver.ui.controls.resultset.ResultSetModel;
import org.jkiss.dbeaver.ui.editors.sql.SQLEditor;
import org.jkiss.dbeaver.ui.editors.sql.SQLEditorListener;
import org.jkiss.dbeaver.ui.editors.sql.addins.SQLEditorAddIn;
import org.jkiss.utils.CommonUtils;

import java.io.PrintWriter;

/**
 * NaviEaver: remembers the last statement that failed in a SQL editor, so "Fix with AI" can be
 * offered no matter how the failure was presented.
 * <p>
 * The display-based hooks each cover only part of the problem, which is why this exists:
 * <ul>
 *   <li>the button on the result-set error panel appears only for a single statement, because
 *       executing a script never builds that panel;</li>
 *   <li>the Ctrl+1 quick fix needs a problem marker, and {@code SQLEditorBase.addProblem()} bails out
 *       when the editor input has no {@code IResource} - which is every unsaved console;</li>
 *   <li>and script execution with "stop and prompt" raises {@code ExecutionQueueErrorDialog}, a
 *       dialog shared with every other queued operation in the workbench, carrying a bare
 *       {@code Throwable} and no SQL context to build a prompt from.</li>
 * </ul>
 * Listening to the result instead sidesteps all three: {@code onQueryResult} fires for single
 * statements and scripts alike, in files and consoles alike, before any of that presentation happens.
 * <p>
 * One instance per editor - {@code SQLEditor} creates add-ins per editor and exposes them through
 * {@code findAddIn(Class)}, which is how {@link AIFixLastSqlErrorHandler} reaches the record.
 */
public class AISqlErrorTracker implements SQLEditorAddIn, SQLEditorListener {

    /** The failing statement and the driver's complaint about it. */
    public record FailedStatement(@NotNull String sql, @NotNull String errorMessage) {
    }

    @Nullable
    private SQLEditor editor;
    @Nullable
    private FailedStatement lastFailure;

    @Override
    public void init(@NotNull SQLEditor editor) {
        this.editor = editor;
        editor.addListener(this);
    }

    @Override
    public void cleanup(@NotNull SQLEditor editor) {
        editor.removeListener(this);
        this.editor = null;
        this.lastFailure = null;
    }

    @Nullable
    @Override
    public PrintWriter getServerOutputConsumer() {
        return null;
    }

    /** The last failure seen in this editor, or null if the last run succeeded. */
    @Nullable
    public FailedStatement getLastFailure() {
        return lastFailure;
    }

    @Nullable
    public DBPDataSourceContainer getDataSourceContainer() {
        return editor == null ? null : editor.getDataSourceContainer();
    }

    @Override
    public void onQueryResult(@NotNull DBPPreferenceStore contextPrefStore, @NotNull SQLQueryResult result) {
        Throwable error = result.getError();
        if (error == null) {
            // A clean run clears the record, so the action never offers a stale statement.
            lastFailure = null;
            return;
        }
        SQLQuery statement = result.getStatement();
        String sql = statement == null ? null : statement.getText();
        String message = rootMessage(error);
        if (CommonUtils.isEmpty(sql) || CommonUtils.isEmpty(message)) {
            return;
        }
        lastFailure = new FailedStatement(sql, message);
    }

    /**
     * The innermost message. The outer layers are DBeaver's own wrapping; the driver's own text is
     * what actually identifies the fault.
     */
    @Nullable
    private static String rootMessage(@NotNull Throwable error) {
        Throwable root = error;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        String message = root.getMessage();
        return CommonUtils.isEmpty(message) ? error.getMessage() : message;
    }

    // Remaining listener callbacks are of no interest here.

    @Override
    public void onConnect(DBPDataSourceContainer container) {
    }

    @Override
    public void onDisconnect(DBPDataSourceContainer container) {
    }

    @Override
    public void beforeQueryExecute(boolean script, boolean newTabs) {
    }

    @Override
    public void afterQueryExecute(boolean script, boolean newTabs) {
    }

    @Override
    public void onQueryChange(SQLQuery oldQuery, SQLQuery newQuery) {
    }

    @Override
    public void beforeQueryPlanExplain() {
    }

    @Override
    public void onDataSourceChanged(PreferenceChangeEvent event) {
    }

    @Override
    public void onDataReceived(
        @NotNull DBPPreferenceStore contextPrefStore,
        @NotNull ResultSetModel resultSet,
        @Nullable String name
    ) {
    }
}
