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
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.NullProgressMonitor;

import org.eclipse.text.edits.InsertEdit;
import org.eclipse.text.edits.MultiTextEdit;
import org.eclipse.text.edits.TextEditGroup;

import org.eclipse.ltk.core.refactoring.CategorizedTextEditGroup;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.GroupCategory;
import org.eclipse.ltk.core.refactoring.GroupCategorySet;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.eclipse.ltk.core.refactoring.TextEditBasedChange;
import org.eclipse.ltk.core.refactoring.TextEditBasedChangeGroup;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.refactoring.CompilationUnitChange;

import org.eclipse.jdt.internal.corext.fix.CleanUpRefactoring;
import org.eclipse.jdt.internal.corext.fix.CoordinatedCleanUpChange;
import org.eclipse.jdt.internal.corext.fix.TextEditFix;

import org.eclipse.jdt.ui.cleanup.CleanUpContext;
import org.eclipse.jdt.ui.cleanup.ICleanUpFix;
import org.eclipse.jdt.ui.tests.core.rules.ProjectTestSetup;

import org.eclipse.jdt.internal.ui.fix.AbstractCleanUp;
import org.eclipse.jdt.internal.ui.fix.ImportsCleanUp;

/** Tests coordinated cleanup metadata, grouping and category preservation. */
public class CoordinatedCleanUpPreviewTest extends QuickFixTest {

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
	public void testCoordinatedFilesBecomeOneNodeWhileIndependentFileRemainsSelectable() throws Exception {
		Fixture fixture= createFixture();
		CoordinatedScopeCleanUp coordinated= new CoordinatedScopeCleanUp("candidate-a", //$NON-NLS-1$
				"Convert the coordinated API", "// coordinated\n", false, fixture.first(), fixture.second()); //$NON-NLS-1$ //$NON-NLS-2$
		IndependentFileCleanUp independent= new IndependentFileCleanUp(fixture.independent());

		CleanUpRefactoring refactoring= createRefactoring(List.of(fixture.first(), fixture.independent()),
				coordinated, independent);
		RefactoringStatus status= refactoring.checkAllConditions(new NullProgressMonitor());
		assertFalse(status.toString(), status.hasError());

		CompositeChange root= (CompositeChange) refactoring.createChange(null);
		assertEquals(2, root.getChildren().length);

		CoordinatedCleanUpChange atomic= findCoordinated(root);
		assertEquals(List.of("candidate-a"), atomic.getCandidateIds()); //$NON-NLS-1$
		assertEquals(Set.of(fixture.first(), fixture.second()), Set.copyOf(atomic.getCompilationUnits()));
		assertEquals(2, atomic.getChanges().length);
		assertEquals("Convert the coordinated API", atomic.getName()); //$NON-NLS-1$
		assertTrue(atomic.getDescription().contains("all affected source files")); //$NON-NLS-1$

		Change independentChange= findIndependent(root);
		assertTrue(independentChange instanceof TextEditBasedChange);
		assertEquals(fixture.independent(), independentChange.getAdapter(ICompilationUnit.class));

		atomic.setEnabled(false);
		for (Change child : atomic.getChanges()) {
			assertFalse(child.isEnabled());
		}
		assertTrue(independentChange.isEnabled());

		atomic.setEnabled(true);
		for (Change child : atomic.getChanges()) {
			assertTrue(child.isEnabled());
		}
	}

	@Test
	public void testDisjointCandidatesFromOneCleanupRemainIndependentlySelectable() throws Exception {
		Fixture fixture= createFixture();
		DisjointCoordinatedCleanUp cleanUp= new DisjointCoordinatedCleanUp(
				new Candidate("candidate-b", "Second migration", fixture.second(), "// second\n"), //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
				new Candidate("candidate-a", "First migration", fixture.first(), "// first\n")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$

		CleanUpRefactoring refactoring= createRefactoring(List.of(fixture.second()), cleanUp);
		assertFalse(refactoring.checkAllConditions(new NullProgressMonitor()).hasError());

		CompositeChange root= (CompositeChange) refactoring.createChange(null);
		assertEquals(2, root.getChildren().length);

		CoordinatedCleanUpChange first= (CoordinatedCleanUpChange)root.getChildren()[0];
		CoordinatedCleanUpChange second= (CoordinatedCleanUpChange)root.getChildren()[1];
		assertEquals(List.of("candidate-a"), first.getCandidateIds()); //$NON-NLS-1$
		assertEquals(List.of("candidate-b"), second.getCandidateIds()); //$NON-NLS-1$
		first.setEnabled(false);
		assertFalse(first.isEnabled());
		assertTrue(second.isEnabled());
	}

	@Test
	public void testCoordinatedFilesFollowPreviewOrderRatherThanChangeOrder() throws Exception {
		Fixture fixture= createFixture();
		CoordinatedScopeCleanUp coordinated= new CoordinatedScopeCleanUp("candidate-a", //$NON-NLS-1$
				"Convert the coordinated API", "// coordinated\n", false, fixture.second(), fixture.first()); //$NON-NLS-1$ //$NON-NLS-2$

		CleanUpRefactoring refactoring= createRefactoring(List.of(fixture.first()), coordinated);
		assertFalse(refactoring.checkAllConditions(new NullProgressMonitor()).hasError());

		CoordinatedCleanUpChange atomic= findCoordinated((CompositeChange) refactoring.createChange(null));
		assertEquals(List.of(fixture.second(), fixture.first()), atomic.getCompilationUnits());
		assertEquals(List.of(fixture.second(), fixture.first()),
				java.util.Arrays.stream(atomic.getChanges())
						.map(change -> change.getAdapter(ICompilationUnit.class))
						.toList());
	}

	@Test
	public void testOverlappingCandidatesAreMergedIntoOneSafeSelectionUnit() throws Exception {
		Fixture fixture= createFixture();
		CoordinatedScopeCleanUp firstCandidate= new CoordinatedScopeCleanUp("candidate-a", //$NON-NLS-1$
				"First coordinated migration", "// first\n", false, fixture.first(), fixture.second()); //$NON-NLS-1$ //$NON-NLS-2$
		CoordinatedScopeCleanUp secondCandidate= new CoordinatedScopeCleanUp("candidate-b", //$NON-NLS-1$
				"Second coordinated migration", "\n// second", true, fixture.first()); //$NON-NLS-1$ //$NON-NLS-2$

		CleanUpRefactoring refactoring= createRefactoring(List.of(fixture.first()), firstCandidate, secondCandidate);
		assertFalse(refactoring.checkAllConditions(new NullProgressMonitor()).hasError());

		CompositeChange root= (CompositeChange) refactoring.createChange(null);
		assertEquals(1, root.getChildren().length);
		CoordinatedCleanUpChange atomic= findCoordinated(root);
		assertEquals(Set.of("candidate-a", "candidate-b"), Set.copyOf(atomic.getCandidateIds())); //$NON-NLS-1$ //$NON-NLS-2$
		assertEquals(Set.of(fixture.first(), fixture.second()), Set.copyOf(atomic.getCompilationUnits()));
	}

	@Test
	public void testModuleDependenciesCloseTransitivelyAndPreserveMergedPreviewOrder() throws Exception {
		IPackageFragment pack= fSourceFolder.createPackageFragment("test1", false, null); //$NON-NLS-1$
		ICompilationUnit first= createUnit(pack, "A"); //$NON-NLS-1$
		ICompilationUnit second= createUnit(pack, "B"); //$NON-NLS-1$
		ICompilationUnit third= createUnit(pack, "C"); //$NON-NLS-1$
		ICompilationUnit link= createUnit(pack, "Link"); //$NON-NLS-1$
		ICompilationUnit ordinaryFirst= createUnit(pack, "OrdinaryA"); //$NON-NLS-1$
		ICompilationUnit ordinarySecond= createUnit(pack, "OrdinaryB"); //$NON-NLS-1$
		ICompilationUnit independent= createUnit(pack, "Unrelated"); //$NON-NLS-1$
		ICompilationUnit firstModule= createUnit(pack, "DescriptorA"); //$NON-NLS-1$
		ICompilationUnit secondModule= createUnit(pack, "DescriptorB"); //$NON-NLS-1$
		ICompilationUnit thirdModule= createUnit(pack, "DescriptorC"); //$NON-NLS-1$
		List<ICompilationUnit> selected= List.of(first, second, third, link, ordinaryFirst, ordinarySecond, independent);
		Map<ICompilationUnit, String> original= new HashMap<>();
		for (ICompilationUnit unit : List.of(first, second, third, link, ordinaryFirst, ordinarySecond,
				independent, firstModule, secondModule, thirdModule)) {
			original.put(unit, unit.getSource());
		}
		Map<ICompilationUnit, Set<ICompilationUnit>> sources= Map.of(
				firstModule, Set.of(first, ordinaryFirst),
				secondModule, Set.of(second, link, ordinarySecond),
				thirdModule, Set.of(third, link));
		Map<String, ?> firstPreview= Map.of(
				"id", "a", "name", "Shared migration", "description", "First description", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
				"compilationUnits", List.of(first), "details", List.of("First detail")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
		Map<String, ?> secondPreview= Map.of(
				"id", "b", "name", "Shared migration", "description", "Second description", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
				"compilationUnits", List.of(second), "details", List.of("Second detail")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
		Map<String, ?> bridgePreview= Map.of(
				"id", "c", "name", "Bridge migration", "description", "Bridge description", //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$ //$NON-NLS-6$
				"compilationUnits", List.of(third, first), "details", List.of("Bridge detail")); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
		for (List<ICompilationUnit> moduleOrder : List.of(
				List.of(firstModule, secondModule, thirdModule), List.of(thirdModule, secondModule, firstModule))) {
			Map<ICompilationUnit, Set<ICompilationUnit>> orderedSources= new LinkedHashMap<>();
			for (ICompilationUnit module : moduleOrder) {
				orderedSources.put(module, sources.get(module));
			}
			for (boolean mergeCandidates : new boolean[] { false, true }) {
				List<Map<String, ?>> previews= mergeCandidates
						? List.of(firstPreview, secondPreview, bridgePreview) : List.of(firstPreview, secondPreview);
				CleanUpRefactoring refactoring= createRefactoring(selected,
						new ModuleDependencyCleanUp(orderedSources, previews));
				RefactoringStatus status= refactoring.checkAllConditions(new NullProgressMonitor());
				assertFalse(status.toString(), status.hasError());
				CompositeChange root= (CompositeChange) refactoring.createChange(null);
				try {
					List<CoordinatedCleanUpChange> components= Arrays.stream(root.getChildren())
							.filter(CoordinatedCleanUpChange.class::isInstance)
							.map(CoordinatedCleanUpChange.class::cast).toList();
					assertEquals(mergeCandidates ? 2 : 3, root.getChildren().length);
					assertEquals(mergeCandidates ? 1 : 2, components.size());
					CoordinatedCleanUpChange firstComponent= components.get(0);
					if (mergeCandidates) {
						assertEquals(List.of("a", "c", "b"), firstComponent.getCandidateIds()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
						assertEquals("Coordinated cleanup changes: Shared migration, Bridge migration", firstComponent.getName()); //$NON-NLS-1$
						assertEquals(String.join(System.lineSeparator(), "First description", "Bridge description", //$NON-NLS-1$ //$NON-NLS-2$
								"Second description"), firstComponent.getDescription()); //$NON-NLS-1$
						assertEquals(List.of("First detail", "Bridge detail", "Second detail"), firstComponent.getSafetyDetails()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
						assertEquals(List.of(first, firstModule, ordinaryFirst, third, thirdModule, link,
								secondModule, second, ordinarySecond), firstComponent.getCompilationUnits());
					} else {
						assertEquals(List.of("a"), firstComponent.getCandidateIds()); //$NON-NLS-1$
						assertEquals(List.of(first, firstModule, ordinaryFirst), firstComponent.getCompilationUnits());
						CoordinatedCleanUpChange secondComponent= components.get(1);
						assertEquals(List.of("b"), secondComponent.getCandidateIds()); //$NON-NLS-1$
						assertEquals("Shared migration", secondComponent.getName()); //$NON-NLS-1$
						assertEquals("Second description", secondComponent.getDescription()); //$NON-NLS-1$
						assertEquals(List.of("Second detail"), secondComponent.getSafetyDetails()); //$NON-NLS-1$
						assertEquals(List.of(second, secondModule, link, ordinarySecond, thirdModule, third),
								secondComponent.getCompilationUnits());
					}
					Change independentChange= findIndependent(root);
					assertEquals(independent, independentChange.getAdapter(ICompilationUnit.class));
					for (CoordinatedCleanUpChange component : components) {
						assertEquals(component.getCompilationUnits(), Arrays.stream(component.getChanges())
								.map(change -> change.getAdapter(ICompilationUnit.class)).toList());
						component.setEnabled(false);
						assertTrue(independentChange.isEnabled());
						component.setEnabled(true);
					}
					for (Map.Entry<ICompilationUnit, String> entry : original.entrySet()) {
						assertEquals(entry.getValue(), entry.getKey().getSource());
					}
				} finally {
					root.dispose();
				}
			}
		}
	}

	@Test
	public void testBlankCandidateNamesFailWithProviderDiagnosticBeforeChanges() throws Exception {
		Fixture fixture= createFixture();
		for (String name : List.of("", " \t\n")) { //$NON-NLS-1$ //$NON-NLS-2$
			PreviewMetadataCleanUp cleanUp= new PreviewMetadataCleanUp(fixture.first(), Map.of(
					"id", "candidate-a", //$NON-NLS-1$ //$NON-NLS-2$
					"name", name, //$NON-NLS-1$
					"compilationUnits", List.of(fixture.first()))); //$NON-NLS-1$
			CleanUpRefactoring refactoring= createRefactoring(List.of(fixture.first()), cleanUp);
			try {
				refactoring.checkAllConditions(new NullProgressMonitor());
				fail("A blank candidate name must be rejected during provider validation"); //$NON-NLS-1$
			} catch (CoreException expected) {
				String message= expected.getStatus().getMessage();
				assertTrue(message, message.contains("Invalid coordinated cleanup preview provider")); //$NON-NLS-1$
				assertTrue(message, message.contains(PreviewMetadataCleanUp.class.getName()));
				assertTrue(message, message.contains("non-blank")); //$NON-NLS-1$
				assertTrue(message, message.contains("name")); //$NON-NLS-1$
			}
			assertEquals(fixture.firstSource(), fixture.first().getSource());
			assertEquals(fixture.secondSource(), fixture.second().getSource());
		}
	}

	@Test
	public void testMissingAndNullCandidateNamesUseIdWithEmptyDescription() throws Exception {
		Fixture fixture= createFixture();
		for (boolean includeNullName : new boolean[] { false, true }) {
			Map<String, Object> metadata= new HashMap<>(Map.of(
					"id", "candidate-a", //$NON-NLS-1$ //$NON-NLS-2$
					"description", "", //$NON-NLS-1$ //$NON-NLS-2$
					"compilationUnits", List.of(fixture.first()))); //$NON-NLS-1$
			if (includeNullName) {
				metadata.put("name", null); //$NON-NLS-1$
			}
			CleanUpRefactoring refactoring= createRefactoring(List.of(fixture.first()),
					new PreviewMetadataCleanUp(fixture.first(), metadata));
			assertFalse(refactoring.checkAllConditions(new NullProgressMonitor()).hasError());
			CompositeChange root= (CompositeChange) refactoring.createChange(null);
			try {
				CoordinatedCleanUpChange atomic= findCoordinated(root);
				assertEquals("candidate-a", atomic.getName()); //$NON-NLS-1$
				assertEquals("", atomic.getDescription()); //$NON-NLS-1$
				assertEquals(1, atomic.getChanges().length);
				CompilationUnitChange fileChange= (CompilationUnitChange) atomic.getChanges()[0];
				assertEquals("// metadata\n" + fixture.firstSource(), //$NON-NLS-1$
						fileChange.getPreviewContent(new NullProgressMonitor()));
				assertEquals(fixture.firstSource(), fixture.first().getSource());
			} finally {
				root.dispose();
			}
		}
	}

	@Test
	public void testRepeatedCleanupMergesPreserveCompleteCategoriesInCoordinatedChange() throws Exception {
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
				"// leading\n", _ -> 0, leadingCategories); //$NON-NLS-1$
		CategorizedInsertCleanUp type= new CategorizedInsertCleanUp("Type comment", //$NON-NLS-1$
				"// type\n", source -> source.indexOf("public class "), typeCategories); //$NON-NLS-1$ //$NON-NLS-2$
		CategorizedInsertCleanUp trailing= new CategorizedInsertCleanUp("Trailing comment", //$NON-NLS-1$
				"// trailing\n", String::length, trailingCategories); //$NON-NLS-1$

		CleanUpRefactoring refactoring= new CleanUpRefactoring();
		refactoring.addCompilationUnit(first);
		refactoring.addCleanUp(new CategoryScopeCleanUp(first, second));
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
			assertEquals(1, root.getChildren().length);
			assertTrue(root.getChildren()[0] instanceof CoordinatedCleanUpChange);
			CoordinatedCleanUpChange coordinated= (CoordinatedCleanUpChange) root.getChildren()[0];
			assertEquals(Set.of(first, second), Set.copyOf(coordinated.getCompilationUnits()));
			assertEquals(2, coordinated.getChanges().length);
			Set<ICompilationUnit> changedUnits= new HashSet<>();
			for (Change child : coordinated.getChanges()) {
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

	private Fixture createFixture() throws Exception {
		IPackageFragment pack= fSourceFolder.createPackageFragment("test1", false, null); //$NON-NLS-1$
		String firstSource= "package test1;\npublic class First {}\n"; //$NON-NLS-1$
		String secondSource= "package test1;\npublic class Second {}\n"; //$NON-NLS-1$
		String independentSource= "package test1;\npublic class Independent {}\n"; //$NON-NLS-1$
		ICompilationUnit first= pack.createCompilationUnit("First.java", firstSource, false, null); //$NON-NLS-1$
		ICompilationUnit second= pack.createCompilationUnit("Second.java", secondSource, false, null); //$NON-NLS-1$
		ICompilationUnit independent= pack.createCompilationUnit("Independent.java", independentSource, false, null); //$NON-NLS-1$
		return new Fixture(first, second, independent, firstSource, secondSource);
	}

	private static ICompilationUnit createUnit(IPackageFragment pack, String name) throws Exception {
		return pack.createCompilationUnit(name + ".java", "package test1;\npublic class " + name + " {}\n", false, null); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
	}

	private static CleanUpRefactoring createRefactoring(List<ICompilationUnit> initialUnits,
			AbstractCleanUp... cleanUps) {
		CleanUpRefactoring refactoring= new CleanUpRefactoring();
		for (ICompilationUnit unit : initialUnits) {
			refactoring.addCompilationUnit(unit);
		}
		for (AbstractCleanUp cleanUp : cleanUps) {
			refactoring.addCleanUp(cleanUp);
		}
		return refactoring;
	}

	private static void assertScopeContext(IJavaProject project, Collection<ICompilationUnit> currentScope,
			IProgressMonitor monitor) {
		assertNotNull(monitor);
		assertFalse(monitor.isCanceled());
		assertFalse(currentScope.isEmpty());
		assertEquals(currentScope.size(), Set.copyOf(currentScope).size());
		assertProjectUnits(project, currentScope);
	}

	private static void assertProjectUnits(IJavaProject project, Collection<ICompilationUnit> units) {
		for (ICompilationUnit unit : units) {
			assertTrue(unit.exists());
			assertEquals(project, unit.getJavaProject());
		}
	}

	private static CoordinatedCleanUpChange findCoordinated(CompositeChange root) {
		for (Change child : root.getChildren()) {
			if (child instanceof CoordinatedCleanUpChange coordinated) {
				return coordinated;
			}
		}
		throw new AssertionError("No coordinated cleanup change found"); //$NON-NLS-1$
	}

	private static Change findIndependent(CompositeChange root) {
		for (Change child : root.getChildren()) {
			if (!(child instanceof CoordinatedCleanUpChange)) {
				return child;
			}
		}
		throw new AssertionError("No independent cleanup change found"); //$NON-NLS-1$
	}

	private record Fixture(ICompilationUnit first, ICompilationUnit second, ICompilationUnit independent,
			String firstSource, String secondSource) {
	}

	public static final class CoordinatedScopeCleanUp extends AbstractCleanUp {
		private final String id;
		private final String name;
		private final String insertedText;
		private final boolean append;
		private final List<ICompilationUnit> affectedUnits;

		CoordinatedScopeCleanUp(String id, String name, String insertedText, boolean append,
				ICompilationUnit... affectedUnits) {
			this.id= id;
			this.name= name;
			this.insertedText= insertedText;
			this.append= append;
			this.affectedUnits= List.of(affectedUnits);
		}

		public Collection<ICompilationUnit> expandCleanUpScope(IJavaProject project,
				Collection<ICompilationUnit> currentScope, IProgressMonitor monitor) {
			assertScopeContext(project, currentScope, monitor);
			return affectedUnits;
		}

		public Map<String, ?> getCoordinatedCleanUpPreview(IJavaProject project) {
			assertProjectUnits(project, affectedUnits);
			return Map.of(
					"id", id, //$NON-NLS-1$
					"name", name, //$NON-NLS-1$
					"description", "This migration is valid only when all affected source files are applied together.", //$NON-NLS-1$ //$NON-NLS-2$
					"compilationUnits", affectedUnits, //$NON-NLS-1$
					"details", List.of("All affected declarations and references were resolved.")); //$NON-NLS-1$ //$NON-NLS-2$
		}

		@Override
		public ICleanUpFix createFix(CleanUpContext context) throws CoreException {
			ICompilationUnit unit= context.getCompilationUnit().getPrimary();
			if (!affectedUnits.contains(unit)) {
				return null;
			}
			int offset= append ? unit.getSource().length() : 0;
			return _ -> {
				CompilationUnitChange change= new CompilationUnitChange(name, unit);
				MultiTextEdit root= new MultiTextEdit();
				InsertEdit edit= new InsertEdit(offset, insertedText);
				root.addChild(edit);
				change.setEdit(root);
				change.addTextEditGroup(new TextEditGroup(name, edit));
				return change;
			};
		}
	}

	private record Candidate(String id, String name, ICompilationUnit unit, String text) {
	}

	public static final class ModuleDependencyCleanUp extends ImportsCleanUp {
		private final Map<ICompilationUnit, Set<ICompilationUnit>> moduleSources;
		private final List<Map<String, ?>> previews;

		ModuleDependencyCleanUp(Map<ICompilationUnit, Set<ICompilationUnit>> moduleSources,
				List<Map<String, ?>> previews) {
			super(Map.of());
			this.moduleSources= moduleSources;
			this.previews= previews;
		}

		public List<Map<String, ?>> getCoordinatedCleanUpPreview(IJavaProject project) {
			assertProjectUnits(project, moduleSources.keySet());
			return previews;
		}

		@Override
		public ICleanUpFix createFix(CleanUpContext context) {
			ICompilationUnit unit= context.getCompilationUnit().getPrimary();
			return moduleSources.containsKey(unit) ? null
					: new TextEditFix(new InsertEdit(0, "// source\n"), unit, "Source cleanup"); //$NON-NLS-1$ //$NON-NLS-2$
		}

		@Override
		public List<CompilationUnitChange> createModuleChanges() throws CoreException {
			// Supply several descriptor dependencies without requiring a multi-project metadata provider.
			List<CompilationUnitChange> changes= new ArrayList<>();
			for (ICompilationUnit module : moduleSources.keySet()) {
				changes.add(new TextEditFix(new InsertEdit(0, "// descriptor\n"), module, //$NON-NLS-1$
						"Descriptor cleanup").createChange(new NullProgressMonitor())); //$NON-NLS-1$
			}
			return changes;
		}

		@Override
		public Set<ICompilationUnit> getModuleChangeSources(ICompilationUnit module) {
			return moduleSources.getOrDefault(module, Set.of());
		}
	}

	public static final class PreviewMetadataCleanUp extends AbstractCleanUp {
		private final ICompilationUnit unit;
		private final Map<String, ?> metadata;

		PreviewMetadataCleanUp(ICompilationUnit unit, Map<String, ?> metadata) {
			this.unit= unit;
			this.metadata= metadata;
		}

		public Map<String, ?> getCoordinatedCleanUpPreview(IJavaProject project) {
			assertEquals(project, unit.getJavaProject());
			return metadata;
		}

		@Override
		public ICleanUpFix createFix(CleanUpContext context) {
			if (!unit.equals(context.getCompilationUnit().getPrimary())) {
				return null;
			}
			return new TextEditFix(new InsertEdit(0, "// metadata\n"), unit, "Metadata cleanup"); //$NON-NLS-1$ //$NON-NLS-2$
		}
	}

	public static final class DisjointCoordinatedCleanUp extends AbstractCleanUp {
		private final List<Candidate> candidates;

		DisjointCoordinatedCleanUp(Candidate... candidates) {
			this.candidates= List.of(candidates);
		}

		public Collection<ICompilationUnit> expandCleanUpScope(IJavaProject project,
				Collection<ICompilationUnit> currentScope, IProgressMonitor monitor) {
			assertScopeContext(project, currentScope, monitor);
			return candidates.stream().map(Candidate::unit).toList();
		}

		public Collection<Map<String, ?>> getCoordinatedCleanUpPreview(IJavaProject project) {
			assertProjectUnits(project, candidates.stream().map(Candidate::unit).toList());
			return candidates.stream().<Map<String, ?>>map(candidate -> Map.<String, Object>of(
					"id", candidate.id(), //$NON-NLS-1$
					"name", candidate.name(), //$NON-NLS-1$
					"description", "One independently selectable coordinated candidate.", //$NON-NLS-1$ //$NON-NLS-2$
					"compilationUnits", List.of(candidate.unit()), //$NON-NLS-1$
					"details", List.of("The candidate scope is closed."))) //$NON-NLS-1$ //$NON-NLS-2$
					.toList();
		}

		@Override
		public ICleanUpFix createFix(CleanUpContext context) {
			ICompilationUnit unit= context.getCompilationUnit().getPrimary();
			Candidate candidate= candidates.stream().filter(value -> value.unit().equals(unit)).findFirst().orElse(null);
			if (candidate == null) {
				return null;
			}
			return _ -> {
				CompilationUnitChange change= new CompilationUnitChange(candidate.name(), unit);
				MultiTextEdit root= new MultiTextEdit();
				root.addChild(new InsertEdit(0, candidate.text()));
				change.setEdit(root);
				return change;
			};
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
			return _ -> {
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

	public static final class CategoryScopeCleanUp extends AbstractCleanUp {
		private final List<ICompilationUnit> affectedUnits;

		CategoryScopeCleanUp(ICompilationUnit... affectedUnits) {
			this.affectedUnits= List.of(affectedUnits);
		}

		public Collection<ICompilationUnit> expandCleanUpScope(IJavaProject project,
				Collection<ICompilationUnit> currentScope, IProgressMonitor monitor) {
			assertScopeContext(project, currentScope, monitor);
			return affectedUnits;
		}

		public Map<String, ?> getCoordinatedCleanUpPreview(IJavaProject project) {
			assertProjectUnits(project, affectedUnits);
			return Map.of(
					"id", "categorized-candidate", //$NON-NLS-1$ //$NON-NLS-2$
					"name", "Categorized migration", //$NON-NLS-1$ //$NON-NLS-2$
					"description", "Keep all categorized source changes together.", //$NON-NLS-1$ //$NON-NLS-2$
					"compilationUnits", affectedUnits); //$NON-NLS-1$
		}

		@Override
		public ICleanUpFix createFix(CleanUpContext context) {
			return null;
		}
	}

	private static final class IndependentFileCleanUp extends AbstractCleanUp {
		private final ICompilationUnit affectedUnit;

		IndependentFileCleanUp(ICompilationUnit affectedUnit) {
			this.affectedUnit= affectedUnit;
		}

		@Override
		public ICleanUpFix createFix(CleanUpContext context) {
			ICompilationUnit unit= context.getCompilationUnit().getPrimary();
			if (!affectedUnit.equals(unit)) {
				return null;
			}
			return _ -> {
				CompilationUnitChange change= new CompilationUnitChange("Independent local cleanup", unit); //$NON-NLS-1$
				MultiTextEdit root= new MultiTextEdit();
				root.addChild(new InsertEdit(0, "// independent\n")); //$NON-NLS-1$
				change.setEdit(root);
				return change;
			};
		}
	}
}
