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
import org.jkiss.dbeaver.model.ai.AIFunction;
import org.jkiss.dbeaver.model.ai.AIFunctionContext;
import org.jkiss.dbeaver.model.ai.AIFunctionDescriptor;
import org.jkiss.dbeaver.model.ai.AIFunctionResult;
import org.jkiss.dbeaver.model.ai.AIFunctionType;
import org.jkiss.dbeaver.model.ai.AIFunctionVerifier;
import org.jkiss.dbeaver.model.ai.engine.AIDatabaseContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionPurpose;
import org.jkiss.dbeaver.model.exec.DBCSession;
import org.jkiss.dbeaver.model.exec.plan.DBCPlan;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanNode;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanStyle;
import org.jkiss.dbeaver.model.exec.plan.DBCQueryPlanner;
import org.jkiss.dbeaver.model.exec.plan.DBCQueryPlannerConfiguration;
import org.jkiss.dbeaver.model.ai.utils.AIUtils;
import org.jkiss.dbeaver.model.preferences.DBPPropertyDescriptor;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.runtime.properties.PropertyCollector;
import org.jkiss.utils.CommonUtils;

import java.util.Collection;
import java.util.Map;

/**
 * NaviEaver: gives the assistant the query execution plan.
 * <p>
 * Without this the model can read the whole schema - it has listSchemaNames, listTableNames and
 * getTableDetails, and getTableDetails already returns indexes and constraints on request - but it
 * cannot see what the server actually does with a statement. So it could describe a table and never
 * answer "why is this slow", which is the question people bring to a database assistant.
 * <p>
 * Two safety rules, both deliberate:
 * <ul>
 * <li>The planner is handed an <b>empty</b> {@link DBCQueryPlannerConfiguration}. Postgres exposes
 *     ANALYZE as a plan parameter ({@code PostgreQueryPlaner.PARAM_ANALYSE}), and EXPLAIN ANALYZE
 *     <i>executes</i> the statement. Passing no parameters keeps this to a plain EXPLAIN.</li>
 * <li>Only read-shaped statements are accepted. That is belt-and-braces on top of the first rule:
 *     the model calls this on its own initiative, so an UPDATE or DROP must not reach a planner
 *     whose behaviour on this server we have not audited.</li>
 * </ul>
 * Note on scope: the other functions gate each container through {@link org.jkiss.dbeaver.model.ai.utils.AIUtils},
 * which works because they enumerate metadata. Here the SQL text comes from the model, so the same
 * check is applied to the connection's own default container only - the statement itself is not
 * parsed for out-of-scope references.
 */
public class ExplainQueryPlanFunction implements AIFunction, AIFunctionVerifier {

    private static final Log log = Log.getLog(ExplainQueryPlanFunction.class);

    /** A plan is a tree and some servers produce a deep one; the reply still has to fit the context window. */
    private static final int MAX_NODES = 150;
    private static final int MAX_PROPERTIES_PER_NODE = 8;
    private static final int MAX_VALUE_LENGTH = 120;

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

        // A plan has to be produced in the database the statement names, not in whichever one the
        // active editor happens to sit on - see AIExecutionUtils.resolveExecutionContext.
        DBCExecutionContext executionContext = AIExecutionUtils.resolveExecutionContext(
            aiDatabaseContext, monitor, CommonUtils.toString(parameters.get(AIFunctionParams.DATABASE_PARAM), null));
        DBPDataSource dataSource = executionContext.getDataSource();
        AIExecutionUtils.checkReadOnlyStatement(dataSource, query);

        DBCQueryPlanner planner = DBUtils.getAdapter(DBCQueryPlanner.class, dataSource);
        if (planner == null) {
            throw new DBException("Execution plans are not supported by " + dataSource.getContainer().getDriver().getFullName());
        }

        DBCPlanStyle planStyle = planner.getPlanStyle();
        if (planStyle != DBCPlanStyle.PLAN) {
            // QUERY style servers do not return a plan - they return a statement the user has to run
            // themselves. Hand that back rather than executing something on the model's behalf.
            return new AIFunctionResult(
                AIFunctionType.INFORMATION,
                "This server reports execution plans as a separate statement to run (" + planStyle
                    + " style), so no plan tree is available here.");
        }

        DBSObject defaultContainer = DBUtils.getSelectedObject(executionContext);
        if (defaultContainer != null
            && !AIUtils.isObjectInScope(aiDatabaseContext, executionContext, defaultContainer)
        ) {
            throw new DBException(
                "Container '" + defaultContainer.getName() + "' is not in scope. Access restricted.");
        }

        DBCPlan plan;
        try (DBCSession session = executionContext.openSession(monitor, DBCExecutionPurpose.UTIL, "AI: explain plan")) {
            // Empty configuration on purpose - see the class comment about ANALYZE.
            plan = planner.planQueryExecution(session, query, new DBCQueryPlannerConfiguration());
        } catch (Exception e) {
            // Say WHERE the statement was explained. The chat is pinned to one execution context, and
            // on a server like PostgreSQL that context is one database - so a statement naming a table
            // in another database fails here with nothing but "relation does not exist", and the model
            // has no way to work out that the fix is to switch the active database.
            throw new DBException(
                "Could not explain the statement in " + AIExecutionUtils.describeTarget(executionContext) + ": "
                    + CommonUtils.notEmpty(e.getMessage())
                    + ". The plan is produced through the connection's current context, so a table that"
                    + " lives in another database cannot be reached from here - ask the user to make that"
                    + " database active, then try again.",
                e);
        }

        StringBuilder text = new StringBuilder();
        int[] nodeCount = {0};
        appendNodes(plan.getPlanNodes(Map.of()), 0, text, nodeCount, monitor);
        if (text.isEmpty()) {
            return new AIFunctionResult(
                AIFunctionType.INFORMATION,
                "The server returned an empty execution plan for this statement.");
        }
        if (nodeCount[0] >= MAX_NODES) {
            text.append("... plan truncated at ").append(MAX_NODES).append(" nodes.\n");
        }
        return new AIFunctionResult(AIFunctionType.INFORMATION, text.toString());
    }

    private void appendNodes(
        @NotNull Collection<? extends DBCPlanNode> nodes,
        int depth,
        @NotNull StringBuilder text,
        @NotNull int[] nodeCount,
        @NotNull DBRProgressMonitor monitor
    ) {
        for (DBCPlanNode node : nodes) {
            if (nodeCount[0] >= MAX_NODES) {
                return;
            }
            nodeCount[0]++;

            String indent = "  ".repeat(depth);
            String name = CommonUtils.toString(node.getNodeName(), null);
            String type = CommonUtils.toString(node.getNodeType(), null);
            text.append(indent).append("- ").append(CommonUtils.isEmpty(name) ? CommonUtils.notEmpty(type) : name);
            if (!CommonUtils.isEmpty(type) && !CommonUtils.equalObjects(type, name)) {
                text.append(" [").append(type).append(']');
            }
            text.append('\n');

            String condition = CommonUtils.toString(node.getNodeCondition(), null);
            if (!CommonUtils.isEmpty(condition)) {
                text.append(indent).append("    condition: ").append(truncate(condition)).append('\n');
            }
            String description = CommonUtils.toString(node.getNodeDescription(), null);
            if (!CommonUtils.isEmpty(description) && !CommonUtils.equalObjects(description, condition)) {
                text.append(indent).append("    description: ").append(truncate(description)).append('\n');
            }
            appendNodeProperties(node, indent, text, monitor);

            appendNodes(node.getNested(), depth + 1, text, nodeCount, monitor);
        }
    }

    /**
     * Cost and row estimates are not on the {@link DBCPlanNode} interface - each driver exposes them
     * as annotated properties, which is how the plan tree in the SQL editor fills its columns. Read
     * them the same way so the numbers reach the model instead of only the node names.
     */
    private void appendNodeProperties(
        @NotNull DBCPlanNode node,
        @NotNull String indent,
        @NotNull StringBuilder text,
        @NotNull DBRProgressMonitor monitor
    ) {
        try {
            PropertyCollector collector = new PropertyCollector(node, false);
            collector.collectProperties();
            int shown = 0;
            for (DBPPropertyDescriptor property : collector.getProperties()) {
                if (shown >= MAX_PROPERTIES_PER_NODE) {
                    break;
                }
                Object value = collector.getPropertyValue(monitor, property.getId());
                if (value == null || CommonUtils.isEmptyTrimmed(CommonUtils.toString(value))) {
                    continue;
                }
                text.append(indent).append("    ").append(property.getDisplayName()).append(": ")
                    .append(truncate(CommonUtils.toString(value))).append('\n');
                shown++;
            }
        } catch (Exception e) {
            // A driver's property getter can fail on a partially populated node; the plan shape is
            // still worth returning without it.
            log.debug("Cannot read plan node properties", e);
        }
    }

    @NotNull
    private static String truncate(@NotNull String value) {
        String oneLine = value.replace('\n', ' ').replace('\r', ' ').trim();
        return oneLine.length() <= MAX_VALUE_LENGTH ? oneLine : oneLine.substring(0, MAX_VALUE_LENGTH) + "...";
    }

    @NotNull
    @Override
    public FunctionState getFunctionState(
        @NotNull AIFunctionContext context,
        @NotNull AIFunctionDescriptor function
    ) {
        AIDatabaseContext dbContext = context.getContext();
        DBCExecutionContext executionContext = dbContext == null ? null : dbContext.getExecutionContext();
        if (executionContext == null) {
            return FunctionState.NOT_APPLICABLE;
        }
        DBCQueryPlanner planner = DBUtils.getAdapter(DBCQueryPlanner.class, executionContext.getDataSource());
        if (planner == null || planner.getPlanStyle() != DBCPlanStyle.PLAN) {
            return FunctionState.NOT_APPLICABLE;
        }
        return FunctionState.APPLICABLE;
    }
}
