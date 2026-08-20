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
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.ai.AIFunction;
import org.jkiss.dbeaver.model.ai.AIFunctionContext;
import org.jkiss.dbeaver.model.ai.AIFunctionDescriptor;
import org.jkiss.dbeaver.model.ai.AIFunctionResult;
import org.jkiss.dbeaver.model.ai.AIFunctionType;
import org.jkiss.dbeaver.model.ai.AIFunctionVerifier;
import org.jkiss.dbeaver.model.ai.engine.AIDatabaseContext;
import org.jkiss.dbeaver.model.ai.utils.AIUtils;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionContextDefaults;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSCatalog;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * NaviEaver: lists the databases on the connection.
 * <p>
 * There was no way to discover them. listSchemaNames accepts a catalogName, and the fork functions that
 * run SQL accept a database argument, but nothing ever told the model which databases exist - the system
 * prompt names only the default one. That was survivable while the metadata scope was CURRENT_DATABASE,
 * because anything outside the current database was refused anyway; once the default scope became
 * CURRENT_DATASOURCE the assistant could reach the other databases but still could not name them.
 * <p>
 * The reply marks the current one, since that is the database every unqualified statement runs in.
 */
public class ListDatabaseNamesFunction implements AIFunction, AIFunctionVerifier {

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
        DBPDataSource dataSource = executionContext.getDataSource();
        if (!(dataSource instanceof DBSObjectContainer rootContainer)) {
            throw new DBException("Databases are not supported by driver");
        }
        DBRProgressMonitor monitor = context.getMonitor();

        DBCExecutionContextDefaults<?, ?> defaults = executionContext.getContextDefaults();
        DBSObject currentCatalog = defaults == null ? null : defaults.getDefaultCatalog();

        List<String> names = new ArrayList<>();
        int outOfScope = 0;
        for (DBSObject child : CommonUtils.safeCollection(rootContainer.getChildren(monitor))) {
            if (!(child instanceof DBSCatalog catalog)) {
                continue;
            }
            if (!AIUtils.isCatalogInScope(aiDatabaseContext, executionContext, catalog)) {
                // Counted rather than skipped silently: "hidden by the scope" and "not supported by the
                // server" are different answers, and reporting the second for the first sent the model off
                // explaining a limitation that did not exist.
                outOfScope++;
                continue;
            }
            names.add(catalog == currentCatalog ? catalog.getName() + " (current)" : catalog.getName());
        }

        if (names.isEmpty()) {
            if (outOfScope > 0) {
                return new AIFunctionResult(
                    AIFunctionType.INFORMATION,
                    "This connection has " + outOfScope + " database(s), but the current metadata scope ("
                        + aiDatabaseContext.getScope()
                        + ") hides all of them. Tell the user to widen the scope in the chat's scope selector.");
            }
            return new AIFunctionResult(
                AIFunctionType.INFORMATION,
                "This connection does not expose separate databases.");
        }
        return new AIFunctionResult(AIFunctionType.INFORMATION, String.join(",", names));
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
        DBCExecutionContextDefaults<?, ?> defaults = executionContext.getContextDefaults();
        boolean supportsCatalogs = defaults != null
            && (defaults.getDefaultCatalog() != null || defaults.supportsCatalogChange());
        return supportsCatalogs ? FunctionState.APPLICABLE : FunctionState.NOT_APPLICABLE;
    }
}
