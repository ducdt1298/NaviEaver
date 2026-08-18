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

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.Log;
import org.jkiss.dbeaver.model.exec.plan.DBCPlan;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanNode;
import org.jkiss.dbeaver.model.exec.plan.DBCPlanSourceFormat;
import org.jkiss.dbeaver.model.runtime.DBRRunnableWithParam;
import org.jkiss.dbeaver.ui.editors.sql.plan.ExplainPlanParameters;
import org.jkiss.utils.CommonUtils;

import java.util.Map;

/**
 * NaviEaver: "Explain with AI" button in the execution plan viewer - the equivalent of DBeaver PRO's
 * Explain SQL Execution Plan.
 * <p>
 * Contributed through the {@code <action>} element of {@code org.jkiss.dbeaver.sql.plan.view}. That
 * element is read by {@code SQLPlanViewRegistry} but is *not* declared in the extension point's
 * .exsd - it is a live but undocumented seam, almost certainly the one PRO uses. It costs no change
 * to any CE file, but an upstream change could move it, so it is worth re-checking after a merge.
 * <p>
 * The button renders on the vertical rail to the left of the plan, and honours {@code enabledWhen}.
 */
public class AIExplainPlanAction implements DBRRunnableWithParam<ExplainPlanParameters> {

    private static final Log log = Log.getLog(AIExplainPlanAction.class);

    /**
     * A plan can be long; past this the prompt is truncated rather than blowing the context window
     * on a single message.
     */
    private static final int MAX_PLAN_CHARS = 24000;

    @Override
    public void run(@NotNull ExplainPlanParameters parameters) {
        DBCPlan plan = parameters.plan();
        String planText = extractPlanText(plan);
        if (CommonUtils.isEmpty(planText)) {
            log.debug("Execution plan has no readable content to explain");
            return;
        }
        boolean truncated = planText.length() > MAX_PLAN_CHARS;
        if (truncated) {
            planText = planText.substring(0, MAX_PLAN_CHARS);
        }

        StringBuilder prompt = new StringBuilder("Explain this execution plan: what is expensive, and why.\n\n");
        prompt.append(AIActionUtils.fencedBlock("Statement", parameters.query().getText()));
        prompt.append("\n").append(AIActionUtils.fencedBlock("Execution plan", planText));
        if (truncated) {
            prompt.append("\nNote: the plan was truncated for length, so the tail is missing.\n");
        }
        AIActionUtils.askInChat(
            prompt.toString(),
            parameters.dataSource().getContainer(),
            "Explain execution plan with AI");
    }

    /**
     * Prefers the server's own plan output. Re-rendering the parsed node tree loses the cost and row
     * estimates the model needs, so the node walk is only a fallback for drivers that expose no raw
     * form.
     */
    @Nullable
    private static String extractPlanText(@NotNull DBCPlan plan) {
        DBCPlanSourceFormat format = plan.getPlanSourceDataFormat();
        if (format != DBCPlanSourceFormat.NONE && format != DBCPlanSourceFormat.RESULT_SET) {
            Object sourceData = plan.getPlanSourceData();
            if (sourceData != null) {
                String text = CommonUtils.toString(sourceData);
                if (CommonUtils.isNotEmpty(text)) {
                    return text;
                }
            }
        }
        StringBuilder sb = new StringBuilder();
        for (DBCPlanNode node : plan.getPlanNodes(Map.of(DBCPlan.OPTION_KEEP_ORIGINAL, true))) {
            appendNode(sb, node, 0);
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private static void appendNode(@NotNull StringBuilder sb, @NotNull DBCPlanNode node, int depth) {
        sb.append("  ".repeat(depth));
        sb.append(CommonUtils.notEmpty(node.getNodeType()));
        String name = node.getNodeName();
        if (CommonUtils.isNotEmpty(name)) {
            sb.append(" ").append(name);
        }
        String condition = node.getNodeCondition();
        if (CommonUtils.isNotEmpty(condition)) {
            sb.append(" [").append(condition).append("]");
        }
        String description = node.getNodeDescription();
        if (CommonUtils.isNotEmpty(description)) {
            sb.append(" - ").append(description);
        }
        sb.append("\n");
        for (DBCPlanNode nested : node.getNested()) {
            appendNode(sb, nested, depth + 1);
        }
    }
}
