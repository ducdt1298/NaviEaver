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
package org.jkiss.dbeaver.ui.ai.actions;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBPObjectWithDescription;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseNode;
import org.jkiss.dbeaver.model.navigator.DBNNode;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.ui.navigator.NavigatorUtils;
import org.jkiss.utils.CommonUtils;

/**
 * NaviEaver: "Describe with AI" on a navigator object - the equivalent of DBeaver PRO's Describe
 * Objects with AI.
 * <p>
 * Sends the object's identity to the chat and lets the model read the real structure through the
 * schema tools ({@code listTableNames}, {@code getTableDetails}) rather than dumping DDL into the
 * prompt. That keeps the message small and lets the model ask for exactly what it needs.
 * <p>
 * The object is also handed over as the chat's scope. Those tools are scope-checked, and the scope
 * defaults to the connection's <em>currently active</em> database - so describing anything outside it
 * used to be refused outright with "Container 'x' is not in scope. Access restricted.", no matter how
 * the prompt asked. See {@link AIActionUtils#askInChat(String, DBPDataSourceContainer, DBSObject, String)}.
 * <p>
 * Writing the answer back onto the object is deliberately not done here - see the note in the
 * plan. It needs the one-shot {@code AIAssistant.generateText} path instead of the chat, because
 * {@code submitPrompt} hands the response to the chat view and never returns it to the caller.
 */
public class AIDescribeObjectHandler extends AbstractHandler {

    @Nullable
    @Override
    public Object execute(@NotNull ExecutionEvent event) {
        ISelection selection = HandlerUtil.getCurrentSelection(event);
        if (selection == null) {
            return null;
        }
        DBNNode node = NavigatorUtils.getSelectedNode(selection);
        if (!(node instanceof DBNDatabaseNode dbNode)) {
            return null;
        }
        DBSObject object = dbNode.getObject();
        if (object == null) {
            return null;
        }
        AIActionUtils.askInChat(
            buildPrompt(dbNode, object),
            dbNode.getDataSourceContainer(),
            object,
            "Describe object with AI");
        return null;
    }

    @NotNull
    private static String buildPrompt(@NotNull DBNDatabaseNode node, @NotNull DBSObject object) {
        StringBuilder prompt = new StringBuilder("Describe what this database object is for.\n\n");
        prompt.append("Object: ").append(object.getName()).append("\n");

        String typeName = node.getNodeTypeLabel();
        if (CommonUtils.isNotEmpty(typeName)) {
            prompt.append("Type: ").append(typeName).append("\n");
        }
        // The full node path is what lets the model call the schema tools with the right catalog and
        // schema instead of guessing at them.
        prompt.append("Path: ").append(node.getNodeFullName()).append("\n");

        DBPDataSourceContainer container = node.getDataSourceContainer();
        if (container != null) {
            prompt.append("Connection: ").append(container.getName()).append("\n");
        }
        if (object instanceof DBPObjectWithDescription described) {
            String existing = described.getDescription();
            if (CommonUtils.isNotEmpty(existing)) {
                prompt.append("\n").append(AIActionUtils.fencedBlock("Existing description", existing));
                prompt.append("\nSay whether the existing description is still accurate before offering your own.\n");
            }
        }
        prompt.append("\nRead the real structure with the schema tools before describing it.\n");
        return prompt.toString();
    }
}
