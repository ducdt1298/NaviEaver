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
package org.jkiss.dbeaver.model.ai.prompt;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.ai.engine.AIDatabaseContext;
import org.jkiss.dbeaver.model.ai.impl.AIPromptUtils;

/**
 * NaviEaver: prompt for "Explain with AI" in the execution plan viewer - the NaviEaver equivalent of
 * DBeaver PRO's Explain SQL Execution Plan.
 * <p>
 * The caller supplies the query and the server's own plan output, so the rules here are about
 * reading a plan rather than writing SQL.
 */
public class AIPromptExplainPlan extends AIPromptAbstract {

    /** Must match the {@code id} of the {@code prompt} contribution in plugin.xml. */
    public static final String GENERATOR_ID = "explainPlan";

    @NotNull
    @Override
    public String generatorId() {
        return GENERATOR_ID;
    }

    @Override
    protected void initializePrompt(@Nullable AIDatabaseContext context) {
        addInstructions(AIPromptUtils.createGeneralRulesInstructions());
        addInstructions(
            "You are given a SQL statement and the execution plan the database produced for it.",
            "Walk the expensive parts of the plan and explain in plain language what the database is "
                + "doing there.",
            "Name the specific operations that cost the most - sequential scans, nested loops over "
                + "large inputs, sorts that spill, mis-estimated row counts - and say why each is "
                + "expensive here.",
            "Only then suggest changes, and tie every suggestion to something visible in the plan.",
            "If the plan shows nothing worth worrying about, say so rather than inventing advice.",
            "Row counts in a plan are estimates unless the plan says otherwise; do not treat them as "
                + "measured facts."
        );
        if (context != null && context.getDataSource() != null) {
            addContexts(AIPromptUtils.describeDataSourceInfo(context.getDataSource()));
        }
        addOutputFormats(AIPromptUtils.SQL_OUTPUT_FORMATS);
    }
}
