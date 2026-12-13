/*******************************************************************************
 * Copyright (c) 2026 Carsten Hammer and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package org.eclipse.jdt.ui.tests.quickfix;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import org.eclipse.jdt.testplugin.JavaProjectHelper;

import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.layout.FillLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Event;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;

import org.eclipse.core.expressions.EvaluationContext;
import org.eclipse.core.expressions.EvaluationResult;
import org.eclipse.core.expressions.Expression;
import org.eclipse.core.expressions.ExpressionConverter;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IAdaptable;
import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.Platform;

import org.eclipse.compare.CompareConfiguration;

import org.eclipse.text.edits.ReplaceEdit;
import org.eclipse.text.edits.TextEditGroup;

import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.eclipse.ltk.ui.refactoring.ChangePreviewViewerInput;
import org.eclipse.ltk.ui.refactoring.IChangePreviewViewer;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.refactoring.CompilationUnitChange;

import org.eclipse.jdt.internal.corext.fix.CleanUpRefactoring;
import org.eclipse.jdt.internal.corext.fix.CoordinatedCleanUpChange;
import org.eclipse.jdt.internal.corext.refactoring.changes.MultiStateCompilationUnitChange;

import org.eclipse.jdt.ui.cleanup.CleanUpContext;
import org.eclipse.jdt.ui.cleanup.ICleanUpFix;
import org.eclipse.jdt.ui.tests.core.rules.ProjectTestSetup;

import org.eclipse.jdt.internal.ui.fix.AbstractCleanUp;
import org.eclipse.jdt.internal.ui.refactoring.CoordinatedCleanUpPreviewViewer;

/** Exercises the registered viewer with real workspace changes and Compare widgets. */
public class CoordinatedCleanUpPreviewViewerTest {

	@Rule
	public ProjectTestSetup projectSetup= new ProjectTestSetup();

	private IJavaProject fProject;
	private IPackageFragment fPackage;

	@Before
	public void setUp() throws Exception {
		fProject= projectSetup.getProject();
		fPackage= JavaProjectHelper.addSourceContainer(fProject, "src").createPackageFragment("test1", false, null); //$NON-NLS-1$ //$NON-NLS-2$
	}

	@After
	public void tearDown() throws Exception {
		JavaProjectHelper.clear(fProject, projectSetup.getDefaultClasspath());
	}

	@Test
	public void testRegistrationMatchesCoordinatedChangesOnly() throws Exception {
		ICompilationUnit unit= fPackage.createCompilationUnit("Example.java", "package test1; class Example {}", false, null); //$NON-NLS-1$ //$NON-NLS-2$
		CompilationUnitChange child= new CompilationUnitChange("Example", unit); //$NON-NLS-1$
		CoordinatedCleanUpChange candidate= candidate(List.of(unit), child);
		IConfigurationElement configuration= viewerConfiguration();
		Expression expression= ExpressionConverter.getDefault().perform(configuration.getChildren("enablement")[0]); //$NON-NLS-1$
		assertEquals(EvaluationResult.TRUE, expression.evaluate(new EvaluationContext(null, candidate)));
		assertEquals(EvaluationResult.FALSE, expression.evaluate(new EvaluationContext(null, child)));
		assertTrue(configuration.createExecutableExtension("class") instanceof CoordinatedCleanUpPreviewViewer); //$NON-NLS-1$
	}

	@Test
	public void testFileSelectionShowsReadOnlyDiffsWithoutChangingSelectionOrSource() throws Exception {
		String firstSource= "package test1;\nclass First { int value() { return 1; } }\n"; //$NON-NLS-1$
		String secondSource= "package test1;\nclass Second { String value() { return \"Grüße\"; } }\n"; //$NON-NLS-1$
		ICompilationUnit first= fPackage.createCompilationUnit("First.java", firstSource, false, null); //$NON-NLS-1$
		ICompilationUnit second= fPackage.createCompilationUnit("Second.java", secondSource, false, null); //$NON-NLS-1$
		CompilationUnitChange firstChange= replace(first, firstSource, "return 1", "return 2"); //$NON-NLS-1$ //$NON-NLS-2$
		CompilationUnitChange secondChange= replace(second, secondSource, "Grüße", "Hallo"); //$NON-NLS-1$ //$NON-NLS-2$
		CoordinatedCleanUpChange candidate= candidate(List.of(first, second), firstChange, secondChange);
		IChangePreviewViewer viewer= (IChangePreviewViewer) viewerConfiguration().createExecutableExtension("class"); //$NON-NLS-1$
		Shell shell= new Shell();
		try {
			shell.setLayout(new FillLayout());
			shell.setSize(1000, 700);
			viewer.createControl(shell);
			shell.open();
			viewer.setInput(new ChangePreviewViewerInput(candidate));
			drainEvents(shell);

			CompareConfiguration configuration= ((IAdaptable) viewer.getControl()).getAdapter(CompareConfiguration.class);
			assertNotNull(configuration);
			assertFalse(configuration.isLeftEditable());
			assertFalse(configuration.isRightEditable());
			List<Table> tables= controls((Composite) viewer.getControl(), Table.class);
			assertEquals(1, tables.size());
			Table files= tables.get(0);
			assertEquals(List.of("src/test1/First.java", "src/test1/Second.java"), //$NON-NLS-1$ //$NON-NLS-2$
					Arrays.stream(files.getItems()).map(item -> item.getText()).toList());
			assertEquals(0, files.getStyle() & SWT.CHECK);
			assertDiff(shell, firstSource, firstSource.replace("return 1", "return 2")); //$NON-NLS-1$ //$NON-NLS-2$

			files.setSelection(1);
			Event selection= new Event();
			selection.item= files.getItem(1);
			files.notifyListeners(SWT.Selection, selection);
			drainEvents(shell);
			assertDiff(shell, secondSource, secondSource.replace("Grüße", "Hallo")); //$NON-NLS-1$ //$NON-NLS-2$
			assertTrue(candidate.isEnabled());
			for (CompilationUnitChange change : List.of(firstChange, secondChange)) {
				assertTrue(change.isEnabled());
				assertEquals(1, change.getChangeGroups().length);
				assertTrue(change.getChangeGroups()[0].isEnabled());
			}
			assertEquals(firstSource, first.getSource());
			assertEquals(secondSource, second.getSource());

			candidate.setEnabled(false);
			viewer.setInput(new ChangePreviewViewerInput(candidate));
			drainEvents(shell);
			assertDiff(shell, firstSource, firstSource.replace("return 1", "return 2")); //$NON-NLS-1$ //$NON-NLS-2$
			files.setSelection(1);
			selection.item= files.getItem(1);
			files.notifyListeners(SWT.Selection, selection);
			drainEvents(shell);
			assertDiff(shell, secondSource, secondSource.replace("Grüße", "Hallo")); //$NON-NLS-1$ //$NON-NLS-2$
			assertFalse(candidate.isEnabled());
			for (CompilationUnitChange change : List.of(firstChange, secondChange)) {
				assertFalse(change.isEnabled());
				assertFalse(change.getChangeGroups()[0].isEnabled());
			}
			assertEquals(firstSource, first.getSource());
			assertEquals(secondSource, second.getSource());

			viewer.setInput(null);
			assertEquals(0, files.getItemCount());
			viewer.setInput(new ChangePreviewViewerInput(firstChange));
			assertEquals(0, files.getItemCount());
		} finally {
			shell.dispose();
			candidate.dispose();
		}
	}

	@Test
	public void testHostMultiStatePreviewRetainsAllStagesWhenCandidateIsDeselected() throws Exception {
		String source= "package test1;\nclass MultiStage { String value() { return \"before\"; } }\n"; //$NON-NLS-1$
		ICompilationUnit unit= fPackage.createCompilationUnit("MultiStage.java", source, false, null); //$NON-NLS-1$
		CleanUpRefactoring refactoring= new CleanUpRefactoring();
		refactoring.addCompilationUnit(unit);
		// Overlapping edits force a second cleanup pass on the first pass's result.
		refactoring.addCleanUp(replacementCleanUp("before", "before-first")); //$NON-NLS-1$ //$NON-NLS-2$
		refactoring.addCleanUp(replacementCleanUp("before", "second")); //$NON-NLS-1$ //$NON-NLS-2$
		RefactoringStatus status= refactoring.checkAllConditions(new NullProgressMonitor());
		assertFalse(status.toString(), status.hasError());
		CompositeChange root= (CompositeChange) refactoring.createChange(null);
		Shell shell= new Shell();
		try {
			assertEquals(1, root.getChildren().length);
			assertTrue(root.getChildren()[0] instanceof MultiStateCompilationUnitChange);
			MultiStateCompilationUnitChange fileChange= (MultiStateCompilationUnitChange) root.getChildren()[0];
			assertEquals(0, fileChange.getChangeGroups().length);
			assertEquals(source, unit.getSource());
			assertTrue(root.remove(fileChange));
			CoordinatedCleanUpChange candidate= candidate(List.of(unit), fileChange);
			root.add(candidate);
			String expected= source.replace("before", "second-first"); //$NON-NLS-1$ //$NON-NLS-2$
			IChangePreviewViewer viewer= (IChangePreviewViewer) viewerConfiguration().createExecutableExtension("class"); //$NON-NLS-1$
			shell.setLayout(new FillLayout());
			shell.setSize(1000, 700);
			viewer.createControl(shell);
			shell.open();
			viewer.setInput(new ChangePreviewViewerInput(candidate));
			drainEvents(shell);
			assertDiff(shell, source, expected);
			assertTrue(candidate.isEnabled());
			assertTrue(fileChange.isEnabled());
			assertEquals(0, fileChange.getChangeGroups().length);
			assertEquals(source, unit.getSource());

			viewer.setInput(null);
			candidate.setEnabled(false);
			assertFalse(fileChange.isEnabled());
			viewer.setInput(new ChangePreviewViewerInput(candidate));
			drainEvents(shell);
			assertDiff(shell, source, expected);
			assertFalse(candidate.isEnabled());
			assertFalse(fileChange.isEnabled());
			assertEquals(0, fileChange.getChangeGroups().length);
			assertEquals(source, unit.getSource());
		} finally {
			shell.dispose();
			root.dispose();
		}
	}

	private static AbstractCleanUp replacementCleanUp(String before, String after) {
		return new AbstractCleanUp() {
			@Override
			public ICleanUpFix createFix(CleanUpContext context) throws CoreException {
				ICompilationUnit unit= context.getCompilationUnit();
				String source= unit.getSource();
				return monitor -> replace(unit, source, before, after);
			}
		};
	}

	private static IConfigurationElement viewerConfiguration() {
		return Arrays.stream(Platform.getExtensionRegistry().getConfigurationElementsFor(
				"org.eclipse.ltk.ui.refactoring.changePreviewViewers")) //$NON-NLS-1$
				.filter(element -> "org.eclipse.jdt.ui.coordinatedCleanUpPreviewViewer".equals(element.getAttribute("id"))) //$NON-NLS-1$ //$NON-NLS-2$
				.findFirst().orElseThrow(() -> new AssertionError("The JDT coordinated preview viewer must be registered")); //$NON-NLS-1$
	}

	private static CoordinatedCleanUpChange candidate(List<ICompilationUnit> units, Change... changes) {
		return new CoordinatedCleanUpChange("Coordinated test", "Inspect both files", List.of("candidate"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
				List.of("Both edits are required"), units, changes); //$NON-NLS-1$
	}

	private static CompilationUnitChange replace(ICompilationUnit unit, String source, String before, String after) {
		CompilationUnitChange change= new CompilationUnitChange(unit.getElementName(), unit);
		ReplaceEdit edit= new ReplaceEdit(source.indexOf(before), before.length(), after);
		change.setEdit(edit);
		change.addTextEditGroup(new TextEditGroup(unit.getElementName(), edit));
		return change;
	}

	private static void assertDiff(Shell shell, String original, String refactored) {
		List<StyledText> editors= controls(shell, StyledText.class);
		List<String> contents= editors.stream().map(StyledText::getText).toList();
		assertTrue(contents.toString(), contents.contains(original));
		assertTrue(contents.toString(), contents.contains(refactored));
		for (StyledText editor : editors) {
			assertFalse(editor.getEditable());
		}
	}

	private static <T extends Control> List<T> controls(Composite parent, Class<T> type) {
		List<T> result= new ArrayList<>();
		for (Control child : parent.getChildren()) {
			if (type.isInstance(child)) {
				result.add(type.cast(child));
			}
			if (child instanceof Composite composite) {
				result.addAll(controls(composite, type));
			}
		}
		return result;
	}

	private static void drainEvents(Shell shell) {
		while (shell.getDisplay().readAndDispatch()) {
			// Complete native Compare viewer updates before inspecting its controls.
		}
	}
}
