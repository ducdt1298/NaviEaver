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
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.ai.engine.AIDatabaseContext;
import org.jkiss.dbeaver.model.ai.utils.AIUtils;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.exec.DBCExecutionContextDefaults;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.sql.SQLDialect;
import org.jkiss.dbeaver.model.sql.SQLUtils;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSCatalog;
import org.jkiss.utils.CommonUtils;

import java.util.Locale;
import java.util.Set;

/**
 * NaviEaver: shared plumbing for the AI functions that run SQL rather than read metadata.
 */
public final class AIExecutionUtils {

    /**
     * Statement shapes that cannot change data. The assistant decides on its own initiative to call
     * these functions, so an UPDATE or DROP must not reach a driver we have not audited - even when
     * the call itself is only meant to explain or preview.
     */
    private static final Set<String> READ_ONLY_KEYWORDS = Set.of("SELECT", "WITH", "VALUES", "TABLE");

    private AIExecutionUtils() {
    }

    /**
     * Rejects anything that is not read-shaped, with a message the model can act on.
     */
    public static void checkReadOnlyStatement(@NotNull DBPDataSource dataSource, @NotNull String query)
        throws DBException
    {
        SQLDialect dialect = SQLUtils.getDialectFromDataSource(dataSource);
        String firstKeyword = CommonUtils.toString(SQLUtils.getFirstKeyword(dialect, query))
            .toUpperCase(Locale.ROOT);
        if (!READ_ONLY_KEYWORDS.contains(firstKeyword)) {
            throw new DBException(
                "Only read-only statements are allowed here (" + String.join(", ", READ_ONLY_KEYWORDS)
                    + "), got '" + firstKeyword + "'. Rewrite it as a SELECT.");
        }
    }

    /**
     * The execution context to run a statement in.
     * <p>
     * {@link AIDatabaseContext} carries a single context, resolved per request from whatever editor is
     * active. On a server where one connection reaches many databases - PostgreSQL above all - that
     * context is bound to ONE of them, so a statement naming a table in another database fails with
     * "relation does not exist" no matter how wide the metadata scope is. Widening the scope fixes
     * what the assistant can *see*; this fixes what it can *run*.
     *
     * @param databaseName catalog/database to run in, or null/blank to use the request's own context
     */
    @NotNull
    public static DBCExecutionContext resolveExecutionContext(
        @NotNull AIDatabaseContext aiContext,
        @NotNull DBRProgressMonitor monitor,
        @Nullable String databaseName
    ) throws DBException {
        DBCExecutionContext requestContext = aiContext.getExecutionContext();
        if (CommonUtils.isEmptyTrimmed(databaseName)) {
            return requestContext;
        }
        DBPDataSource dataSource = requestContext.getDataSource();
        if (!(dataSource instanceof DBSObjectContainer rootContainer)) {
            throw new DBException("Driver does not expose databases as containers");
        }
        DBSCatalog catalog = findCatalog(monitor, rootContainer, databaseName.trim());
        if (catalog == null) {
            throw new DBException("Database '" + databaseName + "' not found on this connection");
        }
        if (!AIUtils.isObjectInScope(aiContext, requestContext, catalog)) {
            throw new DBException(
                "Container '" + catalog.getName() + "' is not in scope. Access restricted.");
        }
        // Not getDefaultContext: a PostgreDatabase is a DBSInstanceLazy, so its context is null until
        // something connects it, and this is usually the first thing to touch that database.
        DBCExecutionContext context = DBUtils.getOrOpenDefaultContext(catalog, false);
        if (context == null) {
            throw new DBException("Could not open a connection to database '" + catalog.getName() + "'");
        }
        return context;
    }

    @Nullable
    private static DBSCatalog findCatalog(
        @NotNull DBRProgressMonitor monitor,
        @NotNull DBSObjectContainer rootContainer,
        @NotNull String databaseName
    ) throws DBException {
        for (DBSObject child : CommonUtils.safeCollection(rootContainer.getChildren(monitor))) {
            if (child instanceof DBSCatalog catalog && databaseName.equalsIgnoreCase(catalog.getName())) {
                return catalog;
            }
        }
        return null;
    }

    /**
     * Names the database/schema a statement was run in, so a failure can be acted on rather than
     * guessed at.
     */
    @NotNull
    public static String describeTarget(@NotNull DBCExecutionContext executionContext) {
        DBCExecutionContextDefaults<?, ?> defaults = executionContext.getContextDefaults();
        String connectionName = executionContext.getDataSource().getContainer().getName();
        if (defaults == null) {
            return "connection '" + connectionName + "'";
        }
        StringBuilder target = new StringBuilder();
        DBSObject catalog = defaults.getDefaultCatalog();
        if (catalog != null) {
            target.append("database '").append(catalog.getName()).append('\'');
        }
        DBSObject schema = defaults.getDefaultSchema();
        if (schema != null) {
            if (!target.isEmpty()) {
                target.append(", ");
            }
            target.append("schema '").append(schema.getName()).append('\'');
        }
        return target.isEmpty() ? "connection '" + connectionName + "'" : target.toString();
    }
}
