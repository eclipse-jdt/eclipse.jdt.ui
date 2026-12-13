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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import org.eclipse.jdt.testplugin.JavaProjectHelper;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;

import org.eclipse.text.edits.InsertEdit;
import org.eclipse.text.edits.MultiTextEdit;
import org.eclipse.text.edits.TextEditGroup;

import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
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

/** Tests coordinated change selection and recovery without cleanup metadata providers. */
public class CoordinatedCleanUpChangeTest extends QuickFixTest {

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
		CompositeChange root= createModelRoot(fixture, true);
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
	public void testPartialNestedSelectionFailsClosedBeforeResourceModification() throws Exception {
		Fixture fixture= createFixture();
		CoordinatedCleanUpChange atomic= findCoordinated(createModelRoot(fixture, false));
		atomic.initializeValidationData(new NullProgressMonitor());
		atomic.getChanges()[0].setEnabled(false);

		RefactoringStatus validity= atomic.isValid(new NullProgressMonitor());
		assertTrue(validity.toString(), validity.hasFatalError());
		try {
			atomic.perform(new NullProgressMonitor());
			fail("A partially selected coordinated cleanup must not be performed"); //$NON-NLS-1$
		} catch (CoreException expected) {
			assertTrue(expected.getStatus().getMessage().contains("atomic unit")); //$NON-NLS-1$
		} finally {
			atomic.dispose();
		}

		assertEquals(fixture.firstSource(), fixture.first().getSource());
		assertEquals(fixture.secondSource(), fixture.second().getSource());
	}

	@Test
	public void testPartialTextEditGroupSelectionFailsClosedAndWholeCandidateRestoresGroups() throws Exception {
		Fixture fixture= createFixture();
		CompositeChange root= createModelRoot(fixture, false);
		CoordinatedCleanUpChange atomic= findCoordinated(root);
		try {
			atomic.initializeValidationData(new NullProgressMonitor());
			assertFalse(atomic.isValid(new NullProgressMonitor()).hasError());
			assertEquals(2, atomic.getChanges().length);
			for (Change child : atomic.getChanges()) {
				assertTrue(child instanceof CompilationUnitChange);
				TextEditBasedChangeGroup[] groups= ((CompilationUnitChange) child).getChangeGroups();
				assertEquals(1, groups.length);
				assertEquals(1, groups[0].getTextEdits().length);
				assertTrue(groups[0].isEnabled());
			}
			CompilationUnitChange firstChange= (CompilationUnitChange) atomic.getChanges()[0];
			assertEquals(fixture.first(), firstChange.getAdapter(ICompilationUnit.class));
			TextEditBasedChangeGroup disabledGroup= firstChange.getChangeGroups()[0];
			disabledGroup.setEnabled(false);
			assertTrue(atomic.isEnabled());
			assertTrue(firstChange.isEnabled());
			assertFalse(disabledGroup.isEnabled());
			assertTrue(((CompilationUnitChange) atomic.getChanges()[1]).getChangeGroups()[0].isEnabled());
			assertEquals(fixture.firstSource(), firstChange.getPreviewContent(new NullProgressMonitor()));

			RefactoringStatus validity= atomic.isValid(new NullProgressMonitor());
			assertTrue(validity.toString(), validity.hasFatalError());
			try {
				atomic.perform(new NullProgressMonitor());
				fail("A coordinated cleanup with a disabled text edit group must not be performed"); //$NON-NLS-1$
			} catch (CoreException expected) {
				assertTrue(expected.getStatus().getMessage().contains("atomic unit")); //$NON-NLS-1$
			}
			assertEquals(fixture.firstSource(), fixture.first().getSource());
			assertEquals(fixture.secondSource(), fixture.second().getSource());

			atomic.setEnabled(false);
			assertFalse(atomic.isEnabled());
			assertFalse(atomic.isValid(new NullProgressMonitor()).hasError());
			for (Change child : atomic.getChanges()) {
				assertFalse(child.isEnabled());
				for (TextEditBasedChangeGroup group : ((CompilationUnitChange) child).getChangeGroups()) {
					assertFalse(group.isEnabled());
				}
			}

			atomic.setEnabled(true);
			assertTrue(atomic.isEnabled());
			for (Change child : atomic.getChanges()) {
				assertTrue(child.isEnabled());
				for (TextEditBasedChangeGroup group : ((CompilationUnitChange) child).getChangeGroups()) {
					assertTrue(group.isEnabled());
				}
			}
			assertFalse(atomic.isValid(new NullProgressMonitor()).hasError());
			assertEquals("// coordinated\n" + fixture.firstSource(), firstChange.getPreviewContent(new NullProgressMonitor())); //$NON-NLS-1$
			assertEquals(fixture.firstSource(), fixture.first().getSource());
			assertEquals(fixture.secondSource(), fixture.second().getSource());
		} finally {
			root.dispose();
		}
	}

	@Test
	public void testDisabledEmptyTextEditGroupsKeepCompleteCandidateValid() throws Exception {
		Fixture fixture= createFixture();
		AbstractCleanUp emptyGroupCleanUp= new AbstractCleanUp() {
			@Override
			public ICleanUpFix createFix(CleanUpContext context) throws CoreException {
				ICompilationUnit unit= context.getCompilationUnit();
				// TextEditFix also supplies the empty metadata groups used by import fixes.
				return new TextEditFix(new InsertEdit(unit.getSource().length(), "// metadata\n"), //$NON-NLS-1$
						unit, "Empty metadata group"); //$NON-NLS-1$
			}
		};
		CompositeChange root= createModelRoot(fixture, false, emptyGroupCleanUp);
		Change undo= null;
		try {
			CoordinatedCleanUpChange atomic= findCoordinated(root);
			root.initializeValidationData(new NullProgressMonitor());
			Map<ICompilationUnit, String> expected= Map.of(
					fixture.first(), "// coordinated\n" + fixture.firstSource() + "// metadata\n", //$NON-NLS-1$ //$NON-NLS-2$
					fixture.second(), "// coordinated\n" + fixture.secondSource() + "// metadata\n"); //$NON-NLS-1$ //$NON-NLS-2$
			assertEquals(2, atomic.getChanges().length);
			for (Change child : atomic.getChanges()) {
				CompilationUnitChange fileChange= (CompilationUnitChange) child;
				TextEditBasedChangeGroup[] groups= fileChange.getChangeGroups();
				assertEquals(2, groups.length);
				int emptyGroups= 0;
				for (TextEditBasedChangeGroup group : groups) {
					if (group.getTextEditGroup().isEmpty()) {
						emptyGroups++;
						group.setEnabled(false);
					} else {
						assertTrue(group.isEnabled());
					}
				}
				assertEquals(1, emptyGroups);
				assertTrue(fileChange.isEnabled());
				assertEquals(expected.get(fileChange.getAdapter(ICompilationUnit.class)),
						fileChange.getPreviewContent(new NullProgressMonitor()));
				for (TextEditBasedChangeGroup group : groups) {
					assertEquals(!group.getTextEditGroup().isEmpty(), group.isEnabled());
				}
			}
			assertTrue(atomic.isEnabled());
			assertFalse(atomic.isValid(new NullProgressMonitor()).hasError());
			assertFalse(root.isValid(new NullProgressMonitor()).hasError());
			assertEquals(fixture.firstSource(), fixture.first().getSource());
			assertEquals(fixture.secondSource(), fixture.second().getSource());

			undo= root.perform(new NullProgressMonitor());
			assertNotNull(undo);
			assertEquals(expected.get(fixture.first()), fixture.first().getSource());
			assertEquals(expected.get(fixture.second()), fixture.second().getSource());
			undo.initializeValidationData(new NullProgressMonitor());
			assertFalse(undo.isValid(new NullProgressMonitor()).hasError());
			Change redo= undo.perform(new NullProgressMonitor());
			if (redo != null) {
				redo.dispose();
			}
			assertEquals(fixture.firstSource(), fixture.first().getSource());
			assertEquals(fixture.secondSource(), fixture.second().getSource());
		} finally {
			if (undo != null) {
				undo.dispose();
			}
			root.dispose();
		}
	}

	@Test
	public void testAtomicApplyAndUndoRestoresEveryFile() throws Exception {
		Fixture fixture= createFixture();
		CoordinatedCleanUpChange atomic= findCoordinated(createModelRoot(fixture, false));
		atomic.initializeValidationData(new NullProgressMonitor());
		assertFalse(atomic.isValid(new NullProgressMonitor()).hasError());

		Change undo= atomic.perform(new NullProgressMonitor());
		assertNotNull(undo);
		assertEquals("// coordinated\n" + fixture.firstSource(), fixture.first().getSource()); //$NON-NLS-1$
		assertEquals("// coordinated\n" + fixture.secondSource(), fixture.second().getSource()); //$NON-NLS-1$

		undo.initializeValidationData(new NullProgressMonitor());
		assertFalse(undo.isValid(new NullProgressMonitor()).hasError());
		undo.perform(new NullProgressMonitor());
		undo.dispose();

		assertEquals(fixture.firstSource(), fixture.first().getSource());
		assertEquals(fixture.secondSource(), fixture.second().getSource());
	}

	@Test
	public void testFailedFirstCandidateRetainsPartialUndoAndOpaquePreview() throws Exception {
		RecoveryFixture recovery= createRecoveryFixture(false, true, Failure.CORE);
		// A shallow delegate flag must not disable an otherwise enabled candidate.
		recovery.delegate().setEnabledShallow(false);
		try {
			try {
				recovery.root().perform(new NullProgressMonitor());
				fail("The second file must fail after the first file was changed"); //$NON-NLS-1$
			} catch (CoreException expected) {
				assertTrue(expected.getStatus().getMessage().contains("Injected failure")); //$NON-NLS-1$
			}
			assertEquals(List.of("first", "second"), recovery.events()); //$NON-NLS-1$ //$NON-NLS-2$
			assertEquals("// coordinated\n" + recovery.source().firstSource(), recovery.source().first().getSource()); //$NON-NLS-1$
			assertEquals(recovery.source().secondSource(), recovery.source().second().getSource());
			assertOpaqueFailedCandidate(recovery);
			assertFalse(recovery.delegate().isEnabled());
			assertEquals(1, recovery.first().disposeCount);
			assertEquals(0, recovery.failing().disposeCount);

			performRecovery(recovery.root());
			assertEquals(List.of("first", "second", "undo:first"), recovery.events()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
			assertEquals(recovery.source().firstSource(), recovery.source().first().getSource());
			assertEquals(recovery.source().secondSource(), recovery.source().second().getSource());
		} finally {
			disposeRecovery(recovery);
		}
		assertEquals(1, recovery.first().disposeCount);
		assertEquals(1, recovery.failing().disposeCount);
	}

	@Test
	public void testCanceledCandidateRestoresPartialUndoBeforeEarlierOrdinaryChange() throws Exception {
		RecoveryFixture recovery= createRecoveryFixture(true, true, Failure.CANCEL);
		try {
			try {
				recovery.root().perform(new NullProgressMonitor());
				fail("The second file must cancel after the earlier changes were performed"); //$NON-NLS-1$
			} catch (OperationCanceledException expected) {
				assertTrue(expected.getMessage().contains("Injected cancellation")); //$NON-NLS-1$
			}
			assertEquals(List.of("ordinary", "first", "second"), recovery.events()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
			assertEquals("// independent\n" + recovery.ordinarySource(), recovery.source().independent().getSource()); //$NON-NLS-1$
			assertEquals("// coordinated\n" + recovery.source().firstSource(), recovery.source().first().getSource()); //$NON-NLS-1$
			assertEquals(recovery.source().secondSource(), recovery.source().second().getSource());
			assertOpaqueFailedCandidate(recovery);

			performRecovery(recovery.root());
			assertEquals(List.of("ordinary", "first", "second", "undo:first", "undo:ordinary"), recovery.events()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$ //$NON-NLS-4$ //$NON-NLS-5$
			assertEquals(recovery.ordinarySource(), recovery.source().independent().getSource());
			assertEquals(recovery.source().firstSource(), recovery.source().first().getSource());
			assertEquals(recovery.source().secondSource(), recovery.source().second().getSource());
			assertEquals(1, recovery.ordinary().disposeCount);
			assertEquals(1, recovery.first().disposeCount);
			assertEquals(0, recovery.failing().disposeCount);
		} finally {
			disposeRecovery(recovery);
		}
		assertEquals(1, recovery.ordinary().disposeCount);
		assertEquals(1, recovery.first().disposeCount);
		assertEquals(1, recovery.failing().disposeCount);
	}

	@Test
	public void testEarlierChangeWithoutUndoStillSuppressesRootRecovery() throws Exception {
		RecoveryFixture recovery= createRecoveryFixture(true, false, Failure.CORE);
		try {
			try {
				recovery.root().perform(new NullProgressMonitor());
				fail("The second coordinated file must fail"); //$NON-NLS-1$
			} catch (CoreException expected) {
				assertTrue(expected.getStatus().getMessage().contains("Injected failure")); //$NON-NLS-1$
			}
			assertEquals(List.of("ordinary", "first", "second"), recovery.events()); //$NON-NLS-1$ //$NON-NLS-2$ //$NON-NLS-3$
			assertNotNull(recovery.delegate().getUndoUntilException());
			assertNull("An earlier change without Undo must still suppress whole-root recovery", //$NON-NLS-1$
					recovery.root().getUndoUntilException());
			assertEquals("// independent\n" + recovery.ordinarySource(), recovery.source().independent().getSource()); //$NON-NLS-1$
			assertEquals("// coordinated\n" + recovery.source().firstSource(), recovery.source().first().getSource()); //$NON-NLS-1$
			assertEquals(recovery.source().secondSource(), recovery.source().second().getSource());
			assertOpaqueFailedCandidate(recovery);
		} finally {
			disposeRecovery(recovery);
		}
		assertEquals(1, recovery.ordinary().disposeCount);
		assertEquals(1, recovery.first().disposeCount);
		assertEquals(1, recovery.failing().disposeCount);
	}

	@Test
	public void testAllCandidateGuardsRunBeforeGraphFlagsOrSourcesChange() throws Exception {
		Fixture fixture= createFixture();
		String independentSource= fixture.independent().getSource();
		CompositeChange root= createOrdinaryRoot(fixture, true);
		wrapFiles(root, "candidate-a", "First migration", fixture.first()); //$NON-NLS-1$ //$NON-NLS-2$
		wrapFiles(root, "candidate-b", "Second migration", fixture.second()); //$NON-NLS-1$ //$NON-NLS-2$
		List<CoordinatedCleanUpChange> candidates= java.util.Arrays.stream(root.getChildren())
				.filter(CoordinatedCleanUpChange.class::isInstance)
				.map(CoordinatedCleanUpChange.class::cast).toList();
		assertEquals(2, candidates.size());
		CoordinatedCleanUpChange first= candidates.get(0);
		CoordinatedCleanUpChange second= candidates.get(1);
		assertEquals(List.of("candidate-a"), first.getCandidateIds()); //$NON-NLS-1$
		assertEquals(List.of("candidate-b"), second.getCandidateIds()); //$NON-NLS-1$
		CompositeChange firstDelegate= (CompositeChange) first.getChanges()[0].getParent();
		CompositeChange secondDelegate= (CompositeChange) second.getChanges()[0].getParent();
		Change independent= findIndependent(root);
		List<String> events= new ArrayList<>();
		RecordingChange ordinary= new RecordingChange(independent, "ordinary", events, Failure.NONE, true); //$NON-NLS-1$
		for (Change child : root.getChildren()) {
			assertTrue(root.remove(child));
		}
		Change[] originalChildren= { ordinary, first, second };
		root.addAll(originalChildren);
		root.initializeValidationData(new NullProgressMonitor());
		assertFalse(root.isValid(new NullProgressMonitor()).hasError());
		firstDelegate.setEnabledShallow(false);
		second.getChanges()[0].setEnabled(false);
		try {
			try {
				root.perform(new NullProgressMonitor());
				fail("The later partial candidate must prevent all earlier execution"); //$NON-NLS-1$
			} catch (CoreException expected) {
				assertTrue(expected.getStatus().getMessage().contains("atomic unit")); //$NON-NLS-1$
			}
			assertArrayEquals(originalChildren, root.getChildren());
			for (Change child : root.getChildren()) {
				assertSame(root, child.getParent());
			}
			assertNull(firstDelegate.getParent());
			assertNull(secondDelegate.getParent());
			assertFalse(firstDelegate.isEnabled());
			assertTrue(first.isEnabled());
			assertTrue(first.getChanges()[0].isEnabled());
			assertTrue(second.isEnabled());
			assertFalse(second.getChanges()[0].isEnabled());
			assertTrue(events.toString(), events.isEmpty());
			assertEquals(0, ordinary.disposeCount);
			assertNull(root.getUndoUntilException());
			assertEquals(fixture.firstSource(), fixture.first().getSource());
			assertEquals(fixture.secondSource(), fixture.second().getSource());
			assertEquals(independentSource, fixture.independent().getSource());
		} finally {
			Change undo= root.getUndoUntilException();
			if (undo != null) {
				undo.dispose();
			}
			root.dispose();
		}
		assertEquals(1, ordinary.disposeCount);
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

	private CompositeChange createModelRoot(Fixture fixture, boolean includeIndependent,
			AbstractCleanUp... additionalCleanUps) throws Exception {
		CompositeChange root= createOrdinaryRoot(fixture, includeIndependent, additionalCleanUps);
		wrapFiles(root, "candidate-a", "Convert the coordinated API", fixture.first(), fixture.second()); //$NON-NLS-1$ //$NON-NLS-2$
		return root;
	}

	private CompositeChange createOrdinaryRoot(Fixture fixture, boolean includeIndependent,
			AbstractCleanUp... additionalCleanUps) throws Exception {
		List<ICompilationUnit> units= includeIndependent
				? List.of(fixture.first(), fixture.second(), fixture.independent())
				: List.of(fixture.first(), fixture.second());
		CleanUpRefactoring refactoring= createRefactoring(units,
				new RelatedFilesCleanUp(fixture.first(), fixture.second()));
		if (includeIndependent) {
			refactoring.addCleanUp(new IndependentFileCleanUp(fixture.independent()));
		}
		for (AbstractCleanUp cleanUp : additionalCleanUps) {
			refactoring.addCleanUp(cleanUp);
		}
		RefactoringStatus status= refactoring.checkAllConditions(new NullProgressMonitor());
		assertFalse(status.toString(), status.hasError());
		CompositeChange root= (CompositeChange) refactoring.createChange(null);
		assertEquals(units.size(), root.getChildren().length);
		for (Change child : root.getChildren()) {
			assertTrue(child instanceof CompilationUnitChange);
		}
		return root;
	}

	private static CoordinatedCleanUpChange wrapFiles(CompositeChange root, String id, String name,
			ICompilationUnit... units) {
		Change[] files= new Change[units.length];
		for (int i= 0; i < units.length; i++) {
			for (Change child : root.getChildren()) {
				if (units[i].equals(child.getAdapter(ICompilationUnit.class))) {
					files[i]= child;
					assertTrue(root.remove(child));
					break;
				}
			}
			assertNotNull(files[i]);
		}
		CoordinatedCleanUpChange coordinated= new CoordinatedCleanUpChange(name,
				"This migration is valid only when all affected source files are applied together.", //$NON-NLS-1$
				List.of(id), List.of("All affected declarations and references were resolved."), //$NON-NLS-1$
				List.of(units), files);
		root.add(coordinated);
		return coordinated;
	}

	private static final class RelatedFilesCleanUp extends AbstractCleanUp {
		private final List<ICompilationUnit> affectedUnits;

		RelatedFilesCleanUp(ICompilationUnit... affectedUnits) {
			this.affectedUnits= List.of(affectedUnits);
		}

		@Override
		public ICleanUpFix createFix(CleanUpContext context) {
			ICompilationUnit unit= context.getCompilationUnit().getPrimary();
			if (!affectedUnits.contains(unit)) {
				return null;
			}
			return progressMonitor -> {
				String name= "Convert the coordinated API"; //$NON-NLS-1$
				CompilationUnitChange change= new CompilationUnitChange(name, unit);
				MultiTextEdit root= new MultiTextEdit();
				InsertEdit edit= new InsertEdit(0, "// coordinated\n"); //$NON-NLS-1$
				root.addChild(edit);
				change.setEdit(root);
				change.addTextEditGroup(new TextEditGroup(name, edit));
				return change;
			};
		}
	}

	private RecoveryFixture createRecoveryFixture(boolean includeOrdinary, boolean ordinaryHasUndo,
			Failure failure) throws Exception {
		Fixture fixture= createFixture();
		String ordinarySource= fixture.independent().getSource();
		CompositeChange root= createModelRoot(fixture, includeOrdinary);
		CoordinatedCleanUpChange candidate= findCoordinated(root);
		Change[] files= candidate.getChanges();
		assertEquals(2, files.length);
		assertTrue(files[0] instanceof CompilationUnitChange);
		assertTrue(files[1] instanceof CompilationUnitChange);
		assertEquals(fixture.first(), files[0].getAdapter(ICompilationUnit.class));
		assertEquals(fixture.second(), files[1].getAdapter(ICompilationUnit.class));
		CompositeChange delegate= (CompositeChange) files[0].getParent();
		assertSame(delegate, files[1].getParent());
		assertNull(delegate.getParent());
		List<String> events= new ArrayList<>();
		RecordingChange first= new RecordingChange(files[0], "first", events, Failure.NONE, true); //$NON-NLS-1$
		RecordingChange failing= new RecordingChange(files[1], "second", events, failure, true); //$NON-NLS-1$
		for (Change child : files) {
			assertTrue(delegate.remove(child));
		}
		delegate.add(first);
		delegate.add(failing);
		RecordingChange ordinary= null;
		if (includeOrdinary) {
			Change independent= findIndependent(root);
			assertTrue(independent instanceof CompilationUnitChange);
			ordinary= new RecordingChange(independent, "ordinary", events, Failure.NONE, ordinaryHasUndo); //$NON-NLS-1$
			assertTrue(root.remove(independent));
			assertTrue(root.remove(candidate));
			root.add(ordinary);
			root.add(candidate);
		}
		root.initializeValidationData(new NullProgressMonitor());
		assertFalse(root.isValid(new NullProgressMonitor()).hasError());
		return new RecoveryFixture(fixture, root, candidate, delegate, first, failing, ordinary,
				events, ordinarySource);
	}

	private static void assertOpaqueFailedCandidate(RecoveryFixture recovery) {
		assertArrayEquals(new Change[] { recovery.candidate() }, recovery.root().getChildren());
		assertFalse(recovery.root().getChildren()[0] instanceof CompositeChange);
		assertSame(recovery.root(), recovery.candidate().getParent());
		assertNull(recovery.delegate().getParent());
		assertArrayEquals(new Change[] { recovery.failing() }, recovery.candidate().getChanges());
		assertSame(recovery.delegate(), recovery.failing().getParent());
	}

	private static void performRecovery(CompositeChange root) throws CoreException {
		Change undo= root.getUndoUntilException();
		assertNotNull("The root must retain Undo for every successfully executed child", undo); //$NON-NLS-1$
		undo.initializeValidationData(new NullProgressMonitor());
		assertFalse(undo.isValid(new NullProgressMonitor()).hasError());
		Change redo= undo.perform(new NullProgressMonitor());
		if (redo != null) {
			redo.dispose();
		}
	}

	private static void disposeRecovery(RecoveryFixture recovery) {
		Change undo= recovery.root().getUndoUntilException();
		if (undo == null) {
			undo= recovery.delegate().getUndoUntilException();
		}
		if (undo != null) {
			undo.dispose();
		}
		recovery.root().dispose();
	}

	private enum Failure {
		NONE, CORE, CANCEL
	}

	/** Records lifecycle calls while performing the real compilation-unit edits. */
	private static final class RecordingChange extends Change {
		private final Change delegate;
		private final String event;
		private final List<String> events;
		private final Failure failure;
		private final boolean providesUndo;
		private int disposeCount;

		RecordingChange(Change delegate, String event, List<String> events, Failure failure,
				boolean providesUndo) {
			this.delegate= delegate;
			this.event= event;
			this.events= events;
			this.failure= failure;
			this.providesUndo= providesUndo;
		}

		@Override
		public String getName() {
			return delegate.getName();
		}

		@Override
		public void initializeValidationData(IProgressMonitor pm) {
			delegate.initializeValidationData(pm);
		}

		@Override
		public RefactoringStatus isValid(IProgressMonitor pm) throws CoreException {
			return delegate.isValid(pm);
		}

		@Override
		public Change perform(IProgressMonitor pm) throws CoreException {
			events.add(event);
			if (failure == Failure.CORE) {
				throw new CoreException(new Status(IStatus.ERROR, "org.eclipse.jdt.ui.tests", //$NON-NLS-1$
						"Injected failure in " + event)); //$NON-NLS-1$
			}
			if (failure == Failure.CANCEL) {
				throw new OperationCanceledException("Injected cancellation in " + event); //$NON-NLS-1$
			}
			Change undo= delegate.perform(pm);
			if (undo == null) {
				return null;
			}
			if (!providesUndo) {
				undo.dispose();
				return null;
			}
			return new RecordingChange(undo, "undo:" + event, events, Failure.NONE, true); //$NON-NLS-1$
		}

		@Override
		public void dispose() {
			disposeCount++;
			delegate.dispose();
		}

		@Override
		public Object getModifiedElement() {
			return delegate.getModifiedElement();
		}
	}

	private record RecoveryFixture(Fixture source, CompositeChange root, CoordinatedCleanUpChange candidate,
			CompositeChange delegate, RecordingChange first, RecordingChange failing, RecordingChange ordinary,
			List<String> events, String ordinarySource) {
	}

	private record Fixture(ICompilationUnit first, ICompilationUnit second, ICompilationUnit independent,
			String firstSource, String secondSource) {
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
			return progressMonitor -> {
				CompilationUnitChange change= new CompilationUnitChange("Independent local cleanup", unit); //$NON-NLS-1$
				MultiTextEdit root= new MultiTextEdit();
				root.addChild(new InsertEdit(0, "// independent\n")); //$NON-NLS-1$
				change.setEdit(root);
				return change;
			};
		}
	}
}
