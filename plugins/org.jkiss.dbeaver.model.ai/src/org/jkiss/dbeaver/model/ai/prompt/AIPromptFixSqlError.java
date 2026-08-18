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
 * NaviEaver: prompt for "Fix with AI" on a failed query - the NaviEaver equivalent of DBeaver PRO's
 * Fix SQL Errors.
 * <p>
 * The failing statement and the driver's error message are supplied by the caller as the user
 * message; this only sets the rules for what to do with them.
 */
public class AIPromptFixSqlError extends AIPromptAbstract {

    /** Must match the {@code id} of the {@code prompt} contribution in plugin.xml. */
    public static final String GENERATOR_ID = "fixError";

    @NotNull
    @Override
    public String generatorId() {
        return GENERATOR_ID;
    }

    @Override
    protected void initializePrompt(@Nullable AIDatabaseContext context) {
        addInstructions(AIPromptUtils.createGeneralRulesInstructions());
        addInstructions(
            "The user ran a SQL statement that failed. You are given the statement and the error "
                + "reported by the database driver.",
            "Explain the cause in one or two sentences, then give the corrected statement.",
            "Diagnose the error that was actually reported - do not rewrite the statement for style "
                + "or performance reasons.",
            "If the error is caused by an object that does not exist, use the schema tools to check "
                + "the real names before guessing at a correction.",
            "If the statement cannot be repaired from the information given, say what else you would "
                + "need instead of inventing a fix."
        );
        if (context != null && context.getDataSource() != null) {
            addContexts(AIPromptUtils.describeDataSourceInfo(context.getDataSource()));
        }
        addOutputFormats(AIPromptUtils.SQL_OUTPUT_FORMATS);
    }
}
