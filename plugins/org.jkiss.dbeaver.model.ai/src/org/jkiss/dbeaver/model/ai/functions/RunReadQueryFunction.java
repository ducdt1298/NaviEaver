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
package org.jkiss.dbeaver.model.ai.functions;

import org.jkiss.code.NotNull;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.ai.AIConstants;
import org.jkiss.dbeaver.model.ai.AIFunction;
import org.jkiss.dbeaver.model.ai.AIFunctionContext;
import org.jkiss.dbeaver.model.ai.AIFunctionDescriptor;
import org.jkiss.dbeaver.model.ai.AIFunctionResult;
import org.jkiss.dbeaver.model.ai.AIFunctionType;
import org.jkiss.dbeaver.model.ai.AIFunctionVerifier;
import org.jkiss.dbeaver.model.ai.engine.AIDatabaseContext;
import org.jkiss.dbeaver.model.data.DBDDisplayFormat;
import org.jkiss.dbeaver.model.data.DBDValueHandler;
import org.jkiss.dbeaver.model.exec.DBCAttributeMetaData;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionPurpose;
import org.jkiss.dbeaver.model.exec.DBCResultSet;
import org.jkiss.dbeaver.model.exec.DBCSession;
import org.jkiss.dbeaver.model.exec.DBCStatement;
import org.jkiss.dbeaver.model.exec.DBCStatementType;
import org.jkiss.dbeaver.model.impl.AbstractExecutionSource;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.sql.SQLQuery;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * NaviEaver: lets the assistant read actual rows.
 * <p>
 * The system prompt already tells the model "if user wants to see table data then show it in markdown
 * table format" (AIPromptUtils.createGenerateQueryInstructions) - but until this function there was no
 * tool that could read a single row, so the instruction described a capability that did not exist.
 * Everything the assistant knew came from metadata.
 * <p>
 * This is the one function here that sends real data to the model, so it is declared
 * defaultAllowMode="ASK" in plugin.xml: the chat asks for approval on every call. The only way to stop
 * being asked is {@link AIConstants#AI_TRUST_LOCAL_CONNECTIONS}, which applies when the server is on
 * this machine - see AIDataAccessPolicy.
 * <p>
 * Read-only is enforced by {@link AIExecutionUtils#checkReadOnlyStatement}, and the row count is capped
 * twice: by the maxRows argument and by {@link #HARD_ROW_CAP}, because the reply has to fit in the
 * model context window.
 */
public class RunReadQueryFunction implements AIFunction, AIFunctionVerifier {

    private static final Log log = Log.getLog(RunReadQueryFunction.class);

    /** Ceiling the model cannot argue its way past, whatever it passes in maxRows. */
    private static final int HARD_ROW_CAP = 500;
    private static final int DEFAULT_ROW_LIMIT = 50;
    private static final int MAX_CELL_LENGTH = 200;
    /** Whole-reply budget; a wide table burns context far faster than a long one. */
    private static final int MAX_OUTPUT_LENGTH = 8000;

    @NotNull
    @Override
    public AIFunctionResult callFunction(
        @NotNull AIFunctionContext context,
        @NotNull Map<String, Object> parameters
    ) throws DBException {
        AIDatabaseContext aiDatabaseContext = context.getContext();
        if (aiDatabaseContext == null) {
            throw new DBException("No database connection");
        }
        DBRProgressMonitor monitor = context.getMonitor();

        String query = CommonUtils.toString(parameters.get(AIFunctionParams.QUERY_PARAM), null);
        if (CommonUtils.isEmptyTrimmed(query)) {
            throw new DBException("Parameter '" + AIFunctionParams.QUERY_PARAM + "' is required");
        }

        DBCExecutionContext executionContext = AIExecutionUtils.resolveExecutionContext(
            aiDatabaseContext, monitor, CommonUtils.toString(parameters.get(AIFunctionParams.DATABASE_PARAM), null));
        DBPDataSource dataSource = executionContext.getDataSource();
        AIExecutionUtils.checkReadOnlyStatement(dataSource, query);

        int maxRows = resolveMaxRows(dataSource, parameters);

        StringBuilder text = new StringBuilder();
        try (DBCSession session = executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "AI: read data")) {
            SQLQuery sqlQuery = new SQLQuery(dataSource, query);
            AbstractExecutionSource source = new AbstractExecutionSource(null, executionContext, this);
            // makeStatement is where the row limit is actually applied - depending on the
            // resultset.maxrows.sql preference it either rewrites the SQL with LIMIT/TOP/ROWNUM or
            // falls back to JDBC setMaxRows. Reusing it means no hand-rolled LIMIT injection here.
            try (DBCStatement statement = DBUtils.makeStatement(
                source, session, DBCStatementType.SCRIPT, sqlQuery, 0, maxRows))
            {
                if (!statement.executeStatement()) {
                    return new AIFunctionResult(
                        AIFunctionType.INFORMATION, "The statement returned no result set.");
                }
                try (DBCResultSet resultSet = statement.openResultSet()) {
                    if (resultSet == null) {
                        return new AIFunctionResult(
                            AIFunctionType.INFORMATION, "The statement returned no result set.");
                    }
                    appendMarkdownTable(session, resultSet, maxRows, text);
                }
            }
        } catch (DBException e) {
            throw new DBException(
                "Could not read data in " + AIExecutionUtils.describeTarget(executionContext) + ": "
                    + CommonUtils.notEmpty(e.getMessage())
                    + ". The statement runs through the connection context for that database, so a table"
                    + " in another database has to be requested with the 'database' argument.",
                e);
        }
        return new AIFunctionResult(AIFunctionType.INFORMATION, text.toString());
    }

    private int resolveMaxRows(@NotNull DBPDataSource dataSource, @NotNull Map<String, Object> parameters) {
        int configured = dataSource.getContainer().getPreferenceStore().getInt(AIConstants.AI_DATA_MAX_ROWS);
        if (configured <= 0) {
            configured = DEFAULT_ROW_LIMIT;
        }
        int requested = CommonUtils.toInt(parameters.get(AIFunctionParams.MAX_ROWS_PARAM), configured);
        if (requested <= 0) {
            requested = configured;
        }
        return Math.min(requested, HARD_ROW_CAP);
    }

    private void appendMarkdownTable(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        int maxRows,
        @NotNull StringBuilder text
    ) throws DBException {
        List<? extends DBCAttributeMetaData> attributes = resultSet.getMeta().getAttributes();
        if (attributes.isEmpty()) {
            text.append("The statement returned no columns.");
            return;
        }
        List<DBDValueHandler> handlers = new ArrayList<>(attributes.size());
        for (DBCAttributeMetaData attribute : attributes) {
            handlers.add(DBUtils.findValueHandler(session, attribute));
        }

        text.append("| ");
        for (int i = 0; i < attributes.size(); i++) {
            if (i > 0) {
                text.append(" | ");
            }
            text.append(escapeCell(CommonUtils.notEmpty(attributes.get(i).getLabel())));
        }
        text.append(" |\n|");
        text.append(" --- |".repeat(attributes.size()));
        text.append('\n');

        int rowCount = 0;
        boolean truncated = false;
        while (rowCount < maxRows && resultSet.nextRow()) {
            if (text.length() > MAX_OUTPUT_LENGTH) {
                truncated = true;
                break;
            }
            text.append("| ");
            for (int i = 0; i < attributes.size(); i++) {
                if (i > 0) {
                    text.append(" | ");
                }
                text.append(escapeCell(readCell(session, resultSet, attributes.get(i), handlers.get(i), i)));
            }
            text.append(" |\n");
            rowCount++;
        }
        if (!truncated && rowCount == maxRows && resultSet.nextRow()) {
            truncated = true;
        }
        text.append('\n').append(rowCount).append(" row(s) returned");
        if (truncated) {
            // Said explicitly so the model does not present a slice as the whole table.
            text.append(" - more rows exist, this is a truncated preview (limit ").append(maxRows).append(')');
        }
        text.append('.');
    }

    @NotNull
    private String readCell(
        @NotNull DBCSession session,
        @NotNull DBCResultSet resultSet,
        @NotNull DBCAttributeMetaData attribute,
        @NotNull DBDValueHandler handler,
        int index
    ) {
        try {
            Object value = handler.fetchValueObject(session, resultSet, attribute, index);
            return CommonUtils.notEmpty(handler.getValueDisplayString(attribute, value, DBDDisplayFormat.UI));
        } catch (Exception e) {
            // One unreadable value must not lose the rest of the table.
            log.debug("Cannot read value of '" + attribute.getLabel() + "'", e);
            return "<unreadable>";
        }
    }

    @NotNull
    private String escapeCell(@NotNull String value) {
        String oneLine = value.replace('\n', ' ').replace('\r', ' ').replace("|", "\\|").trim();
        return oneLine.length() <= MAX_CELL_LENGTH ? oneLine : oneLine.substring(0, MAX_CELL_LENGTH) + "...";
    }

    @NotNull
    @Override
    public FunctionState getFunctionState(
        @NotNull AIFunctionContext context,
        @NotNull AIFunctionDescriptor function
    ) {
        AIDatabaseContext dbContext = context.getContext();
        return dbContext == null || dbContext.getExecutionContext() == null
            ? FunctionState.NOT_APPLICABLE
            : FunctionState.APPLICABLE;
    }
}
