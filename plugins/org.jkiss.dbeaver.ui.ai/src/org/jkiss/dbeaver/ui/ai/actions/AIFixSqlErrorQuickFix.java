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

import org.eclipse.core.resources.IMarker;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.Position;
import org.eclipse.jface.text.contentassist.ICompletionProposal;
import org.eclipse.jface.text.contentassist.IContextInformation;
import org.eclipse.jface.text.quickassist.IQuickAssistInvocationContext;
import org.eclipse.jface.text.quickassist.IQuickAssistProcessor;
import org.eclipse.jface.text.source.Annotation;
import org.eclipse.jface.text.source.IAnnotationModel;
import org.eclipse.jface.text.source.ISourceViewer;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.texteditor.MarkerAnnotation;
import org.eclipse.ui.IWorkbenchWindow;
import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.ui.UIUtils;
import org.jkiss.dbeaver.ui.editors.sql.SQLEditor;
import org.jkiss.utils.CommonUtils;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * NaviEaver: "Fix with AI" as a Ctrl+1 quick fix on the error squiggle in the SQL editor.
 * <p>
 * This exists because the button on the result-set error panel only covers one of the two ways a
 * statement can fail. Running a single statement routes the error through {@code ErrorPresentation},
 * which is where that button lives. Running a whole script with Alt+X does not, so the button never
 * appears - which is exactly what was reported.
 * <p>
 * What both paths do share is {@code SQLEditor.processQueryResult}: it calls {@code addProblem(...)}
 * either way, leaving an {@code IMarker} on the failing statement. Hooking the annotation therefore
 * covers script execution too, and the annotation hover renders the affordance for free once
 * {@code canFix} returns true.
 */
public class AIFixSqlErrorQuickFix implements IQuickAssistProcessor {

    @Nullable
    @Override
    public String getErrorMessage() {
        return null;
    }

    @Override
    public boolean canFix(@NotNull Annotation annotation) {
        return CommonUtils.isNotEmpty(annotationMessage(annotation));
    }

    @Override
    public boolean canAssist(@NotNull IQuickAssistInvocationContext invocationContext) {
        return !collectAnnotations(invocationContext).isEmpty();
    }

    @NotNull
    @Override
    public ICompletionProposal[] computeQuickAssistProposals(@NotNull IQuickAssistInvocationContext invocationContext) {
        List<ICompletionProposal> proposals = new ArrayList<>();
        for (Annotation annotation : collectAnnotations(invocationContext)) {
            String message = annotationMessage(annotation);
            if (CommonUtils.isEmpty(message)) {
                continue;
            }
            proposals.add(new FixWithAIProposal(
                message,
                statementAt(invocationContext, annotation),
                resolveContainer()));
        }
        return proposals.toArray(new ICompletionProposal[0]);
    }

    /**
     * Annotations sitting under the caret. The invocation context carries an offset rather than an
     * annotation, so the model has to be walked and filtered by position.
     */
    @NotNull
    private static List<Annotation> collectAnnotations(@NotNull IQuickAssistInvocationContext context) {
        List<Annotation> result = new ArrayList<>();
        ISourceViewer viewer = context.getSourceViewer();
        if (viewer == null) {
            return result;
        }
        IAnnotationModel model = viewer.getAnnotationModel();
        if (model == null) {
            return result;
        }
        int offset = context.getOffset();
        for (Iterator<Annotation> it = model.getAnnotationIterator(); it.hasNext(); ) {
            Annotation annotation = it.next();
            if (CommonUtils.isEmpty(annotationMessage(annotation))) {
                continue;
            }
            Position position = model.getPosition(annotation);
            if (position != null && position.overlapsWith(offset, 1)) {
                result.add(annotation);
            }
        }
        return result;
    }

    /**
     * Only marker-backed problems carry a driver message worth diagnosing; a squiggle from the local
     * parser has nothing for the model to work from.
     */
    @Nullable
    private static String annotationMessage(@Nullable Annotation annotation) {
        if (!(annotation instanceof MarkerAnnotation markerAnnotation)) {
            return null;
        }
        IMarker marker = markerAnnotation.getMarker();
        if (marker == null || !marker.exists()) {
            return null;
        }
        return CommonUtils.toString(marker.getAttribute(IMarker.MESSAGE, null), null);
    }

    /** The statement the annotation covers, so the prompt carries the SQL and not only the error. */
    @Nullable
    private static String statementAt(
        @NotNull IQuickAssistInvocationContext context,
        @NotNull Annotation annotation
    ) {
        ISourceViewer viewer = context.getSourceViewer();
        if (viewer == null) {
            return null;
        }
        IAnnotationModel model = viewer.getAnnotationModel();
        IDocument document = viewer.getDocument();
        if (model == null || document == null) {
            return null;
        }
        Position position = model.getPosition(annotation);
        if (position == null || position.getLength() <= 0) {
            return null;
        }
        try {
            return document.get(position.getOffset(), position.getLength());
        } catch (BadLocationException e) {
            return null;
        }
    }

    /**
     * The editor's connection, so the chat opens bound to it. Without this the chat says
     * "No connection" and the schema tools have no database to read.
     */
    @Nullable
    private static DBPDataSourceContainer resolveContainer() {
        // Taken from the active editor rather than the viewer: an ISourceViewer does not adapt to
        // SQLEditor, and a quick fix is always invoked from the editor that has focus.
        IWorkbenchWindow window = UIUtils.getActiveWorkbenchWindow();
        if (window == null || window.getActivePage() == null) {
            return null;
        }
        IEditorPart editor = window.getActivePage().getActiveEditor();
        return editor instanceof SQLEditor sqlEditor ? sqlEditor.getDataSourceContainer() : null;
    }

    private static final class FixWithAIProposal implements ICompletionProposal {

        private final String errorMessage;
        private final String statement;
        private final DBPDataSourceContainer container;

        private FixWithAIProposal(
            @NotNull String errorMessage,
            @Nullable String statement,
            @Nullable DBPDataSourceContainer container
        ) {
            this.errorMessage = errorMessage;
            this.statement = statement;
            this.container = container;
        }

        @Override
        public void apply(@NotNull IDocument document) {
            StringBuilder prompt = new StringBuilder(
                "This statement failed. Explain why and give me a corrected version.\n\n");
            if (CommonUtils.isNotEmpty(statement)) {
                prompt.append(AIActionUtils.fencedBlock("Statement", statement)).append("\n");
            }
            prompt.append(AIActionUtils.fencedBlock("Error reported by the driver", errorMessage));
            AIActionUtils.askInChat(prompt.toString(), container, "Fix SQL error with AI");
        }

        @Nullable
        @Override
        public Point getSelection(@NotNull IDocument document) {
            // The document is left untouched - the answer goes to the chat, so do not move the caret.
            return null;
        }

        @NotNull
        @Override
        public String getAdditionalProposalInfo() {
            return "Send the failing statement and the driver's error to the AI Chat and ask for a fix.";
        }

        @NotNull
        @Override
        public String getDisplayString() {
            return "Fix with AI";
        }

        @Nullable
        @Override
        public Image getImage() {
            return null;
        }

        @Nullable
        @Override
        public IContextInformation getContextInformation() {
            return null;
        }
    }
}
