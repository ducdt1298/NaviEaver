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
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSEntity;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSSchema;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * NaviEaver: turns the catalogName / schemaNames arguments the model passes into real containers.
 * <p>
 * ListTableNamesFunction does this inline. Rather than copy those twenty lines into each new listing
 * function, they live here - including the part that matters most: when the driver has no catalogs or
 * no schemas, the corresponding argument is discarded rather than trusted, because a model will happily
 * invent one.
 */
public final class AIContainerUtils {

    private AIContainerUtils() {
    }

    /**
     * Resolves the containers to list objects from. Never empty: with no usable arguments it falls back
     * to the datasource itself, which is what a schema-less driver needs.
     */
    @NotNull
    public static List<DBSObjectContainer> resolveTargetContainers(
        @NotNull DBCExecutionContext executionContext,
        @NotNull DBRProgressMonitor monitor,
        @NotNull Map<String, Object> parameters
    ) throws DBException {
        DBPDataSource dataSource = executionContext.getDataSource();
        if (!(dataSource instanceof DBSObjectContainer rootContainer)) {
            throw new DBException("Driver does not expose object containers");
        }

        String catalogName = CommonUtils.toString(parameters.get(AIFunctionParams.CATALOG_PARAM), null);
        String schemaNamesParam = CommonUtils.toString(parameters.get(AIFunctionParams.SCHEMAS_PARAM), null);

        Class<? extends DBSObject> childType = rootContainer.getPrimaryChildType(monitor);
        if (DBSEntity.class.isAssignableFrom(childType)) {
            // Flat database: neither argument means anything here, and a model may hallucinate both.
            catalogName = null;
            schemaNamesParam = null;
        } else if (DBSSchema.class.isAssignableFrom(childType)) {
            catalogName = null;
        }

        String[] schemaNames = CommonUtils.isEmpty(schemaNamesParam)
            ? new String[]{""}
            : schemaNamesParam.split(",");

        List<DBSObjectContainer> containers = new ArrayList<>(schemaNames.length);
        for (String schemaName : schemaNames) {
            DBSObject container = DBUtils.getObjectByPath(
                monitor, executionContext, rootContainer, catalogName, schemaName.trim(), null);
            if (container == null) {
                container = rootContainer;
            }
            if (container instanceof DBSObjectContainer targetContainer && !containers.contains(targetContainer)) {
                containers.add(targetContainer);
            }
        }
        if (containers.isEmpty()) {
            containers.add(rootContainer);
        }
        return containers;
    }
}
