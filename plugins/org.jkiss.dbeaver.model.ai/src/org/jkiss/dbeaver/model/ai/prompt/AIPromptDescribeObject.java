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
 * NaviEaver: prompt for "Describe with AI" on a navigator object - the NaviEaver equivalent of
 * DBeaver PRO's Describe Objects with AI.
 * <p>
 * The answer is meant to be stored as the object's description, so it asks for prose rather than
 * SQL and deliberately does not add {@code SQL_OUTPUT_FORMATS}.
 */
public class AIPromptDescribeObject extends AIPromptAbstract {

    /** Must match the {@code id} of the {@code prompt} contribution in plugin.xml. */
    public static final String GENERATOR_ID = "describeObject";

    @NotNull
    @Override
    public String generatorId() {
        return GENERATOR_ID;
    }

    @Override
    protected void initializePrompt(@Nullable AIDatabaseContext context) {
        addInstructions(AIPromptUtils.createGeneralRulesInstructions());
        addInstructions(
            "Describe what the given database object is for, in plain prose aimed at someone who has "
                + "to work with it.",
            "Use the schema tools to read the real columns, types, keys and relationships before "
                + "describing anything.",
            "Say what the object holds and how it relates to its neighbours; mention notable columns "
                + "only where they are not self-explanatory.",
            "State plainly when the purpose cannot be inferred from the structure - a guess presented "
                + "as fact is worse than an admission.",
            "Do not restate the column list; the user can already see it."
        );
        if (context != null && context.getDataSource() != null) {
            addContexts(AIPromptUtils.describeDataSourceInfo(context.getDataSource()));
        }
        addOutputFormats(
            "A few sentences of prose. No headings, no bullet lists, no SQL.",
            "Aim for something short enough to sit in a description field."
        );
    }
}
