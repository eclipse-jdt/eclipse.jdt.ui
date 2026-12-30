/*******************************************************************************
 * Copyright (c) 2000, 2026 IBM Corporation and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     IBM Corporation - initial API and implementation
 *******************************************************************************/

package org.eclipse.jdt.internal.ui.preferences.cleanup;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeSet;

import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.widgets.Composite;

import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;

import org.eclipse.jface.preference.PreferenceConverter;

import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.IRegion;
import org.eclipse.jface.text.Region;
import org.eclipse.jface.text.formatter.FormattingContextProperties;
import org.eclipse.jface.text.formatter.IContentFormatter;
import org.eclipse.jface.text.formatter.IContentFormatterExtension;
import org.eclipse.jface.text.formatter.IFormattingContext;

import org.eclipse.ui.texteditor.AbstractDecoratedTextEditorPreferenceConstants;

import org.eclipse.compare.rangedifferencer.RangeDifference;
import org.eclipse.compare.rangedifferencer.RangeDifferencer;

import org.eclipse.jdt.core.JavaCore;

import org.eclipse.jdt.ui.cleanup.ICleanUpConfigurationUI;

import org.eclipse.jdt.internal.ui.IJavaStatusConstants;
import org.eclipse.jdt.internal.ui.JavaPlugin;
import org.eclipse.jdt.internal.ui.actions.IndentAction;
import org.eclipse.jdt.internal.ui.fix.MultiFixMessages;
import org.eclipse.jdt.internal.ui.preferences.formatter.JavaPreview;
import org.eclipse.jdt.internal.ui.text.LineComparator;
import org.eclipse.jdt.internal.ui.text.java.JavaFormattingContext;


public class CleanUpPreview extends JavaPreview {

	private ICleanUpConfigurationUI fPage;
	private boolean fFormat;
	private boolean fCorrectIndentation;
	private boolean fOptionChanged;
	private Document fPreviousDocument;
	private Map<String, String> fOptions= Map.of();
	private Map<String, String> fPreviousOptions;
	private Map<String, String> fOptionsBeforeLastChange;
	private SortedSet<Integer> fChangedLines= new TreeSet<>();

	public CleanUpPreview(Composite parent, ICleanUpConfigurationUI page) {
		super(JavaCore.getDefaultOptions(), parent);
		fPage= page;
		fFormat= false;
	}

	public void setFormat(boolean enable) {
		fFormat= enable;
	}

	public void setCorrectIndentation(boolean enabled) {
		fCorrectIndentation= enabled;
	}

	/**
	 * Tells the preview that its next update is caused by an option of its page.
	 */
	public void optionChanged() {
		fOptionChanged= true;
	}

	@Override
	protected void doFormatPreview() {
		format(fPage.getPreview());
		highlightChangedLines();
	}

	@Override
	protected void doAfterUpdate() {
		if (hasChangedLines() && fSourceViewer.getTextWidget().isVisible()) {
			centerLines(fChangedLines.first(), fChangedLines.last());
		}
	}

	private boolean hasChangedLines() {
		return !fChangedLines.isEmpty();
	}

	private void highlightChangedLines() {
		Map<String, String> options= new HashMap<>(fOptions);
		// activating a tab or undoing the last change resets the highlight
		boolean highlight= fOptionChanged && fPreviousDocument != null && !options.equals(fOptionsBeforeLastChange);
		fChangedLines= highlight ? computeChangedLines(fPreviousDocument, fPreviewDocument) : new TreeSet<>();
		fOptionsBeforeLastChange= highlight ? fPreviousOptions : null;
		fPreviousOptions= options;
		fPreviousDocument= new Document(fPreviewDocument.get());
		fOptionChanged= false;
		StyledText widget= fSourceViewer.getTextWidget();
		widget.setLineBackground(0, widget.getLineCount(), null);
		if (hasChangedLines()) {
			Color color= new Color(PreferenceConverter.getColor(fPreferenceStore, AbstractDecoratedTextEditorPreferenceConstants.EDITOR_CURRENT_LINE_COLOR));
			for (int line : fChangedLines) {
				widget.setLineBackground(line, 1, color);
			}
		}
	}

	/**
	 * Returns the added and modified lines of the new preview or, if lines were only removed, the
	 * lines next to them. Blank lines that only pad a sample are ignored.
	 */
	private static SortedSet<Integer> computeChangedLines(IDocument previous, IDocument current) {
		SortedSet<Integer> changed= new TreeSet<>();
		SortedSet<Integer> nextToRemoved= new TreeSet<>();
		for (RangeDifference difference : RangeDifferencer.findDifferences(createComparator(previous), createComparator(current))) {
			if (difference.kind() != RangeDifference.CHANGE) {
				continue;
			}
			List<Integer> added= nonBlankLines(current, difference.rightStart(), difference.rightEnd());
			changed.addAll(added);
			if (difference.leftLength() == difference.rightLength()) {
				for (int i= 0; i < difference.rightLength(); i++) {
					if (isBlankLineModified(previous, difference.leftStart() + i, current, difference.rightStart() + i)) {
						changed.add(difference.rightStart() + i);
					}
				}
			}
			if (added.isEmpty() && !nonBlankLines(previous, difference.leftStart(), difference.leftEnd()).isEmpty()) {
				nextToRemoved.add(findLineNextTo(current, difference));
			}
		}
		return changed.isEmpty() ? nextToRemoved : changed;
	}

	private static LineComparator createComparator(IDocument document) {
		// trailing blank lines could be matched instead of the unchanged end of the code
		return new LineComparator(new Document(document.get().stripTrailing()));
	}

	private static boolean isBlankLineModified(IDocument previous, int previousLine, IDocument current, int currentLine) {
		String previousText= getLine(previous, previousLine);
		String currentText= getLine(current, currentLine);
		return previousText.isBlank() && currentText.isBlank() && !previousText.equals(currentText);
	}

	/**
	 * Returns the line after or before the removed lines, preferring one that is not blank.
	 */
	private static int findLineNextTo(IDocument document, RangeDifference removed) {
		int next= removed.rightEnd();
		int before= removed.rightStart() - 1;
		if (!nonBlankLines(document, next, next + 1).isEmpty()) {
			return next;
		}
		if (!nonBlankLines(document, before, before + 1).isEmpty()) {
			return before;
		}
		return Math.min(removed.rightStart(), document.getNumberOfLines() - 1);
	}

	private static List<Integer> nonBlankLines(IDocument document, int start, int end) {
		List<Integer> lines= new ArrayList<>();
		for (int line= Math.max(0, start); line < Math.min(end, document.getNumberOfLines()); line++) {
			if (!getLine(document, line).isBlank()) {
				lines.add(line);
			}
		}
		return lines;
	}

	private static String getLine(IDocument document, int line) {
		try {
			IRegion region= document.getLineInformation(line);
			return document.get(region.getOffset(), region.getLength());
		} catch (BadLocationException e) {
			JavaPlugin.log(e);
			return ""; //$NON-NLS-1$
		}
	}

	private void format(String text) {
        if (text == null) {
            fPreviewDocument.set(""); //$NON-NLS-1$
            return;
        }
        fPreviewDocument.set(text);

        if (!fFormat) {
        	if (!fCorrectIndentation)
        		return;

        	fSourceViewer.setRedraw(false);
        	try {
        		IndentAction.indent(fPreviewDocument, null);
        	} catch (BadLocationException e) {
				JavaPlugin.log(e);
			} finally {
        		fSourceViewer.setRedraw(true);
        	}

			return;
        }

		fSourceViewer.setRedraw(false);
		final IFormattingContext context = new JavaFormattingContext();
		try {
			final IContentFormatter formatter =	fViewerConfiguration.getContentFormatter(fSourceViewer);
			if (formatter instanceof IContentFormatterExtension) {
				final IContentFormatterExtension extension = (IContentFormatterExtension) formatter;
				context.setProperty(FormattingContextProperties.CONTEXT_PREFERENCES, JavaCore.getOptions());
				context.setProperty(FormattingContextProperties.CONTEXT_DOCUMENT, Boolean.TRUE);
				extension.format(fPreviewDocument, context);
			} else
				formatter.format(fPreviewDocument, new Region(0, fPreviewDocument.getLength()));
		} catch (Exception e) {
			final IStatus status= new Status(IStatus.ERROR, JavaPlugin.getPluginId(), IJavaStatusConstants.INTERNAL_ERROR,
				MultiFixMessages.CleanUpRefactoringWizard_formatterException_errorMessage, e);
			JavaPlugin.log(status);
		} finally {
		    context.dispose();
		    fSourceViewer.setRedraw(true);
		}
	}

	/**
	 * Centers the given line unless the last update already revealed the lines it changed.
	 */
	public void scrollToLine(int line) {
		StyledText widget= fSourceViewer.getTextWidget();
		if (widget == null || widget.isDisposed()) {
			return;
		}
		widget.getDisplay().asyncExec(() -> {
			if (widget.isDisposed() || hasChangedLines() || line < 0 || line >= widget.getLineCount()) {
				return;
			}
			centerLines(line, line);
		});
	}

	private void centerLines(int first, int last) {
		StyledText widget= fSourceViewer.getTextWidget();
		int lineHeight= widget.getLineHeight();
		int visibleLines= lineHeight > 0 ? widget.getClientArea().height / lineHeight : 0;
		int spareLines= Math.max(0, visibleLines - (last - first + 1));
		widget.setTopIndex(Math.max(0, first - spareLines / 2));
	}

    @Override
	public void setWorkingValues(Map<String, String> workingValues) {
    	//Don't change the formatter settings
		fOptions= workingValues;
    }

}
