/*******************************************************************************
 * Copyright (c) 2026 vogella GmbH and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     Lars Vogel - initial API and implementation
 *******************************************************************************/
package org.eclipse.jdt.internal.ui.preferences.cleanup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Shell;

import org.eclipse.jface.preference.PreferenceConverter;

import org.eclipse.ui.texteditor.AbstractDecoratedTextEditorPreferenceConstants;

import org.eclipse.ui.editors.text.EditorsUI;

import org.eclipse.jdt.ui.cleanup.CleanUpOptions;
import org.eclipse.jdt.ui.cleanup.ICleanUpConfigurationUI;

public class CleanUpPreviewTest {

	private Shell fShell;
	private CleanUpPreview fPreview;
	private String fPreviewText;

	@BeforeEach
	public void setUp() {
		fShell= new Shell(Display.getDefault());
		fPreview= new CleanUpPreview(fShell, new ICleanUpConfigurationUI() {
			@Override
			public void setOptions(CleanUpOptions options) {
			}

			@Override
			public Composite createContents(Composite parent) {
				return parent;
			}

			@Override
			public int getCleanUpCount() {
				return 0;
			}

			@Override
			public int getSelectedCleanUpCount() {
				return 0;
			}

			@Override
			public String getPreview() {
				return fPreviewText;
			}
		});
	}

	@AfterEach
	public void tearDown() {
		fShell.dispose();
	}

	@Test
	public void testFirstPreviewIsNotHighlighted() {
		showPreview("a\nb\nc\n");
		assertEquals(List.of(), highlightedLines());
	}

	@Test
	public void testChangedLinesAreHighlighted() {
		showPreview("a\nb\nc\nd\n");
		showPreview("a\nB\nc\nD\n");
		assertEquals(List.of(1, 3), highlightedLines());
	}

	@Test
	public void testDeletionHighlightsFollowingLine() {
		showPreview("a\nb\nc\n");
		showPreview("a\nc\n");
		assertEquals(List.of(1), highlightedLines());
	}

	@Test
	public void testDeletionAtEndHighlightsLastLine() {
		showPreview("a\nb\nc");
		showPreview("a\nb");
		assertEquals(List.of(1), highlightedLines());
	}

	@Test
	public void testDeletionIsNotHighlightedInNextSample() {
		showPreview("a\nb\n}\n\nnext\n");
		showPreview("a\n}\n\n\nnext\n");
		assertEquals(List.of(1), highlightedLines());
		showPreview("a\nc\n}\n\nnext\n");
		assertEquals(List.of(1), highlightedLines());
	}

	@Test
	public void testDeletionBesideAdditionIsNotHighlighted() {
		showPreview("a\nb\nc\nd\ne\n");
		showPreview("A\nb\nc\ne\n");
		assertEquals(List.of(0), highlightedLines());
	}

	@Test
	public void testPaddingIsNotHighlighted() {
		showPreview("a\n\nb\n");
		showPreview("a\n\n\n\nb\n");
		assertEquals(List.of(), highlightedLines());
	}

	@Test
	public void testMovedBlankLineDoesNotHighlightUnchangedLine() {
		showPreview("class A {\n\ta;\n\n\tb;\n}");
		showPreview("class A {\n  a;\n  b;\n}\n\n");
		assertEquals(List.of(1, 2), highlightedLines());
	}

	@Test
	public void testChangedWhitespaceInBlankLineIsHighlighted() {
		showPreview("a\n    \nb\n");
		showPreview("a\n\nb\n");
		assertEquals(List.of(1), highlightedLines());
	}

	@Test
	public void testContentAfterEmptyPreviewIsHighlighted() {
		showPreview("");
		showPreview("a\n");
		assertEquals(List.of(0), highlightedLines());
	}

	@Test
	public void testDeletionBetweenBlankLinesIsHighlighted() {
		showPreview("a\n\nb\n\nc\n");
		showPreview("a\n\n\nc\n");
		assertEquals(List.of(2), highlightedLines());
	}

	@Test
	public void testRemovedContentIsHighlighted() {
		showPreview("a\n");
		showPreview("");
		assertEquals(List.of(0), highlightedLines());
	}

	@Test
	public void testChangedWhitespaceBesideChangedCodeIsHighlighted() {
		showPreview("a\n    \npublic \nb\n");
		showPreview("a\n\npublic\nb\n");
		assertEquals(List.of(1, 2), highlightedLines());
	}

	@Test
	public void testSeveralUpdatesHighlightAllChanges() {
		showPreview("a\nb\nc\n");
		fPreviewText= "A\nb\nc\n";
		fPreview.optionChanged();
		fPreview.update();
		fPreviewText= "A\nb\nC\n";
		fPreview.update();
		processEvents();
		assertEquals(List.of(0, 2), highlightedLines());
	}

	@Test
	public void testActivatingTabClearsHighlight() {
		showPreview("a\nb\n");
		showPreview("a\nB\n");
		activateTab();
		assertEquals(List.of(), highlightedLines());
		showPreview("a\nb\n");
		assertEquals(List.of(1), highlightedLines());
	}

	@Test
	public void testUndoneChangeClearsHighlight() {
		showPreview("a\nb\n");
		showPreview("a\nB\n");
		showPreview("a\nb\n");
		assertEquals(List.of(), highlightedLines());
		showPreview("a\nB\n");
		assertEquals(List.of(1), highlightedLines());
	}

	@Test
	public void testOtherOptionRestoringTextIsHighlighted() {
		showPreview("a\nb\n", Map.of("main", "false", "sub", "true"));
		showPreview("a\nB\n", Map.of("main", "true", "sub", "true"));
		showPreview("a\nb\n", Map.of("main", "true", "sub", "false"));
		assertEquals(List.of(1), highlightedLines());
	}

	@Test
	public void testHiddenPreviewIsNotScrolled() {
		fPreview.getControl().setVisible(false);
		showChangeInLongPreview();
		assertEquals(0, ((StyledText) fPreview.getControl()).getTopIndex());
	}

	@Test
	public void testHighlightUsesCurrentLineColor() {
		showPreview("a\nb\n");
		showPreview("a\nB\n");
		RGB expected= PreferenceConverter.getColor(EditorsUI.getPreferenceStore(), AbstractDecoratedTextEditorPreferenceConstants.EDITOR_CURRENT_LINE_COLOR);
		assertEquals(expected, ((StyledText) fPreview.getControl()).getLineBackground(1).getRGB());
	}

	@Test
	public void testChangedLinesAreRevealed() {
		fShell.setLayout(new FillLayout());
		fShell.setSize(400, 200);
		fShell.open();
		String[] lines= IntStream.range(0, 200).mapToObj(i -> "line " + i).toArray(String[]::new);
		showPreview(String.join("\n", lines));
		lines[150]= "changed";
		showPreview(String.join("\n", lines));
		assertVisible(150);

		// the position of the sample must not win over the change
		fPreview.scrollToLine(20);
		processEvents();
		assertVisible(150);

		showPreview(String.join("\n", lines));
		fPreview.scrollToLine(20);
		processEvents();
		assertVisible(20);
	}

	@Test
	public void testScrollPositionIsKeptWithoutOptionChange() {
		showChangeInLongPreview();
		StyledText widget= (StyledText) fPreview.getControl();
		widget.setTopIndex(20);
		activateTab();
		assertEquals(20, widget.getTopIndex());
	}

	private void showChangeInLongPreview() {
		fShell.setLayout(new FillLayout());
		fShell.setSize(400, 200);
		fShell.open();
		String[] lines= IntStream.range(0, 200).mapToObj(i -> "line " + i).toArray(String[]::new);
		showPreview(String.join("\n", lines));
		lines[150]= "changed";
		showPreview(String.join("\n", lines));
	}

	private void assertVisible(int line) {
		StyledText widget= (StyledText) fPreview.getControl();
		int last= widget.getLineIndex(widget.getClientArea().height - 1);
		assertTrue(widget.getTopIndex() <= line && line <= last, "Visible: " + widget.getTopIndex() + "-" + last);
	}

	@Test
	public void testOptionWithoutEffectClearsHighlight() {
		showPreview("a\nb\n");
		showPreview("a\nB\n");
		showPreview("a\nB\n");
		assertEquals(List.of(), highlightedLines());
	}

	private void showPreview(String text) {
		showPreview(text, Map.of("option", text));
	}

	private void showPreview(String text, Map<String, String> options) {
		fPreviewText= text;
		fPreview.setWorkingValues(options);
		fPreview.optionChanged();
		fPreview.update();
		processEvents();
	}

	private void activateTab() {
		// updates the preview without an option change
		fPreview.update();
		processEvents();
	}

	private void processEvents() {
		Display display= fShell.getDisplay();
		while (display.readAndDispatch()) {
			// process the asynchronous update
		}
	}

	private List<Integer> highlightedLines() {
		StyledText widget= (StyledText) fPreview.getControl();
		List<Integer> lines= new ArrayList<>();
		for (int i= 0; i < widget.getLineCount(); i++) {
			if (widget.getLineBackground(i) != null)
				lines.add(i);
		}
		return lines;
	}
}
