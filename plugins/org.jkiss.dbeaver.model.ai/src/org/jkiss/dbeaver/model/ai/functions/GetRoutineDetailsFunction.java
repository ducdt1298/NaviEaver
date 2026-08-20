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
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * NaviEaver: returns the source of stored routines.
 * <p>
 * Names alone do not answer a question about behaviour, and getTableDetails cannot help here - it
 * resolves through {@code AIUtils.findTableInContext}, which looks for a data container. The source
 * itself comes from {@code AIUtils.getObjectDDL}, which already knew how to read procedures and
 * triggers; only the tool was missing.
 * <p>
 * Routines are matched by iterating the container rather than through
 * {@code DBSProcedureContainer.getProcedure(monitor, uniqueName)}, for two reasons: the meaning of
 * "unique name" varies by driver, and PostgreSQL allows overloads, so one name can legitimately be
 * several routines - all of which the caller wants to see.
 */
public class GetRoutineDetailsFunction implements AIFunction, AIFunctionVerifier {

    /** A single routine body can be long; several of them can swamp the context window. */
    private static final int MAX_OUTPUT_LENGTH = 12000;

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

        String routineNamesParam = CommonUtils.toString(parameters.get(AIFunctionParams.ROUTINE_NAMES_PARAM), null);
        if (CommonUtils.isEmptyTrimmed(routineNamesParam)) {
            throw new DBException("Parameter '" + AIFunctionParams.ROUTINE_NAMES_PARAM + "' is required");
        }
        List<String> wanted = new ArrayList<>();
        for (String name : routineNamesParam.split(",")) {
            String simpleName = name.trim();
            // Accept qualified names too - keep only the last part, the containers come from the
            // catalogName / schemaNames arguments.
            int dot = simpleName.lastIndexOf('.');
            if (dot >= 0 && dot < simpleName.length() - 1) {
                simpleName = simpleName.substring(dot + 1);
            }
            if (!simpleName.isEmpty()) {
                wanted.add(simpleName.toLowerCase(Locale.ROOT));
            }
        }
        if (wanted.isEmpty()) {
            throw new DBException("No routine name could be read from '" + routineNamesParam + "'");
        }

        List<DBSObjectContainer> containers =
            AIContainerUtils.resolveTargetContainers(executionContext, monitor, parameters);

        StringBuilder result = new StringBuilder();
        List<String> found = new ArrayList<>();
        boolean truncated = false;

        for (DBSObjectContainer container : containers) {
            if (!(container instanceof DBSProcedureContainer procedureContainer)) {
                continue;
            }
            for (DBSProcedure procedure : CommonUtils.safeCollection(procedureContainer.getProcedures(monitor))) {
                if (!wanted.contains(CommonUtils.notEmpty(procedure.getName()).toLowerCase(Locale.ROOT))) {
                    continue;
                }
                if (!AIUtils.isObjectInScope(aiDatabaseContext, executionContext, procedure)) {
                    result.append("-- ").append(procedure.getName()).append(": Access was restricted\n\n");
                    continue;
                }
                if (result.length() > MAX_OUTPUT_LENGTH) {
                    truncated = true;
                    break;
                }
                found.add(procedure.getName());
                String ddl = AIUtils.getObjectDDL(procedure, monitor);
                result.append("-- ")
                    .append(DBUtils.getObjectFullName(procedure, DBPEvaluationContext.DML))
                    .append('\n');
                result.append(CommonUtils.isEmptyTrimmed(ddl)
                    ? "-- source is not available for this routine\n"
                    : ddl.strip() + '\n');
                result.append('\n');
            }
            if (truncated) {
                break;
            }
        }

        if (found.isEmpty() && result.isEmpty()) {
            return new AIFunctionResult(
                AIFunctionType.INFORMATION,
                "No routine named " + routineNamesParam + " was found in the requested schemas."
                    + " Call listRoutineNames to see what exists.");
        }
        if (truncated) {
            result.append("-- output truncated, ask for fewer routines at a time\n");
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
