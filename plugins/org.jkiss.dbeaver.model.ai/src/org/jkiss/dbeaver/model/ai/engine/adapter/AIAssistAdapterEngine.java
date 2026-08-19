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
import org.jkiss.dbeaver.model.ai.engine.openai.OpenAIEngine;

/**
 * NaviEaver: talks to <a href="https://github.com/ducdt1298/ai-assist-adapter">ai-assist-adapter</a>,
 * a companion desktop app that exposes several AI providers
 * as an OpenAI-compatible server on localhost.
 * <p>
 * Wire-compatible with OpenAI, so the whole implementation is inherited; this exists as its own
 * engine purely so it shows up as a separate entry in the engine list with its own defaults,
 * instead of the OpenAI engine being quietly repointed at localhost. Picking "OpenAI" in this
 * fork now means what it says.
 *
 * @see AIAssistAdapterProperties for the three defaults that differ
 */
public class AIAssistAdapterEngine extends OpenAIEngine<AIAssistAdapterProperties> {

    /**
     * Must match the {@code id} of the {@code completionEngine} contribution in plugin.xml.
     * <p>
     * Also the engine {@code AISettings} falls back to, which is how this fork's default is set.
     * The {@code default="true"} attribute in plugin.xml looks like it would do that, but
     * {@code AIEngineDescriptor.isDefault()} is read nowhere - the fallback is hard-coded.
     */
    public static final String ENGINE_ID = "ai-assist-adapter";

    public AIAssistAdapterEngine(@NotNull AIAssistAdapterProperties properties) {
        super(properties);
    }
}
