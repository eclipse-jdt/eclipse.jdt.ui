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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import org.eclipse.jdt.testplugin.JavaProjectHelper;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.NullProgressMonitor;

import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.eclipse.ltk.core.refactoring.TextEditBasedChange;
import org.eclipse.ltk.core.refactoring.TextEditBasedChangeGroup;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.formatter.DefaultCodeFormatterConstants;

import org.eclipse.jdt.internal.corext.dom.IASTSharedValues;
import org.eclipse.jdt.internal.corext.fix.CleanUpConstants;
import org.eclipse.jdt.internal.corext.fix.CleanUpRefactoring;
import org.eclipse.jdt.internal.corext.fix.CoordinatedCleanUpChange;

import org.eclipse.jdt.ui.cleanup.CleanUpOptions;
import org.eclipse.jdt.ui.tests.core.rules.Java1d8ProjectTestSetup;
import org.eclipse.jdt.ui.tests.util.TestUtils;

import org.eclipse.jdt.internal.ui.fix.StaticInnerClassCleanUpCore;

/** Exercises coordinated cleanup with a real declaration and its external construction sites. */
public class StaticInnerClassMultifileCleanUpTest extends QuickFixTest {

	private static final String CATALOG_SOURCE= """
			package test1;

			import java.util.ArrayList;
			import java.util.List;

			final class Catalog {
			    private final List<Entry> entries = new ArrayList<>();

			    final class Entry {}

			    void add(Entry entry) {
			        entries.add(entry);
			    }
			}
			""";

	private static final String USAGE_SOURCE= """
			package test1;

			final class Usage {
			    void addEntry() {
			        final Catalog catalog = new Catalog();
			        catalog.add(catalog.new Entry());
			    }
			}
			""";

	@Rule
	public Java1d8ProjectTestSetup projectSetup= new Java1d8ProjectTestSetup();

	private IJavaProject fProject;
	private IPackageFragmentRoot fSourceFolder;
	private Map<String, String> fOriginalOptions;

	@Before
	public void setUp() throws Exception {
		fProject= projectSetup.getProject();
		fOriginalOptions= fProject.getOptions(false);
		Map<String, String> options= fProject.getOptions(true);
		// Check optional diagnostics too, including a qualifier becoming an unused local.
		options.replaceAll((key, value) -> key.startsWith(JavaCore.PLUGIN_ID + ".compiler.problem.") //$NON-NLS-1$
				&& JavaCore.IGNORE.equals(value) ? JavaCore.WARNING : value);
		options.put(JavaCore.COMPILER_PB_SUPPRESS_WARNINGS, JavaCore.DISABLED);
		options.put(DefaultCodeFormatterConstants.FORMATTER_TAB_CHAR, JavaCore.SPACE);
		options.put(DefaultCodeFormatterConstants.FORMATTER_TAB_SIZE, "4"); //$NON-NLS-1$
		fProject.setOptions(options);
		fSourceFolder= JavaProjectHelper.addSourceContainer(fProject, "src"); //$NON-NLS-1$
	}

	@After
	public void tearDown() throws Exception {
		fProject.setOptions(fOriginalOptions);
		JavaProjectHelper.clear(fProject, projectSetup.getDefaultClasspath());
	}

	@Test
	public void testOwnerSelectionDiscoversCallerAndAppliesAndUndoesCompleteChange() throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE, USAGE_SOURCE);
		IPackageFragment pack= (IPackageFragment) fixture.owner().getParent();
		ICompilationUnit unrelated= pack.createCompilationUnit("Unrelated.java",
				"package test1;\nfinal class Unrelated {}\n", false, null); //$NON-NLS-1$ //$NON-NLS-2$
		String unrelatedSource= unrelated.getSource();

		assertCompleteChangeAndUndo(fixture, List.of(fixture.owner()));
		assertEquals(unrelatedSource, unrelated.getSource());
	}

	@Test
	public void testOrdinaryReferenceOnlyFileRemainsOutsideTheChangedPreviewGroup() throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE, USAGE_SOURCE);
		IPackageFragment pack= (IPackageFragment) fixture.owner().getParent();
		String referenceSource= """
				package test1;

				final class References {
				    Catalog.Entry existing;
				}
				""";
		ICompilationUnit reference= pack.createCompilationUnit("References.java", referenceSource, false, null); //$NON-NLS-1$
		assertCompleteChangeAndUndo(fixture, List.of(fixture.owner()),
				CATALOG_SOURCE.replace("final class Entry", "static final class Entry"), //$NON-NLS-1$ //$NON-NLS-2$
				USAGE_SOURCE.replace("catalog.new Entry()", "new Catalog.Entry()"), reference); //$NON-NLS-1$ //$NON-NLS-2$
	}

	@Test
	public void testSelectingBothFilesHasOneCoordinatedChange() throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE, USAGE_SOURCE);
		assertCompleteChangeAndUndo(fixture, List.of(fixture.client(), fixture.owner()));
	}

	@Test
	public void testSeparateTopLevelTypesInOneFileApplyAndUndoAsOneCandidate() throws Exception {
		ICompilationUnit unit= createSingleFileFixture();
		String original= unit.getSource();
		String expected= original.replace("final class Entry", "static final class Entry") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("catalog.new Entry()", "new Catalog.Entry()"); //$NON-NLS-1$ //$NON-NLS-2$
		Map<ICompilationUnit, List<String>> before= Map.of(unit, warnings(unit));
		CompositeChange change= createChange(List.of(unit));
		Change undo= null;
		try {
			TextEditBasedChange fileChange= onlySingleFileChange(change, unit);
			assertEquals(expected, fileChange.getPreviewContent(new NullProgressMonitor()));
			assertEquals(original, unit.getSource());
			change.initializeValidationData(new NullProgressMonitor());
			RefactoringStatus validity= change.isValid(new NullProgressMonitor());
			assertFalse(validity.toString(), validity.hasError());
			undo= change.perform(new NullProgressMonitor());
			assertNotNull(undo);
			assertEquals(expected, unit.getSource());
			assertNoNewWarnings(before, Map.of(unit, warnings(unit)));

			undo.initializeValidationData(new NullProgressMonitor());
			RefactoringStatus undoValidity= undo.isValid(new NullProgressMonitor());
			assertFalse(undoValidity.toString(), undoValidity.hasError());
			Change redo= undo.perform(new NullProgressMonitor());
			if (redo != null) {
				redo.dispose();
			}
			assertEquals(original, unit.getSource());
			assertEquals(before.get(unit), warnings(unit));
		} finally {
			if (undo != null) {
				undo.dispose();
			}
			change.dispose();
		}
	}

	@Test
	public void testDisablingEitherDependentEditGroupInOneFileRejectsBeforeMutation() throws Exception {
		ICompilationUnit unit= createSingleFileFixture();
		String original= unit.getSource();
		List<String> before= warnings(unit);
		List<String> partialPreviews= new ArrayList<>();
		for (int disabled= 0; disabled < 2; disabled++) {
			CompositeChange change= createChange(List.of(unit));
			try {
				TextEditBasedChange fileChange= onlySingleFileChange(change, unit);
				change.initializeValidationData(new NullProgressMonitor());
				TextEditBasedChangeGroup[] groups= fileChange.getChangeGroups();
				groups[disabled].setEnabled(false);
				assertTrue(groups[1 - disabled].isEnabled());
				partialPreviews.add(fileChange.getPreviewContent(new NullProgressMonitor()));
				RefactoringStatus validity= change.getChildren()[0].isValid(new NullProgressMonitor());
				assertTrue(validity.toString(), validity.hasFatalError());
				try {
					change.perform(new NullProgressMonitor());
					fail("A declaration or construction edit alone must not modify the source file"); //$NON-NLS-1$
				} catch (CoreException expected) {
					assertFalse(expected.getStatus().isOK());
				}
				assertEquals(original, unit.getSource());
				assertEquals(before, warnings(unit));
			} finally {
				change.dispose();
			}
		}
		assertEquals(Set.of(
				original.replace("final class Entry", "static final class Entry"), //$NON-NLS-1$ //$NON-NLS-2$
				original.replace("catalog.new Entry()", "new Catalog.Entry()")), Set.copyOf(partialPreviews)); //$NON-NLS-1$ //$NON-NLS-2$
	}

	@Test
	public void testUnusedMemberImportIsRemovedWithTheExternalCreation() throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE, USAGE_SOURCE.replace("package test1;\n", //$NON-NLS-1$
				"package test1;\n\nimport test1.Catalog.Entry;\n")); //$NON-NLS-1$
		assertCompleteChangeAndUndo(fixture, List.of(fixture.owner()),
				USAGE_SOURCE.replace("catalog.new Entry()", "new Catalog.Entry()")); //$NON-NLS-1$ //$NON-NLS-2$
	}

	@Test
	public void testMemberImportUsedElsewhereIsPreserved() throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE, """
				package test1;

				import test1.Catalog.Entry;

				final class Usage {
				    Entry addEntry() {
				        final Catalog catalog = new Catalog();
				        Entry entry = catalog.new Entry();
				        catalog.add(entry);
				        return entry;
				    }
				}
				""");
		assertCompleteChangeAndUndo(fixture, List.of(fixture.owner()));
	}

	@Test
	public void testCrossPackageNameCollisionUsesTheQualifiedEnclosingType() throws Exception {
		String ownerSource= CATALOG_SOURCE.replace("final class Catalog", "public final class Catalog") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("final class Entry", "public final class Entry") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("void add(Entry entry)", "public void add(Entry entry)"); //$NON-NLS-1$ //$NON-NLS-2$
		String clientSource= """
				package test2;

				final class Usage {
				    static final class Catalog {}

				    void addEntry() {
				        final test1.Catalog catalog = new test1.Catalog();
				        catalog.add(catalog.new Entry());
				    }
				}
				""";
		IPackageFragment ownerPackage= fSourceFolder.createPackageFragment("test1", false, null); //$NON-NLS-1$
		ICompilationUnit owner= ownerPackage.createCompilationUnit("Catalog.java", ownerSource, false, null); //$NON-NLS-1$
		IPackageFragment clientPackage= fSourceFolder.createPackageFragment("test2", false, null); //$NON-NLS-1$
		ICompilationUnit client= clientPackage.createCompilationUnit("Usage.java", clientSource, false, null); //$NON-NLS-1$
		Fixture fixture= new Fixture(owner, client, ownerSource, clientSource);
		assertCompleteChangeAndUndo(fixture, List.of(owner),
				clientSource.replace("catalog.new Entry()", "new test1.Catalog.Entry()")); //$NON-NLS-1$ //$NON-NLS-2$
	}

	@Test
	public void testThisQualifiedAndExternalCreationsAreChangedTogether() throws Exception {
		String ownerSource= CATALOG_SOURCE.replace("entries.add(entry);", //$NON-NLS-1$
				"entries.add(entry);\n        entries.add(this.new Entry());"); //$NON-NLS-1$
		Fixture fixture= createFixture(ownerSource, USAGE_SOURCE);
		String expectedOwner= ownerSource.replace("final class Entry", "static final class Entry") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("this.new Entry()", "new Catalog.Entry()"); //$NON-NLS-1$ //$NON-NLS-2$
		String expectedClient= USAGE_SOURCE.replace("catalog.new Entry()", "new Catalog.Entry()"); //$NON-NLS-1$ //$NON-NLS-2$
		assertCompleteChangeAndUndo(fixture, List.of(fixture.owner()), expectedOwner, expectedClient);
	}

	@Test
	public void testDisablingOneFileRejectsTheWholeChangeBeforeMutation() throws Exception {
		assertPartialSelectionRejected(false);
	}

	@Test
	public void testDisablingOneEditGroupRejectsTheWholeChangeBeforeMutation() throws Exception {
		assertPartialSelectionRejected(true);
	}

	@Test
	public void testNullableParameterQualifierKeepsTheWholeCandidateUnchanged() throws Exception {
		assertUnchanged(CATALOG_SOURCE, """
				package test1;

				final class Usage {
				    void addEntry(Catalog catalog) {
				        catalog.add(catalog.new Entry());
				    }
				}
				""");
	}

	@Test
	public void testFactoryQualifierKeepsTheWholeCandidateUnchanged() throws Exception {
		assertUnchanged(CATALOG_SOURCE, """
				package test1;

				final class Usage {
				    private Catalog createCatalog() {
				        return new Catalog();
				    }

				    Catalog.Entry createEntry() {
				        return createCatalog().new Entry();
				    }
				}
				""");
	}

	@Test
	public void testReassignedLocalQualifierKeepsTheWholeCandidateUnchanged() throws Exception {
		assertUnchanged(CATALOG_SOURCE, """
				package test1;

				final class Usage {
				    void addEntry() {
				        Catalog catalog = new Catalog();
				        catalog = new Catalog();
				        catalog.add(catalog.new Entry());
				    }
				}
				""");
	}

	@Test
	public void testQualifierThatWouldBecomeUnusedKeepsTheWholeCandidateUnchanged() throws Exception {
		assertUnchanged(CATALOG_SOURCE, """
				package test1;

				final class Usage {
				    Catalog.Entry createEntry() {
				        final Catalog catalog = new Catalog();
				        return catalog.new Entry();
				    }
				}
				""");
	}

	@Test
	public void testAnnotatedEnclosingTypeInTheClientKeepsTheCandidateUnchanged() throws Exception {
		String annotatedDeclaration= """
				@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)
				@interface Mark {}

				final class Usage {
				    @Mark Catalog.Entry existing;
				""".stripTrailing();
		assertUnchanged(CATALOG_SOURCE, USAGE_SOURCE.replace("final class Usage {", annotatedDeclaration)); //$NON-NLS-1$
	}

	@Test
	public void testAnnotatedEnclosingTypeInAReferenceOnlyFileKeepsTheCandidateUnchanged() throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE, USAGE_SOURCE);
		String referenceSource= """
				package test1;

				@java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE)
				@interface Mark {}

				final class References {
				    @Mark Catalog.Entry existing;
				}
				""";
		IPackageFragment pack= (IPackageFragment) fixture.owner().getParent();
		ICompilationUnit reference= pack.createCompilationUnit("References.java", referenceSource, false, null); //$NON-NLS-1$
		List<String> before= warnings(reference);
		assertUnchanged(fixture);
		assertEquals(referenceSource, reference.getSource());
		assertEquals(before, warnings(reference));
	}

	@Test
	public void testLocalTypeShadowingThePackagePrefixKeepsTheCandidateUnchanged() throws Exception {
		String ownerSource= CATALOG_SOURCE.replace("final class Catalog", "public final class Catalog") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("final class Entry", "public final class Entry") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("void add(Entry entry)", "public void add(Entry entry)"); //$NON-NLS-1$ //$NON-NLS-2$
		String clientSource= """
				package test2;

				final class Usage {
				    void addEntry() {
				        final test1.Catalog catalog = new test1.Catalog();
				        class Catalog {}
				        class test1 {}
				        catalog.add(catalog.new Entry());
				    }
				}
				""";
		IPackageFragment ownerPackage= fSourceFolder.createPackageFragment("test1", false, null); //$NON-NLS-1$
		ICompilationUnit owner= ownerPackage.createCompilationUnit("Catalog.java", ownerSource, false, null); //$NON-NLS-1$
		IPackageFragment clientPackage= fSourceFolder.createPackageFragment("test2", false, null); //$NON-NLS-1$
		ICompilationUnit client= clientPackage.createCompilationUnit("Usage.java", clientSource, false, null); //$NON-NLS-1$
		assertUnchanged(new Fixture(owner, client, ownerSource, clientSource));
	}

	@Test
	public void testMethodTypeParameterShadowingThePackagePrefixKeepsTheCandidateUnchanged() throws Exception {
		String ownerSource= CATALOG_SOURCE.replace("final class Catalog", "public final class Catalog") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("final class Entry", "public final class Entry") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("void add(Entry entry)", "public void add(Entry entry)"); //$NON-NLS-1$ //$NON-NLS-2$
		String clientSource= """
				package test2;

				import test1.Catalog;

				final class Usage {
				    <test1> void addEntry() {
				        final Catalog catalog = new Catalog();
				        class Catalog {}
				        catalog.add(catalog.new Entry());
				    }
				}
				""";
		IPackageFragment ownerPackage= fSourceFolder.createPackageFragment("test1", false, null); //$NON-NLS-1$
		ICompilationUnit owner= ownerPackage.createCompilationUnit("Catalog.java", ownerSource, false, null); //$NON-NLS-1$
		IPackageFragment clientPackage= fSourceFolder.createPackageFragment("test2", false, null); //$NON-NLS-1$
		ICompilationUnit client= clientPackage.createCompilationUnit("Usage.java", clientSource, false, null); //$NON-NLS-1$
		assertUnchanged(new Fixture(owner, client, ownerSource, clientSource));
	}

	@Test
	public void testConstructorReceiverKeepsTheWholeCandidateUnchanged() throws Exception {
		assertUnchanged(CATALOG_SOURCE.replace("final class Entry {}", //$NON-NLS-1$
				"final class Entry {\n        Entry(Catalog Catalog.this) {}\n    }"), USAGE_SOURCE); //$NON-NLS-1$
	}

	@Test
	public void testReferenceInsideDiscardedQualifierDoesNotKeepTheCoordinatedCandidate() throws Exception {
		Fixture fixture= createFixture("""
				package test1;

				import java.util.ArrayList;
				import java.util.List;

				final class Catalog {
				    private final List<Entry> entries = new ArrayList<>();

				    final class Entry {}

				    final class LocalEntry {}

				    static Catalog identity(Catalog catalog) {
				        return catalog;
				    }

				    Object[] createEntries() {
				        final Catalog catalog = new Catalog();
				        return new Object[] {catalog.new Entry(), identity(catalog).new LocalEntry()};
				    }

				    void add(Entry entry) {
				        entries.add(entry);
				    }
				}
				""", USAGE_SOURCE);
		Map<ICompilationUnit, List<String>> before= warnings(fixture);
		String expectedOwner= fixture.ownerSource().replace("final class LocalEntry", "static final class LocalEntry") //$NON-NLS-1$ //$NON-NLS-2$
				.replace("identity(catalog).new LocalEntry()", "new test1.Catalog.LocalEntry()"); //$NON-NLS-1$ //$NON-NLS-2$
		CompositeChange change= createChange(List.of(fixture.owner()));
		Change undo= null;
		try {
			assertEquals(1, change.getChildren().length);
			assertTrue(change.getChildren()[0] instanceof TextEditBasedChange);
			TextEditBasedChange fileChange= (TextEditBasedChange) change.getChildren()[0];
			assertEquals(fixture.owner(), fileChange.getAdapter(ICompilationUnit.class));
			assertEquals(expectedOwner, fileChange.getPreviewContent(new NullProgressMonitor()));
			assertOriginalSources(fixture);
			change.initializeValidationData(new NullProgressMonitor());
			RefactoringStatus validity= change.isValid(new NullProgressMonitor());
			assertFalse(validity.toString(), validity.hasError());
			undo= change.perform(new NullProgressMonitor());
			assertNotNull(undo);
			assertEquals(expectedOwner, fixture.owner().getSource());
			assertEquals(fixture.clientSource(), fixture.client().getSource());
			assertNoNewWarnings(before, warnings(fixture));
		} finally {
			if (undo != null) {
				undo.dispose();
			}
			change.dispose();
		}
	}

	@Test
	public void testNonFinalMemberWithExternalCreationRemainsUnchanged() throws Exception {
		assertUnchanged(CATALOG_SOURCE.replace("final class Entry", "class Entry"), USAGE_SOURCE); //$NON-NLS-1$ //$NON-NLS-2$
	}

	@Test
	public void testGenericOwnerWithExternalCreationRemainsUnchanged() throws Exception {
		assertUnchanged(CATALOG_SOURCE.replace("final class Catalog", "final class Catalog<T>"), //$NON-NLS-1$ //$NON-NLS-2$
				USAGE_SOURCE.replace("final Catalog catalog = new Catalog();", //$NON-NLS-1$
						"final Catalog<String> catalog = new Catalog<>();")); //$NON-NLS-1$
	}

	@Test
	public void testErroneousExternalClientDoesNotLeaveADeclarationOnlyChange() throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE,
				USAGE_SOURCE.replace("catalog.add(catalog.new Entry());", "catalog.missing(catalog.new Entry());")); //$NON-NLS-1$ //$NON-NLS-2$
		CompilationUnit ast= parse(fixture.client());
		assertTrue(List.of(ast.getProblems()).stream().anyMatch(IProblem::isError));
		CompositeChange change= createChange(List.of(fixture.owner()));
		try {
			assertEquals(0, change.getChildren().length);
			assertOriginalSources(fixture);
		} finally {
			change.dispose();
		}
	}

	@Test
	public void testClientInAnotherProjectKeepsAllFilesUnchanged() throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE, USAGE_SOURCE);
		IJavaProject clientProject= JavaProjectHelper.createJavaProject("StaticInnerClient", "bin"); //$NON-NLS-1$ //$NON-NLS-2$
		try {
			clientProject.setRawClasspath(projectSetup.getDefaultClasspath(), null);
			clientProject.setOptions(fProject.getOptions(true));
			JavaProjectHelper.addRequiredProject(clientProject, fProject);
			IPackageFragmentRoot clientRoot= JavaProjectHelper.addSourceContainer(clientProject, "src"); //$NON-NLS-1$
			IPackageFragment clientPackage= clientRoot.createPackageFragment("test1", false, null); //$NON-NLS-1$
			String outsideSource= USAGE_SOURCE.replace("class Usage", "class Outside"); //$NON-NLS-1$ //$NON-NLS-2$
			ICompilationUnit outside= clientPackage.createCompilationUnit("Outside.java", outsideSource, false, null); //$NON-NLS-1$
			warnings(outside);

			assertUnchanged(fixture);
			assertEquals(outsideSource, outside.getSource());
		} finally {
			JavaProjectHelper.delete(clientProject);
		}
	}

	private void assertCompleteChangeAndUndo(Fixture fixture, List<ICompilationUnit> selected) throws Exception {
		assertCompleteChangeAndUndo(fixture, selected,
				fixture.clientSource().replace("catalog.new Entry()", "new Catalog.Entry()")); //$NON-NLS-1$ //$NON-NLS-2$
	}

	private void assertCompleteChangeAndUndo(Fixture fixture, List<ICompilationUnit> selected, String expectedClient) throws Exception {
		assertCompleteChangeAndUndo(fixture, selected,
				fixture.ownerSource().replace("final class Entry", "static final class Entry"), expectedClient); //$NON-NLS-1$ //$NON-NLS-2$
	}

	private void assertCompleteChangeAndUndo(Fixture fixture, List<ICompilationUnit> selected,
			String expectedOwner, String expectedClient, ICompilationUnit... unchangedUnits) throws Exception {
		Map<ICompilationUnit, String> unchangedSources= new HashMap<>();
		for (ICompilationUnit unit : unchangedUnits) {
			unchangedSources.put(unit, unit.getSource());
		}
		Map<ICompilationUnit, List<String>> before= warnings(fixture, unchangedUnits);
		CompositeChange change= createChange(selected);
		Change undo= null;
		try {
			CoordinatedCleanUpChange coordinated= onlyCoordinatedChange(change, fixture);
			Map<ICompilationUnit, String> previews= new HashMap<>();
			for (Change child : coordinated.getChanges()) {
				assertTrue(child instanceof TextEditBasedChange);
				previews.put(child.getAdapter(ICompilationUnit.class),
						((TextEditBasedChange) child).getPreviewContent(new NullProgressMonitor()));
			}
			assertEquals(Map.of(fixture.owner(), expectedOwner, fixture.client(), expectedClient), previews);
			assertOriginalSources(fixture);
			change.initializeValidationData(new NullProgressMonitor());
			RefactoringStatus validity= change.isValid(new NullProgressMonitor());
			assertFalse(validity.toString(), validity.hasError());
			undo= change.perform(new NullProgressMonitor());
			assertNotNull(undo);
			assertEquals(expectedOwner, fixture.owner().getSource());
			assertEquals(expectedClient, fixture.client().getSource());
			for (Map.Entry<ICompilationUnit, String> entry : unchangedSources.entrySet()) {
				assertEquals(entry.getValue(), entry.getKey().getSource());
			}
			assertNoNewWarnings(before, warnings(fixture, unchangedUnits));

			undo.initializeValidationData(new NullProgressMonitor());
			RefactoringStatus undoValidity= undo.isValid(new NullProgressMonitor());
			assertFalse(undoValidity.toString(), undoValidity.hasError());
			Change redo= undo.perform(new NullProgressMonitor());
			if (redo != null) {
				redo.dispose();
			}
			assertOriginalSources(fixture);
			for (Map.Entry<ICompilationUnit, String> entry : unchangedSources.entrySet()) {
				assertEquals(entry.getValue(), entry.getKey().getSource());
			}
			assertEquals(before, warnings(fixture, unchangedUnits));
		} finally {
			if (undo != null) {
				undo.dispose();
			}
			change.dispose();
		}
	}

	private void assertPartialSelectionRejected(boolean disableGroup) throws Exception {
		Fixture fixture= createFixture(CATALOG_SOURCE, USAGE_SOURCE);
		warnings(fixture);
		CompositeChange change= createChange(List.of(fixture.owner()));
		try {
			CoordinatedCleanUpChange coordinated= onlyCoordinatedChange(change, fixture);
			change.initializeValidationData(new NullProgressMonitor());
			Change first= coordinated.getChanges()[0];
			if (disableGroup) {
				TextEditBasedChangeGroup[] groups= ((TextEditBasedChange) first).getChangeGroups();
				assertTrue(groups.length > 0);
				groups[0].setEnabled(false);
			} else {
				first.setEnabled(false);
			}
			RefactoringStatus validity= coordinated.isValid(new NullProgressMonitor());
			assertTrue(validity.toString(), validity.hasFatalError());
			try {
				change.perform(new NullProgressMonitor());
				fail("A partial static-inner conversion must not modify either file"); //$NON-NLS-1$
			} catch (CoreException expected) {
				assertFalse(expected.getStatus().isOK());
			}
			assertOriginalSources(fixture);
		} finally {
			change.dispose();
		}
	}

	private void assertUnchanged(String ownerSource, String clientSource) throws Exception {
		assertUnchanged(createFixture(ownerSource, clientSource));
	}

	private void assertUnchanged(Fixture fixture) throws Exception {
		Map<ICompilationUnit, List<String>> before= warnings(fixture);
		CompositeChange change= createChange(List.of(fixture.owner()));
		try {
			assertEquals(0, change.getChildren().length);
			assertOriginalSources(fixture);
			assertEquals(before, warnings(fixture));
		} finally {
			change.dispose();
		}
	}

	private static CoordinatedCleanUpChange onlyCoordinatedChange(CompositeChange change, Fixture fixture) {
		assertEquals(1, change.getChildren().length);
		assertTrue(change.getChildren()[0] instanceof CoordinatedCleanUpChange);
		CoordinatedCleanUpChange coordinated= (CoordinatedCleanUpChange) change.getChildren()[0];
		assertEquals(1, coordinated.getCandidateIds().size());
		assertEquals(Set.of(fixture.owner(), fixture.client()), Set.copyOf(coordinated.getCompilationUnits()));
		assertEquals(2, coordinated.getChanges().length);
		assertFalse(coordinated.getName().isBlank());
		assertFalse(coordinated.getDescription().isBlank());
		return coordinated;
	}

	private static TextEditBasedChange onlySingleFileChange(CompositeChange change, ICompilationUnit unit) {
		assertEquals(1, change.getChildren().length);
		assertTrue(change.getChildren()[0] instanceof CoordinatedCleanUpChange);
		CoordinatedCleanUpChange coordinated= (CoordinatedCleanUpChange) change.getChildren()[0];
		assertEquals(1, coordinated.getCandidateIds().size());
		assertEquals(List.of(unit), coordinated.getCompilationUnits());
		assertEquals(1, coordinated.getChanges().length);
		assertTrue(coordinated.getChanges()[0] instanceof TextEditBasedChange);
		TextEditBasedChange fileChange= (TextEditBasedChange) coordinated.getChanges()[0];
		assertEquals(unit, fileChange.getAdapter(ICompilationUnit.class));
		assertEquals(2, fileChange.getChangeGroups().length);
		for (TextEditBasedChangeGroup group : fileChange.getChangeGroups()) {
			assertFalse(group.getTextEditGroup().isEmpty());
			assertTrue(group.isEnabled());
		}
		return fileChange;
	}

	private ICompilationUnit createSingleFileFixture() throws Exception {
		IPackageFragment pack= fSourceFolder.createPackageFragment("test1", false, null); //$NON-NLS-1$
		String source= CATALOG_SOURCE + '\n' + USAGE_SOURCE.replace("package test1;\n\n", ""); //$NON-NLS-1$ //$NON-NLS-2$
		return pack.createCompilationUnit("Catalog.java", source, false, null); //$NON-NLS-1$
	}

	private static CompositeChange createChange(List<ICompilationUnit> selected) throws Exception {
		TestUtils.waitForIndexer();
		CleanUpRefactoring refactoring= new CleanUpRefactoring();
		selected.forEach(refactoring::addCompilationUnit);
		refactoring.addCleanUp(new StaticInnerClassCleanUpCore(
				Map.of(CleanUpConstants.STATIC_INNER_CLASS, CleanUpOptions.TRUE)));
		RefactoringStatus status= refactoring.checkAllConditions(new NullProgressMonitor());
		assertFalse(status.toString(), status.hasError());
		return (CompositeChange) refactoring.createChange(null);
	}

	private Fixture createFixture(String ownerSource, String clientSource) throws Exception {
		IPackageFragment pack= fSourceFolder.createPackageFragment("test1", false, null); //$NON-NLS-1$
		ICompilationUnit owner= pack.createCompilationUnit("Catalog.java", ownerSource, false, null); //$NON-NLS-1$
		ICompilationUnit client= pack.createCompilationUnit("Usage.java", clientSource, false, null); //$NON-NLS-1$
		return new Fixture(owner, client, ownerSource, clientSource);
	}

	private static void assertOriginalSources(Fixture fixture) throws Exception {
		assertEquals(fixture.ownerSource(), fixture.owner().getSource());
		assertEquals(fixture.clientSource(), fixture.client().getSource());
	}

	private static Map<ICompilationUnit, List<String>> warnings(Fixture fixture, ICompilationUnit... additionalUnits) {
		Map<ICompilationUnit, List<String>> diagnostics= new HashMap<>();
		diagnostics.put(fixture.owner(), warnings(fixture.owner()));
		diagnostics.put(fixture.client(), warnings(fixture.client()));
		for (ICompilationUnit unit : additionalUnits) {
			diagnostics.put(unit, warnings(unit));
		}
		return diagnostics;
	}

	private static List<String> warnings(ICompilationUnit unit) {
		List<String> warnings= new ArrayList<>();
		for (IProblem problem : parse(unit).getProblems()) {
			assertFalse(unit.getElementName() + ": " + problem.getMessage(), problem.isError()); //$NON-NLS-1$
			if (problem.isWarning()) {
				warnings.add(problem.getID() + ": " + problem.getMessage()); //$NON-NLS-1$
			}
		}
		return warnings;
	}

	private static CompilationUnit parse(ICompilationUnit unit) {
		ASTParser parser= ASTParser.newParser(IASTSharedValues.SHARED_AST_LEVEL);
		parser.setSource(unit);
		parser.setResolveBindings(true);
		return (CompilationUnit) parser.createAST(new NullProgressMonitor());
	}

	private static void assertNoNewWarnings(Map<ICompilationUnit, List<String>> before,
			Map<ICompilationUnit, List<String>> after) {
		assertEquals(before.keySet(), after.keySet());
		after.forEach((unit, diagnostics) -> {
			List<String> remaining= new ArrayList<>(before.get(unit));
			for (String diagnostic : diagnostics) {
				assertTrue(unit.getElementName() + ": new compiler warning: " + diagnostic, remaining.remove(diagnostic)); //$NON-NLS-1$
			}
		});
	}

	private record Fixture(ICompilationUnit owner, ICompilationUnit client, String ownerSource, String clientSource) {
	}
}
