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
import org.jkiss.dbeaver.model.DBPEvaluationContext;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.ai.AIFunction;
import org.jkiss.dbeaver.model.ai.AIFunctionContext;
import org.jkiss.dbeaver.model.ai.AIFunctionDescriptor;
import org.jkiss.dbeaver.model.ai.AIFunctionResult;
import org.jkiss.dbeaver.model.ai.AIFunctionType;
import org.jkiss.dbeaver.model.ai.AIFunctionVerifier;
import org.jkiss.dbeaver.model.ai.engine.AIDatabaseContext;
import org.jkiss.dbeaver.model.ai.utils.AIUtils;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSProcedure;
import org.jkiss.dbeaver.model.struct.rdb.DBSProcedureContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSProcedureType;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NaviEaver: lists stored procedures, functions and their kin.
 * <p>
 * listTableNames collects only {@code DBSEntity} children and groups them by entity type, which covers
 * tables, views and materialized views. Routines are {@code DBSProcedure}, not entities, so they were
 * invisible to the assistant - on a schema that keeps business logic in functions, half the database
 * simply did not exist as far as the model was concerned.
 * <p>
 * Worth noting the capability was already half-present: {@code AIUtils.isEligible} and
 * {@code AIUtils.getObjectDDL} both handle procedures and triggers, so "Describe with AI" on a procedure
 * worked. What was missing was any tool the model could call for itself.
 */
public class ListRoutineNamesFunction implements AIFunction, AIFunctionVerifier {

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
        DBCExecutionContext executionContext = aiDatabaseContext.getExecutionContext();
        DBRProgressMonitor monitor = context.getMonitor();

        List<DBSObjectContainer> containers =
            AIContainerUtils.resolveTargetContainers(executionContext, monitor, parameters);

        Map<String, List<String>> byType = new LinkedHashMap<>();
        boolean anyContainerSupportsRoutines = false;
        for (DBSObjectContainer container : containers) {
            if (!(container instanceof DBSProcedureContainer procedureContainer)) {
                continue;
            }
            anyContainerSupportsRoutines = true;
            if (!AIUtils.isObjectInScope(aiDatabaseContext, executionContext, container)) {
                throw new DBException(
                    "Container '" + container.getName() + "' is not in scope. Access restricted.");
            }
            for (DBSProcedure procedure : CommonUtils.safeCollection(procedureContainer.getProcedures(monitor))) {
                if (!AIUtils.isObjectInScope(aiDatabaseContext, executionContext, procedure)) {
                    continue;
                }
                DBSProcedureType type = procedure.getProcedureType();
                String typeName = type == null ? "ROUTINE" : type.name();
                byType.computeIfAbsent(typeName, t -> new ArrayList<>())
                    .add(DBUtils.getObjectFullName(procedure, DBPEvaluationContext.DML));
            }
        }

        if (!anyContainerSupportsRoutines) {
            return new AIFunctionResult(
                AIFunctionType.INFORMATION, "This database does not expose stored routines.");
        }
        if (byType.isEmpty()) {
            return new AIFunctionResult(
                AIFunctionType.INFORMATION, "There are no stored routines in the requested schemas.");
        }

        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, List<String>> entry : byType.entrySet()) {
            result.append(entry.getKey()).append(" names:")
                .append(String.join(",", entry.getValue()))
                .append('\n');
        }
        return new AIFunctionResult(AIFunctionType.INFORMATION, result.toString());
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
