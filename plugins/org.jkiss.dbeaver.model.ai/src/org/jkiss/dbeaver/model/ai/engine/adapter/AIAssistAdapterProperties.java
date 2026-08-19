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
package org.jkiss.dbeaver.model.ai.engine.adapter;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.ai.AIConstants;
import org.jkiss.dbeaver.model.ai.engine.openai.OpenAIClientResponses;
import org.jkiss.dbeaver.model.ai.engine.openai.OpenAIProperties;
import org.jkiss.utils.CommonUtils;

/**
 * NaviEaver: settings for the AI Assist Adapter engine.
 * <p>
 * The adapter speaks the OpenAI protocol, so everything is inherited from
 * {@link OpenAIProperties}; only the three defaults that would otherwise make the engine
 * unusable out of the box are replaced. They are defaults, not constants - each one still
 * yields to whatever the user types in the configuration page.
 */
public class AIAssistAdapterProperties extends OpenAIProperties {

    /** Where the adapter listens by default. */
    public static final String DEFAULT_BASE_URL = "http://localhost:4924/v1/";

    /**
     * Sent as {@code Authorization: Bearer ...} and ignored by the adapter, which does not
     * authenticate. A value is still required: {@code OpenAIEngine.createClient()} throws on an
     * empty token, and {@code isValidConfiguration()} would report the engine as unconfigured.
     */
    private static final String PLACEHOLDER_TOKEN = "navieaver-local-adapter";

    @NotNull
    @Override
    public String getBaseUrl() {
        String configured = super.getBaseUrl();
        // The parent falls back to OpenAI's own endpoint when nothing is set; for this engine
        // that fallback is the wrong one.
        if (CommonUtils.isEmpty(configured) || configured.equals(OpenAIClientResponses.OPENAI_ENDPOINT)) {
            return DEFAULT_BASE_URL;
        }
        return configured;
    }

    @Nullable
    @Override
    public String getToken() {
        String token = super.getToken();
        return CommonUtils.isEmpty(token) ? PLACEHOLDER_TOKEN : token;
    }

    /**
     * The adapter advertises whatever its active provider is called, and those names are never in
     * OpenAI's known-model table - so the parent returns null here and
     * {@code OpenAIEngine.getContextWindowSize()} throws outright, leaving the engine unusable
     * until the user guesses a number.
     */
    @Nullable
    @Override
    public Integer getContextWindowSize() {
        Integer size = super.getContextWindowSize();
        return size != null ? size : AIConstants.DEFAULT_CONTEXT_WINDOW_SIZE;
    }
}
