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

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import org.eclipse.jdt.testplugin.JavaProjectHelper;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.NullProgressMonitor;

import org.eclipse.text.edits.InsertEdit;
import org.eclipse.text.edits.MultiTextEdit;

import org.eclipse.ltk.core.refactoring.CategorizedTextEditGroup;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.GroupCategory;
import org.eclipse.ltk.core.refactoring.GroupCategorySet;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.eclipse.ltk.core.refactoring.TextEditBasedChangeGroup;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.refactoring.CompilationUnitChange;

import org.eclipse.jdt.internal.corext.fix.CleanUpRefactoring;

import org.eclipse.jdt.ui.cleanup.CleanUpContext;
import org.eclipse.jdt.ui.cleanup.ICleanUpFix;
import org.eclipse.jdt.ui.tests.core.rules.ProjectTestSetup;

import org.eclipse.jdt.internal.ui.fix.AbstractCleanUp;

/** Tests category preservation through repeated cleanup change merges. */
public class CleanUpCategoryPreservationTest extends QuickFixTest {

	@Rule
	public ProjectTestSetup projectSetup= new ProjectTestSetup();

	private IJavaProject fProject;
	private IPackageFragmentRoot fSourceFolder;

	@Before
	public void setUp() throws Exception {
		fProject= projectSetup.getProject();
		fSourceFolder= JavaProjectHelper.addSourceContainer(fProject, "src"); //$NON-NLS-1$
	}

	@After
	public void tearDown() throws Exception {
		JavaProjectHelper.clear(fProject, projectSetup.getDefaultClasspath());
	}

	@Test
	public void testRepeatedCleanupMergesPreserveCompleteCategories() throws Exception {
		IPackageFragment pack= fSourceFolder.createPackageFragment("test1", false, null); //$NON-NLS-1$
		String firstSource= "package test1;\npublic class First {}\n"; //$NON-NLS-1$
		String secondSource= "package test1;\npublic class Second {}\n"; //$NON-NLS-1$
		ICompilationUnit first= pack.createCompilationUnit("First.java", firstSource, false, null); //$NON-NLS-1$
		ICompilationUnit second= pack.createCompilationUnit("Second.java", secondSource, false, null); //$NON-NLS-1$

		GroupCategory api= new GroupCategory("migration.api", "API contract", //$NON-NLS-1$ //$NON-NLS-2$
				"Preserve the migrated declaration contract."); //$NON-NLS-1$
		GroupCategory references= new GroupCategory("migration.references", "Resolved references", //$NON-NLS-1$ //$NON-NLS-2$
				"Keep all resolved callers consistent with the declaration."); //$NON-NLS-1$
		GroupCategory documentation= new GroupCategory("migration.documentation", "Migration documentation", //$NON-NLS-1$ //$NON-NLS-2$
				"Retain the migration evidence associated with the edits."); //$NON-NLS-1$
		GroupCategorySet leadingCategories= new GroupCategorySet(new GroupCategory[] { api, references });
		GroupCategorySet typeCategories= new GroupCategorySet(new GroupCategory[] { references, documentation });
		GroupCategorySet trailingCategories= new GroupCategorySet(new GroupCategory[] { api, documentation });
		Map<String, GroupCategorySet> expectedCategories= Map.of(
				"Leading comment", leadingCategories, //$NON-NLS-1$
				"Type comment", typeCategories, //$NON-NLS-1$
				"Trailing comment", trailingCategories); //$NON-NLS-1$
		CategorizedInsertCleanUp leading= new CategorizedInsertCleanUp("Leading comment", //$NON-NLS-1$
				"// leading\n", source -> 0, leadingCategories); //$NON-NLS-1$
		CategorizedInsertCleanUp type= new CategorizedInsertCleanUp("Type comment", //$NON-NLS-1$
				"// type\n", source -> source.indexOf("public class "), typeCategories); //$NON-NLS-1$ //$NON-NLS-2$
		CategorizedInsertCleanUp trailing= new CategorizedInsertCleanUp("Trailing comment", //$NON-NLS-1$
				"// trailing\n", String::length, trailingCategories); //$NON-NLS-1$

		CleanUpRefactoring refactoring= new CleanUpRefactoring();
		refactoring.addCompilationUnit(first);
		refactoring.addCompilationUnit(second);
		// Three non-overlapping fixes force two successive calculateChange merges per file.
		refactoring.addCleanUp(leading);
		refactoring.addCleanUp(type);
		refactoring.addCleanUp(trailing);
		RefactoringStatus status= refactoring.checkAllConditions(new NullProgressMonitor());
		assertFalse(status.toString(), status.hasError());
		assertEquals(2, leading.fixInvocations);
		assertEquals(2, type.fixInvocations);
		assertEquals(2, trailing.fixInvocations);

		Map<ICompilationUnit, String> expectedPreviews= Map.of(
				first, "// leading\npackage test1;\n// type\npublic class First {}\n// trailing\n", //$NON-NLS-1$
				second, "// leading\npackage test1;\n// type\npublic class Second {}\n// trailing\n"); //$NON-NLS-1$
		CompositeChange root= (CompositeChange) refactoring.createChange(null);
		try {
			assertEquals(2, root.getChildren().length);
			Set<ICompilationUnit> changedUnits= new HashSet<>();
			for (Change child : root.getChildren()) {
				assertTrue(child instanceof CompilationUnitChange);
				CompilationUnitChange fileChange= (CompilationUnitChange) child;
				ICompilationUnit unit= fileChange.getAdapter(ICompilationUnit.class);
				assertTrue(expectedPreviews.containsKey(unit));
				assertTrue(changedUnits.add(unit));
				TextEditBasedChangeGroup[] groups= fileChange.getChangeGroups();
				assertEquals(3, groups.length);
				Set<String> labels= new HashSet<>();
				for (TextEditBasedChangeGroup group : groups) {
					assertTrue(group.getTextEditGroup() instanceof CategorizedTextEditGroup);
					assertEquals(1, group.getTextEdits().length);
					assertTrue(labels.add(group.getName()));
					GroupCategorySet expected= expectedCategories.get(group.getName());
					assertNotNull(expected);
					assertCompleteCategories(expected, group.getGroupCategorySet());
				}
				assertEquals(expectedCategories.keySet(), labels);
				assertEquals(expectedPreviews.get(unit), fileChange.getPreviewContent(new NullProgressMonitor()));
			}
			assertEquals(expectedPreviews.keySet(), changedUnits);
			assertEquals(firstSource, first.getSource());
			assertEquals(secondSource, second.getSource());
		} finally {
			root.dispose();
		}
	}

	private static void assertCompleteCategories(GroupCategorySet expected, GroupCategorySet actual) {
		List<GroupCategory> expectedCategories= expected.asList();
		List<GroupCategory> actualCategories= actual.asList();
		assertEquals(expectedCategories.size(), actualCategories.size());
		// GroupCategory equality compares IDs; names and descriptions need separate checks.
		assertEquals(Set.copyOf(expectedCategories), Set.copyOf(actualCategories));
		for (GroupCategory category : expectedCategories) {
			GroupCategory actualCategory= actualCategories.stream().filter(category::equals).findFirst().orElseThrow();
			assertEquals(category.getName(), actualCategory.getName());
			assertEquals(category.getDescription(), actualCategory.getDescription());
		}
	}

	private static final class CategorizedInsertCleanUp extends AbstractCleanUp {
		private final String label;
		private final String insertedText;
		private final ToIntFunction<String> offset;
		private final GroupCategorySet categories;
		private int fixInvocations;

		CategorizedInsertCleanUp(String label, String insertedText, ToIntFunction<String> offset,
				GroupCategorySet categories) {
			this.label= label;
			this.insertedText= insertedText;
			this.offset= offset;
			this.categories= categories;
		}

		@Override
		public ICleanUpFix createFix(CleanUpContext context) throws CoreException {
			fixInvocations++;
			ICompilationUnit unit= context.getCompilationUnit();
			int insertionOffset= offset.applyAsInt(unit.getSource());
			return progressMonitor -> {
				CompilationUnitChange change= new CompilationUnitChange(label, unit);
				InsertEdit edit= new InsertEdit(insertionOffset, insertedText);
				MultiTextEdit root= new MultiTextEdit();
				root.addChild(edit);
				change.setEdit(root);
				change.addTextEditGroup(new CategorizedTextEditGroup(label, edit, categories));
				return change;
			};
		}
	}

}
