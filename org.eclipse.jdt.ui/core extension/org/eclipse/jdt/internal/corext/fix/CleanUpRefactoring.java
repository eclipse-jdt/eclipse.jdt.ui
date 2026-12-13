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
 *     Carsten Hammer - cleanup target scope expansion
 *******************************************************************************/
package org.eclipse.jdt.internal.corext.fix;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Set;
import java.util.TreeSet;

import org.eclipse.swt.widgets.Display;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.ProgressMonitorWrapper;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.ISchedulingRule;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ProjectScope;
import org.eclipse.core.resources.ResourcesPlugin;

import org.eclipse.text.edits.MalformedTreeException;
import org.eclipse.text.edits.TextEdit;
import org.eclipse.text.edits.TextEditGroup;
import org.eclipse.text.edits.UndoEdit;

import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.IDocument;

import org.eclipse.ltk.core.refactoring.CategorizedTextEditGroup;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.ContentStamp;
import org.eclipse.ltk.core.refactoring.NullChange;
import org.eclipse.ltk.core.refactoring.Refactoring;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.eclipse.ltk.core.refactoring.RefactoringTickProvider;
import org.eclipse.ltk.core.refactoring.TextChange;
import org.eclipse.ltk.core.refactoring.TextEditBasedChangeGroup;
import org.eclipse.ltk.core.refactoring.TextFileChange;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.WorkingCopyOwner;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.ASTRequestor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.refactoring.CompilationUnitChange;

import org.eclipse.jdt.internal.core.manipulation.util.BasicElementLabels;
import org.eclipse.jdt.internal.corext.dom.ASTBatchParser;
import org.eclipse.jdt.internal.corext.dom.IASTSharedValues;
import org.eclipse.jdt.internal.corext.refactoring.Checks;
import org.eclipse.jdt.internal.corext.refactoring.changes.DynamicValidationStateChange;
import org.eclipse.jdt.internal.corext.refactoring.changes.MultiStateCompilationUnitChange;
import org.eclipse.jdt.internal.corext.refactoring.util.RefactoringASTParser;
import org.eclipse.jdt.internal.corext.refactoring.util.TextEditUtil;
import org.eclipse.jdt.internal.corext.util.Messages;

import org.eclipse.jdt.ui.JavaElementLabels;
import org.eclipse.jdt.ui.cleanup.CleanUpContext;
import org.eclipse.jdt.ui.cleanup.CleanUpOptions;
import org.eclipse.jdt.ui.cleanup.CleanUpRequirements;
import org.eclipse.jdt.ui.cleanup.ICleanUp;
import org.eclipse.jdt.ui.cleanup.ICleanUpFix;
import org.eclipse.jdt.ui.text.java.IProblemLocation;

import org.eclipse.jdt.internal.ui.IJavaStatusConstants;
import org.eclipse.jdt.internal.ui.JavaPlugin;
import org.eclipse.jdt.internal.ui.fix.IMultiFix.MultiFixContext;
import org.eclipse.jdt.internal.ui.fix.ImportsCleanUp;
import org.eclipse.jdt.internal.ui.fix.MapCleanUpOptions;
import org.eclipse.jdt.internal.ui.refactoring.IScheduledRefactoring;
import org.eclipse.jdt.internal.ui.util.Progress;

public class CleanUpRefactoring extends Refactoring implements IScheduledRefactoring {

	private static final String EXPAND_CLEAN_UP_SCOPE_METHOD= "expandCleanUpScope"; //$NON-NLS-1$

	private static final String COORDINATED_CLEAN_UP_PREVIEW_METHOD= "getCoordinatedCleanUpPreview"; //$NON-NLS-1$
	private static final String PREVIEW_ID= "id"; //$NON-NLS-1$
	private static final String PREVIEW_NAME= "name"; //$NON-NLS-1$
	private static final String PREVIEW_DESCRIPTION= "description"; //$NON-NLS-1$
	private static final String PREVIEW_COMPILATION_UNITS= "compilationUnits"; //$NON-NLS-1$
	private static final String PREVIEW_DETAILS= "details"; //$NON-NLS-1$

	private record CoordinatedCleanUpPreview(String id, String name, String description,
			List<ICompilationUnit> compilationUnits, List<String> details) {
	}

	private record ModuleChangeDependencies(ICompilationUnit module, Set<ICompilationUnit> sources, int order) {
	}

	private static final class CoordinatedPreviewComponent {
		private final List<CoordinatedCleanUpPreview> previews= new ArrayList<>();
		private final Set<ICompilationUnit> compilationUnits= new LinkedHashSet<>();
		private final Set<ICompilationUnit> expandedModules= new HashSet<>();

		void add(CoordinatedCleanUpPreview preview,
				Map<ICompilationUnit, List<ModuleChangeDependencies>> moduleDependencies) {
			previews.add(preview);
			compilationUnits.addAll(preview.compilationUnits());
			TreeSet<ModuleChangeDependencies> pending= new TreeSet<>(Comparator.comparingInt(ModuleChangeDependencies::order));
			for (ICompilationUnit unit : preview.compilationUnits()) {
				addModuleDependencies(unit, moduleDependencies, pending);
			}
			while (!pending.isEmpty()) {
				ModuleChangeDependencies dependencies= pending.pollFirst();
				if (!expandedModules.add(dependencies.module())) {
					continue;
				}
				// Retain the original previews and expand shared contributors once per component.
				compilationUnits.add(dependencies.module());
				addModuleDependencies(dependencies.module(), moduleDependencies, pending);
				dependencies.sources().stream().sorted((left, right) -> left.getHandleIdentifier()
						.compareTo(right.getHandleIdentifier())).forEach(unit -> {
							compilationUnits.add(unit);
							addModuleDependencies(unit, moduleDependencies, pending);
						});
			}
		}

		private void addModuleDependencies(ICompilationUnit unit,
				Map<ICompilationUnit, List<ModuleChangeDependencies>> moduleDependencies,
				Set<ModuleChangeDependencies> pending) {
			for (ModuleChangeDependencies dependencies : moduleDependencies.getOrDefault(unit, List.of())) {
				if (!expandedModules.contains(dependencies.module())) {
					pending.add(dependencies);
				}
			}
		}

		void merge(CoordinatedPreviewComponent other) {
			previews.addAll(other.previews);
			compilationUnits.addAll(other.compilationUnits);
			expandedModules.addAll(other.expandedModules);
		}

		boolean overlaps(CoordinatedCleanUpPreview preview) {
			for (ICompilationUnit unit : preview.compilationUnits()) {
				if (compilationUnits.contains(unit)) {
					return true;
				}
			}
			return false;
		}
	}

	private static final class CleanUpRefactoringChange extends DynamicValidationStateChange {
		private record ExecutionChange(CoordinatedCleanUpChange preview, boolean enabled) {
		}

		CleanUpRefactoringChange(String name) {
			super(name);
		}

		@Override
		public Change perform(IProgressMonitor pm) throws CoreException {
			Change[] executionChanges= getChildren();
			Map<Change, ExecutionChange> previews= new IdentityHashMap<>();
			// Validate every candidate before changing the tree or any activation state.
			for (int i= 0; i < executionChanges.length; i++) {
				if (executionChanges[i] instanceof CoordinatedCleanUpChange coordinated && coordinated.isEnabled()) {
					CompositeChange delegate= coordinated.getExecutionChange();
					previews.put(delegate, new ExecutionChange(coordinated, delegate.isEnabled()));
					executionChanges[i]= delegate;
				}
			}
			if (previews.isEmpty()) {
				return super.perform(pm);
			}
			try {
				// LTK must see the real composites while executing to retain partial Undo.
				for (Change delegate : previews.keySet()) {
					delegate.setEnabledShallow(true);
				}
				replaceChildren(executionChanges);
				return super.perform(pm);
			} finally {
				Change[] remaining= getChildren();
				for (int i= 0; i < remaining.length; i++) {
					ExecutionChange preview= previews.get(remaining[i]);
					if (preview != null) {
						remaining[i].setEnabledShallow(preview.enabled());
						remaining[i]= preview.preview();
					}
				}
				// Cancellation may return to the preview; completed children stay disposed.
				replaceChildren(remaining);
			}
		}

		private void replaceChildren(Change[] replacements) {
			for (Change child : getChildren()) {
				remove(child);
			}
			addAll(replacements);
		}
	}

	public static class CleanUpTarget {

		private final ICompilationUnit fCompilationUnit;

		public CleanUpTarget(ICompilationUnit unit) {
			fCompilationUnit= unit;
		}

		public ICompilationUnit getCompilationUnit() {
			return fCompilationUnit;
		}
	}

	public static class MultiFixTarget extends CleanUpTarget {

		private final IProblemLocation[] fProblems;

		public MultiFixTarget(ICompilationUnit unit, IProblemLocation[] problems) {
			super(unit);
			fProblems= problems;
		}

		public IProblemLocation[] getProblems() {
			return fProblems;
		}
	}

	public static class CleanUpChange extends CompilationUnitChange {

		private UndoEdit fUndoEdit;

		public CleanUpChange(String name, ICompilationUnit cunit) {
	        super(name, cunit);
        }

		@Override
		protected Change createUndoChange(UndoEdit edit, ContentStamp stampToRestore) {
		    fUndoEdit= edit;
			return super.createUndoChange(edit, stampToRestore);
		}

		public UndoEdit getUndoEdit() {
        	return fUndoEdit;
        }

		/*
		 * @see org.eclipse.ltk.core.refactoring.TextChange#perform(org.eclipse.core.runtime.IProgressMonitor)
		 */
		@Override
		public Change perform(final IProgressMonitor pm) throws CoreException {
			if (Display.getCurrent() == null) {
				final Change[] result= new Change[1];
				final CoreException[] exs= new CoreException[1];
				Display.getDefault().syncExec(() -> {
					try {
						result[0]= CleanUpChange.super.perform(pm);
					} catch (CoreException e) {
						exs[0]= e;
					}
				});

				if (exs[0] != null) {
					IStatus status= new Status(IStatus.ERROR, JavaPlugin.getPluginId(), IJavaStatusConstants.INTERNAL_ERROR, Messages.format(FixMessages.CleanUpRefactoring_exception,
							getCompilationUnit().getResource().getFullPath().toString()), exs[0]);
					throw new CoreException(status);
				}

				return result[0];
			} else {
				return super.perform(pm);
			}
		}
	}

	private static class FixCalculationException extends RuntimeException {

		private static final long serialVersionUID= 3807273310144726165L;

		private final CoreException fException;

		public FixCalculationException(CoreException exception) {
			fException= exception;
		}

		public CoreException getException() {
			return fException;
		}
	}

	private static class ParseListElement {

		private final CleanUpTarget fTarget;
		private final ICleanUp[] fCleanUpsArray;

		public ParseListElement(CleanUpTarget cleanUpTarget, ICleanUp[] cleanUps) {
			fTarget= cleanUpTarget;
			fCleanUpsArray= cleanUps;
		}

		public CleanUpTarget getTarget() {
			return fTarget;
		}

		public ICleanUp[] getCleanUps() {
			return fCleanUpsArray;
		}
	}

	private final static class CleanUpRefactoringProgressMonitor extends ProgressMonitorWrapper {

		private double fRealWork;
		private int fFlushCount;
		private final int fSize;
		private final int fIndex;

		private CleanUpRefactoringProgressMonitor(IProgressMonitor monitor, int ticks, int size, int index) {
			super(Progress.subMonitor(monitor, ticks));
			fFlushCount= 0;
			fSize= size;
			fIndex= index;
		}

		@Override
		public void internalWorked(double work) {
			fRealWork+= work;
		}

		public void flush() {
			super.internalWorked(fRealWork);
			reset();
			fFlushCount++;
		}

		public void reset() {
			fRealWork= 0.0;
		}

		@Override
		public void done() {}

		public int getIndex() {
			return fIndex + fFlushCount;
		}

		public String getSubTaskMessage(ICompilationUnit source) {
			String typeName= BasicElementLabels.getFileName(source);
			return Messages.format(FixMessages.CleanUpRefactoring_ProcessingCompilationUnit_message, new Object[] {Integer.valueOf(getIndex()), Integer.valueOf(fSize), typeName});
		}
	}

	private static class CleanUpASTRequestor extends ASTRequestor {

		private final List<ParseListElement> fUndoneElements;
		private final Hashtable<ICompilationUnit, List<CleanUpChange>> fSolutions;
		private final Hashtable<ICompilationUnit, ParseListElement> fCompilationUnitParseElementMap;
		private final CleanUpRefactoringProgressMonitor fMonitor;

		public CleanUpASTRequestor(List<ParseListElement> parseList, Hashtable<ICompilationUnit, List<CleanUpChange>> solutions, CleanUpRefactoringProgressMonitor monitor) {
			fSolutions= solutions;
			fMonitor= monitor;
			fUndoneElements= new ArrayList<>();
			fCompilationUnitParseElementMap= new Hashtable<>(parseList.size());
			for (ParseListElement element : parseList) {
				fCompilationUnitParseElementMap.put(element.getTarget().getCompilationUnit(), element);
			}
		}

		@Override
		public void acceptAST(ICompilationUnit source, CompilationUnit ast) {

			fMonitor.subTask(fMonitor.getSubTaskMessage(source));

			ICompilationUnit primary= (ICompilationUnit)source.getPrimaryElement();
			ParseListElement element= fCompilationUnitParseElementMap.get(primary);
			CleanUpTarget target= element.getTarget();

			CleanUpContext context;
			if (target instanceof MultiFixTarget) {
				context= new MultiFixContext(source, ast, ((MultiFixTarget)target).getProblems());
			} else {
				context= new CleanUpContext(source, ast);
			}
			ICleanUp[] rejectedCleanUps= calculateSolutions(context, element.getCleanUps());

			if (rejectedCleanUps.length > 0) {
				fUndoneElements.add(new ParseListElement(target, rejectedCleanUps));
				fMonitor.reset();
			} else {
				fMonitor.flush();
			}
		}

		public void acceptSource(ICompilationUnit source) {
			acceptAST(source, null);
		}

		public List<ParseListElement> getUndoneElements() {
			return fUndoneElements;
		}

		private ICleanUp[] calculateSolutions(CleanUpContext context, ICleanUp[] cleanUps) {
			List<ICleanUp>result= new ArrayList<>();
			CleanUpChange solution;
			try {
				solution= calculateChange(context, cleanUps, result, null);
			} catch (CoreException e) {
				throw new FixCalculationException(e);
			}

			if (solution != null) {
				integrateSolution(solution, context.getCompilationUnit());
			}

			return result.toArray(new ICleanUp[result.size()]);
		}

		private void integrateSolution(CleanUpChange solution, ICompilationUnit source) {
			ICompilationUnit primary= source.getPrimary();

			List<CleanUpChange> changes= fSolutions.get(primary);
			if (changes == null) {
				changes= new ArrayList<>();
				fSolutions.put(primary, changes);
			}
			changes.add(solution);
		}
	}

	private class CleanUpFixpointIterator {

		private List<ParseListElement> fParseList;
		private final Hashtable<ICompilationUnit, List<CleanUpChange>> fSolutions;
		private final Hashtable<ICompilationUnit, ICompilationUnit> fWorkingCopies; // map from primary to working copy
		private final Map<String, String> fCleanUpOptions;
		private final Map<String, String> fSeparateOptions;
		private final int fSize;
		private int fIndex;

		public CleanUpFixpointIterator(CleanUpTarget[] targets, ICleanUp[] cleanUps) {
			fSolutions= new Hashtable<>(targets.length);
			fWorkingCopies= new Hashtable<>();

			fParseList= new ArrayList<>(targets.length);
			for (CleanUpTarget target : targets) {
				fParseList.add(new ParseListElement(target, cleanUps));
			}

			fCleanUpOptions= new Hashtable<>();
			for (ICleanUp cleanUp : cleanUps) {
				CleanUpRequirements requirements= cleanUp.getRequirements();
				Map<String, String> currentCleanUpOption= requirements.getCompilerOptions();
				boolean needsSeparateOptions= requirements.requiresSeparateOptions();
				if (currentCleanUpOption != null && !needsSeparateOptions)
					fCleanUpOptions.putAll(currentCleanUpOption);
			}

			fSeparateOptions= new Hashtable<>();

			fSize= targets.length;
			fIndex= 1;
		}

		public boolean hasNext() {
			return !fParseList.isEmpty();
		}

		public void next(IProgressMonitor monitor) throws CoreException {
			List<ICompilationUnit> parseList= new ArrayList<>();
			List<ICompilationUnit> sourceList= new ArrayList<>();

			try {
				for (ParseListElement element : fParseList) {
					ICompilationUnit compilationUnit= element.getTarget().getCompilationUnit();
					if (fSolutions.containsKey(compilationUnit)) {
						if (fWorkingCopies.containsKey(compilationUnit)) {
							compilationUnit= fWorkingCopies.get(compilationUnit);
						} else {
							compilationUnit= compilationUnit.getWorkingCopy(new WorkingCopyOwner() {}, null);
							fWorkingCopies.put(compilationUnit.getPrimary(), compilationUnit);
						}
						applyChange(compilationUnit, fSolutions.get(compilationUnit.getPrimary()));
					}

					if (requiresAST(element.getCleanUps())) {
						parseList.add(compilationUnit);
					} else {
						sourceList.add(compilationUnit);
					}
				}

				CleanUpRefactoringProgressMonitor cuMonitor= new CleanUpRefactoringProgressMonitor(monitor, parseList.size() + sourceList.size(), fSize, fIndex);
				CleanUpASTRequestor requestor= new CleanUpASTRequestor(fParseList, fSolutions, cuMonitor);
				if (parseList.size() > 0) {
					ASTBatchParser parser= new ASTBatchParser() {
						@Override
						protected ASTParser createParser(IJavaProject project) {
							ASTParser result= createCleanUpASTParser();
							result.setProject(project);

							Map<String, String> options= RefactoringASTParser.getCompilerOptions(project);
							if (!fSeparateOptions.isEmpty()) {
								options.putAll(fSeparateOptions);
							} else {
								options.putAll(fCleanUpOptions);
							}
							result.setCompilerOptions(options);
							return result;
						}
					};
					try {
						ICompilationUnit[] units= parseList.toArray(new ICompilationUnit[parseList.size()]);
						parser.createASTs(units, new String[0], requestor, cuMonitor);
					} catch (FixCalculationException e) {
						throw e.getException();
					}
				}

				fSeparateOptions.clear();

				for (ICompilationUnit cu : sourceList) {
					monitor.worked(1);

					requestor.acceptSource(cu);

					if (monitor.isCanceled())
						throw new OperationCanceledException();
				}

				fParseList= requestor.getUndoneElements();
				// check if undone cleanup requires separate options in which case, set up special options.
				if (fParseList != null && !fParseList.isEmpty()) {
					ParseListElement element= fParseList.get(0);
					if (element.getCleanUps() != null && element.getCleanUps().length > 0) {
						ICleanUp cleanUp= element.getCleanUps()[0];
						if (cleanUp.getRequirements().requiresSeparateOptions()) {
							fSeparateOptions.putAll(cleanUp.getRequirements().getCompilerOptions());
						}
					}
				}

				fIndex= cuMonitor.getIndex();
			} finally {
			}
		}

		public void dispose() {
			for (ICompilationUnit cu : fWorkingCopies.values()) {
				try {
					cu.discardWorkingCopy();
				} catch (JavaModelException e) {
					JavaPlugin.log(e);
				}
			}
			fWorkingCopies.clear();
		}

		private boolean requiresAST(ICleanUp[] cleanUps) {
			for (ICleanUp cleanUp : cleanUps) {
				if (cleanUp.getRequirements().requiresAST()) {
					return true;
				}
			}
			return false;
		}

		public Change[] getResult() {

			Change[] result= new Change[fSolutions.size()];
			int i=0;
			for (Entry<ICompilationUnit, List<CleanUpChange>> entry : fSolutions.entrySet()) {
				List<CleanUpChange> changes= entry.getValue();
				ICompilationUnit unit= entry.getKey();

				int saveMode;
				if (fLeaveFilesDirty) {
					saveMode= TextFileChange.LEAVE_DIRTY;
				} else {
					saveMode= TextFileChange.KEEP_SAVE_STATE;
				}

				if (changes.size() == 1) {
					CleanUpChange change= changes.get(0);
					change.setSaveMode(saveMode);
					result[i]= change;
				} else {
					MultiStateCompilationUnitChange mscuc= new MultiStateCompilationUnitChange(getChangeName(unit), unit);
					for (CleanUpChange change : changes) {
						mscuc.addChange(createGroupFreeChange(change));
					}
					mscuc.setSaveMode(saveMode);
					result[i]= mscuc;
				}

				i++;
			}

			return result;
		}

		private TextChange createGroupFreeChange(CleanUpChange change) {
			CleanUpChange result= new CleanUpChange(change.getName(), change.getCompilationUnit());
			result.setEdit(change.getEdit());
			result.setSaveMode(change.getSaveMode());
	        return result;
        }

		private void applyChange(ICompilationUnit compilationUnit, List<CleanUpChange> changes) throws JavaModelException, CoreException {
			IDocument document= new Document(changes.get(0).getCurrentContent(new NullProgressMonitor()));
			for (CleanUpChange change : changes) {
				TextEdit edit= change.getEdit().copy();

				try {
					edit.apply(document, TextEdit.UPDATE_REGIONS);
				} catch (MalformedTreeException | BadLocationException e) {
					JavaPlugin.log(e);
				}
			}
			compilationUnit.getBuffer().setContents(document.get());
		}
	}

	private static final RefactoringTickProvider CLEAN_UP_REFACTORING_TICK_PROVIDER= new RefactoringTickProvider(1, 1, 0, 0);

	/**
	 * A clean up is considered slow if its execution lasts longer then the value of
	 * SLOW_CLEAN_UP_THRESHOLD in ms.
	 */
	private static final int SLOW_CLEAN_UP_THRESHOLD= 2000;

	private final List<ICleanUp> fCleanUps;
	private final Hashtable<IJavaProject, List<CleanUpTarget>> fProjects;
	private Change fChange;
	private boolean fLeaveFilesDirty;
	private final String fName;

	private boolean fUseOptionsFromProfile;

	public CleanUpRefactoring() {
		this(FixMessages.CleanUpRefactoring_Refactoring_name);
	}

	public CleanUpRefactoring(String name) {
		fName= name;
		fCleanUps= new ArrayList<>();
		fProjects= new Hashtable<>();
		fUseOptionsFromProfile= false;
	}

	public void setUseOptionsFromProfile(boolean enabled) {
		fUseOptionsFromProfile= enabled;
	}

	public void addCompilationUnit(ICompilationUnit unit) {
		addCleanUpTarget(new CleanUpTarget(unit));
	}

	public void addCleanUpTarget(CleanUpTarget target) {

		IJavaProject javaProject= target.getCompilationUnit().getJavaProject();
		if (!fProjects.containsKey(javaProject))
			fProjects.put(javaProject, new ArrayList<>());

		List<CleanUpTarget> targets= fProjects.get(javaProject);
		targets.add(target);
	}

	public CleanUpTarget[] getCleanUpTargets() {
		List<CleanUpTarget> result= new ArrayList<>();
		for (List<CleanUpTarget> projectTargets : fProjects.values()) {
			result.addAll(projectTargets);
		}
		return result.toArray(new CleanUpTarget[result.size()]);
	}

	public int getCleanUpTargetsSize() {
		int result= 0;
		for (List<CleanUpTarget> projectTargets : fProjects.values()) {
			result+= projectTargets.size();
		}
		return result;
	}

	public void addCleanUp(ICleanUp fix) {
		fCleanUps.add(fix);
	}

	public void clearCleanUps() {
		fCleanUps.clear();
	}

	public boolean hasCleanUps() {
		return !fCleanUps.isEmpty();
	}

	public ICleanUp[] getCleanUps() {
		return fCleanUps.toArray(new ICleanUp[fCleanUps.size()]);
	}

	public IJavaProject[] getProjects() {
		return fProjects.keySet().toArray(new IJavaProject[fProjects.size()]);
	}

	public void setLeaveFilesDirty(boolean leaveFilesDirty) {
		fLeaveFilesDirty= leaveFilesDirty;
	}

	@Override
	public String getName() {
		return fName;
	}

	@Override
	public RefactoringStatus checkInitialConditions(IProgressMonitor pm) throws CoreException, OperationCanceledException {
		if (pm != null) {
			pm.beginTask("", 1); //$NON-NLS-1$
			pm.worked(1);
			pm.done();
		}
		return new RefactoringStatus();
	}

	@Override
	public Change createChange(IProgressMonitor pm) throws CoreException, OperationCanceledException {
		if (pm != null) {
			pm.beginTask("", 1); //$NON-NLS-1$
			pm.worked(1);
			pm.done();
		}
		return fChange;
	}

	@Override
	public RefactoringStatus checkFinalConditions(IProgressMonitor pm) throws CoreException, OperationCanceledException {

		if (pm == null)
			pm= new NullProgressMonitor();

		if (fProjects.isEmpty() || fCleanUps.isEmpty()) {
			pm.beginTask("", 1); //$NON-NLS-1$
			pm.worked(1);
			pm.done();
			fChange= new NullChange();

			return new RefactoringStatus();
		}

		int cuCount= getCleanUpTargetsSize();

		RefactoringStatus result= new RefactoringStatus();

		ICleanUp[] cleanUps= getCleanUps();
		boolean expandsScope= supportsScopeExpansion(cleanUps);
		pm.beginTask("", expandsScope ? IProgressMonitor.UNKNOWN : cuCount * 2 * fCleanUps.size() + 4 * cleanUps.length); //$NON-NLS-1$
		try {
			DynamicValidationStateChange change= new CleanUpRefactoringChange(getName());
			change.setSchedulingRule(getSchedulingRule());
			for (Entry<IJavaProject, List<CleanUpTarget>> entry : fProjects.entrySet()) {
				IJavaProject project= entry.getKey();
				List<CleanUpTarget> targetsList= entry.getValue();
				if (fUseOptionsFromProfile) {
					result.merge(setOptionsFromProfile(project, cleanUps));
					if (result.hasFatalError())
						return result;
				}
				CleanUpTarget[] targets= targetsList.toArray(new CleanUpTarget[targetsList.size()]);
				if (expandsScope) {
					// The wizard can change options and recalculate from the original selection.
					targets= expandCleanUpTargets(project, targets, cleanUps, Progress.subMonitor(pm, cleanUps.length));
				}
				result.merge(checkPreConditions(project, targets, Progress.subMonitor(pm, 3 * cleanUps.length)));
				if (result.hasFatalError())
					return result;
				Change[] changes= cleanUpProject(project, targets, cleanUps, pm);
				Map<ICompilationUnit, Set<ICompilationUnit>> moduleChangeSources= new LinkedHashMap<>();
				changes= addModuleChanges(changes, cleanUps, moduleChangeSources);
				List<CoordinatedCleanUpPreview> previews= getCoordinatedCleanUpPreviews(project, cleanUps);
				changes= groupCoordinatedChanges(changes, previews, moduleChangeSources);
				result.merge(checkPostConditions(Progress.subMonitor(pm, cleanUps.length)));
				if (result.hasFatalError())
					return result;
				for (Change c : changes) {
					change.add(c);
				}
			}
			fChange= change;

			List<IResource> files= new ArrayList<>();
			findFilesToBeModified(change, files);
			result.merge(Checks.validateModifiesFiles(files.toArray(new IFile[files.size()]), getValidationContext(), pm));
		} finally {
			pm.done();
		}

		return result;
	}

	private Change[] addModuleChanges(Change[] changes, ICleanUp[] cleanUps,
			Map<ICompilationUnit, Set<ICompilationUnit>> moduleChangeSources) throws CoreException {
		List<Change> allChanges= new ArrayList<>();
		for (ICleanUp cleanUp : cleanUps) {
			if (cleanUp instanceof ImportsCleanUp importsCleanUp) {
				for (CompilationUnitChange moduleChange : importsCleanUp.createModuleChanges()) {
					ICompilationUnit module= moduleChange.getCompilationUnit().getPrimary();
					moduleChangeSources.computeIfAbsent(module, _ -> new LinkedHashSet<>())
							.addAll(importsCleanUp.getModuleChangeSources(module));
					CleanUpChange combined= new CleanUpChange(moduleChange.getName(), moduleChange.getCompilationUnit());
					TextEdit edit= moduleChange.getEdit();
					int existingIndex= -1;
					for (int i= 0; i < changes.length; i++) {
						if (changes[i] instanceof CompilationUnitChange current && current.getCompilationUnit().equals(moduleChange.getCompilationUnit())) {
							edit= TextEditUtil.merge(current.getEdit(), edit);
							existingIndex= i;
							break;
						}
					}
					combined.setEdit(edit);
					if (existingIndex != -1) {
						copyChangeGroups(combined, (CompilationUnitChange) changes[existingIndex]);
					}
					combined.setSaveMode(fLeaveFilesDirty ? TextFileChange.LEAVE_DIRTY : TextFileChange.KEEP_SAVE_STATE);
					copyChangeGroups(combined, moduleChange);
					if (existingIndex == -1) {
						allChanges.add(combined);
					} else {
						changes[existingIndex]= combined;
					}
				}
			}
		}
		allChanges.addAll(Arrays.asList(changes));
		return allChanges.toArray(new Change[allChanges.size()]);
	}

	private static Map<ICompilationUnit, List<ModuleChangeDependencies>> indexModuleChanges(
			Map<ICompilationUnit, Set<ICompilationUnit>> moduleChangeSources) {
		Map<ICompilationUnit, List<ModuleChangeDependencies>> result= new HashMap<>();
		int order= 0;
		for (Entry<ICompilationUnit, Set<ICompilationUnit>> entry : moduleChangeSources.entrySet()) {
			ModuleChangeDependencies dependencies= new ModuleChangeDependencies(entry.getKey(), entry.getValue(), order++);
			result.computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>()).add(dependencies);
			for (ICompilationUnit unit : entry.getValue()) {
				if (!unit.equals(entry.getKey())) {
					result.computeIfAbsent(unit, ignored -> new ArrayList<>()).add(dependencies);
				}
			}
		}
		return result;
	}

	private static boolean supportsScopeExpansion(ICleanUp[] cleanUps) {
		for (ICleanUp cleanUp : cleanUps) {
			if (findScopeExpansionMethod(cleanUp) != null) {
				return true;
			}
		}
		return false;
	}

	private CleanUpTarget[] expandCleanUpTargets(IJavaProject project, CleanUpTarget[] initialTargets,
			ICleanUp[] cleanUps, IProgressMonitor monitor) throws CoreException {
		Map<ICompilationUnit, CleanUpTarget> targetsByUnit= new LinkedHashMap<>();
		for (CleanUpTarget target : initialTargets) {
			targetsByUnit.put(target.getCompilationUnit().getPrimary(), target);
		}

		boolean changed;
		do {
			changed= false;
			List<ICompilationUnit> currentScope= targetsByUnit.keySet().stream().toList();
			for (ICleanUp cleanUp : cleanUps) {
				Collection<?> discovered= invokeScopeExpansion(cleanUp, project, currentScope, monitor);
				for (Object candidate : discovered) {
					if (!(candidate instanceof ICompilationUnit unit)) {
						throw invalidScopeProvider(cleanUp, "returned an element that is not an ICompilationUnit", null); //$NON-NLS-1$
					}
					ICompilationUnit primary= unit.getPrimary();
					if (!project.equals(primary.getJavaProject())) {
						throw invalidScopeProvider(cleanUp, "returned a compilation unit from another Java project", null); //$NON-NLS-1$
					}
					if (!primary.exists()) {
						throw invalidScopeProvider(cleanUp, "returned a compilation unit that does not exist", null); //$NON-NLS-1$
					}
					if (!targetsByUnit.containsKey(primary)) {
						targetsByUnit.put(primary, new CleanUpTarget(primary));
						changed= true;
					}
				}
				if (monitor.isCanceled()) {
					throw new OperationCanceledException();
				}
				monitor.worked(1);
			}
		} while (changed);

		return targetsByUnit.values().toArray(new CleanUpTarget[targetsByUnit.size()]);
	}

	private static Collection<?> invokeScopeExpansion(ICleanUp cleanUp, IJavaProject project,
			Collection<ICompilationUnit> currentScope, IProgressMonitor monitor) throws CoreException {
		Method method= findScopeExpansionMethod(cleanUp);
		if (method == null) {
			return List.of();
		}
		try {
			Object result= method.invoke(cleanUp, project, List.copyOf(currentScope), monitor);
			if (result == null) {
				return List.of();
			}
			if (result instanceof Collection<?> collection) {
				return collection;
			}
			throw invalidScopeProvider(cleanUp, "did not return a Collection", null); //$NON-NLS-1$
		} catch (IllegalAccessException | IllegalArgumentException e) {
			throw invalidScopeProvider(cleanUp, "could not be invoked", e); //$NON-NLS-1$
		} catch (InvocationTargetException e) {
			Throwable cause= e.getCause();
			if (cause instanceof CoreException coreException) {
				throw coreException;
			}
			if (cause instanceof OperationCanceledException canceledException) {
				throw canceledException;
			}
			throw invalidScopeProvider(cleanUp, "failed while expanding the cleanup scope", cause); //$NON-NLS-1$
		}
	}

	private static Method findScopeExpansionMethod(ICleanUp cleanUp) {
		try {
			return cleanUp.getClass().getMethod(EXPAND_CLEAN_UP_SCOPE_METHOD, IJavaProject.class,
					Collection.class, IProgressMonitor.class);
		} catch (NoSuchMethodException e) {
			return null;
		}
	}

	private static CoreException invalidScopeProvider(ICleanUp cleanUp, String detail, Throwable cause) {
		String message= "Invalid multi-file cleanup scope provider " + cleanUp.getClass().getName() + ": " + detail; //$NON-NLS-1$ //$NON-NLS-2$
		return new CoreException(new Status(IStatus.ERROR, JavaPlugin.getPluginId(),
				IJavaStatusConstants.INTERNAL_ERROR, message, cause));
	}

	private static List<CoordinatedCleanUpPreview> getCoordinatedCleanUpPreviews(IJavaProject project,
			ICleanUp[] cleanUps) throws CoreException {
		List<CoordinatedCleanUpPreview> result= new ArrayList<>();
		Set<String> ids= new HashSet<>();
		for (ICleanUp cleanUp : cleanUps) {
			for (CoordinatedCleanUpPreview preview : invokeCoordinatedCleanUpPreviews(cleanUp, project)) {
				if (!ids.add(preview.id())) {
					throw invalidCoordinatedPreview(cleanUp,
							"returned the duplicate candidate id " + preview.id(), null); //$NON-NLS-1$
				}
				result.add(preview);
			}
		}
		result.sort((left, right) -> left.id().compareTo(right.id()));
		return result;
	}

	private static List<CoordinatedCleanUpPreview> invokeCoordinatedCleanUpPreviews(ICleanUp cleanUp,
			IJavaProject project) throws CoreException {
		Method method= findCoordinatedCleanUpPreviewMethod(cleanUp);
		if (method == null) {
			return List.of();
		}
		try {
			Object value= method.invoke(cleanUp, project);
			if (value == null) {
				return List.of();
			}
			if (value instanceof Map<?, ?> map) {
				CoordinatedCleanUpPreview preview= parseCoordinatedCleanUpPreview(cleanUp, project, map);
				return preview == null ? List.of() : List.of(preview);
			}
			if (value instanceof Collection<?> collection) {
				List<CoordinatedCleanUpPreview> previews= new ArrayList<>();
				for (Object element : collection) {
					if (!(element instanceof Map<?, ?> map)) {
						throw invalidCoordinatedPreview(cleanUp,
								"contains an element that is not a Map", null); //$NON-NLS-1$
					}
					CoordinatedCleanUpPreview preview= parseCoordinatedCleanUpPreview(cleanUp, project, map);
					if (preview != null) {
						previews.add(preview);
					}
				}
				return List.copyOf(previews);
			}
			throw invalidCoordinatedPreview(cleanUp,
					"did not return a Map or a Collection of Maps", null); //$NON-NLS-1$
		} catch (IllegalAccessException | IllegalArgumentException e) {
			throw invalidCoordinatedPreview(cleanUp, "could not be invoked", e); //$NON-NLS-1$
		} catch (InvocationTargetException e) {
			Throwable cause= e.getCause();
			if (cause instanceof CoreException coreException) {
				throw coreException;
			}
			if (cause instanceof OperationCanceledException canceledException) {
				throw canceledException;
			}
			throw invalidCoordinatedPreview(cleanUp, "failed while describing coordinated changes", cause); //$NON-NLS-1$
		}
	}

	private static CoordinatedCleanUpPreview parseCoordinatedCleanUpPreview(ICleanUp cleanUp,
			IJavaProject project, Map<?, ?> map) throws CoreException {
		String id= requiredPreviewString(cleanUp, map, PREVIEW_ID);
		String name= optionalPreviewString(cleanUp, map, PREVIEW_NAME, id);
		if (name.isBlank()) {
			throw invalidCoordinatedPreview(cleanUp,
					"requires a non-blank String value for " + PREVIEW_NAME, null); //$NON-NLS-1$
		}
		String description= optionalPreviewString(cleanUp, map, PREVIEW_DESCRIPTION, ""); //$NON-NLS-1$
		List<ICompilationUnit> units= previewCompilationUnits(cleanUp, project,
				map.get(PREVIEW_COMPILATION_UNITS));
		List<String> details= previewDetails(cleanUp, map.get(PREVIEW_DETAILS));
		if (units.isEmpty()) {
			return null;
		}
		return new CoordinatedCleanUpPreview(id, name, description, units, details);
	}

	private static Method findCoordinatedCleanUpPreviewMethod(ICleanUp cleanUp) {
		try {
			return cleanUp.getClass().getMethod(COORDINATED_CLEAN_UP_PREVIEW_METHOD, IJavaProject.class);
		} catch (NoSuchMethodException e) {
			return null;
		}
	}

	private static String requiredPreviewString(ICleanUp cleanUp, Map<?, ?> map, String key)
			throws CoreException {
		Object value= map.get(key);
		if (value instanceof String string && !string.isBlank()) {
			return string;
		}
		throw invalidCoordinatedPreview(cleanUp,
				"requires a non-blank String value for " + key, null); //$NON-NLS-1$
	}

	private static String optionalPreviewString(ICleanUp cleanUp, Map<?, ?> map, String key,
			String defaultValue) throws CoreException {
		Object value= map.get(key);
		if (value == null) {
			return defaultValue;
		}
		if (value instanceof String string) {
			return string;
		}
		throw invalidCoordinatedPreview(cleanUp, "requires a String value for " + key, null); //$NON-NLS-1$
	}

	private static List<ICompilationUnit> previewCompilationUnits(ICleanUp cleanUp, IJavaProject project,
			Object value) throws CoreException {
		if (!(value instanceof Collection<?> collection)) {
			throw invalidCoordinatedPreview(cleanUp,
					"requires a Collection value for " + PREVIEW_COMPILATION_UNITS, null); //$NON-NLS-1$
		}
		Set<ICompilationUnit> result= new LinkedHashSet<>();
		for (Object element : collection) {
			if (!(element instanceof ICompilationUnit unit)) {
				throw invalidCoordinatedPreview(cleanUp,
						"contains an element that is not an ICompilationUnit", null); //$NON-NLS-1$
			}
			ICompilationUnit primary= unit.getPrimary();
			if (!project.equals(primary.getJavaProject())) {
				throw invalidCoordinatedPreview(cleanUp,
						"contains a compilation unit from another Java project", null); //$NON-NLS-1$
			}
			if (!primary.exists()) {
				throw invalidCoordinatedPreview(cleanUp,
						"contains a compilation unit that does not exist", null); //$NON-NLS-1$
			}
			result.add(primary);
		}
		return List.copyOf(result);
	}

	private static List<String> previewDetails(ICleanUp cleanUp, Object value) throws CoreException {
		if (value == null) {
			return List.of();
		}
		if (!(value instanceof Collection<?> collection)) {
			throw invalidCoordinatedPreview(cleanUp,
					"requires a Collection value for " + PREVIEW_DETAILS, null); //$NON-NLS-1$
		}
		List<String> result= new ArrayList<>();
		for (Object element : collection) {
			if (!(element instanceof String detail) || detail.isBlank()) {
				throw invalidCoordinatedPreview(cleanUp,
						"contains a detail that is not a non-blank String", null); //$NON-NLS-1$
			}
			result.add(detail);
		}
		return List.copyOf(result);
	}

	private static CoreException invalidCoordinatedPreview(ICleanUp cleanUp, String detail,
			Throwable cause) {
		String message= "Invalid coordinated cleanup preview provider " + cleanUp.getClass().getName() //$NON-NLS-1$
				+ ": " + detail; //$NON-NLS-1$
		return new CoreException(new Status(IStatus.ERROR, JavaPlugin.getPluginId(),
				IJavaStatusConstants.INTERNAL_ERROR, message, cause));
	}

	private static Change[] groupCoordinatedChanges(Change[] changes,
			List<CoordinatedCleanUpPreview> previews,
			Map<ICompilationUnit, Set<ICompilationUnit>> moduleChangeSources) {
		if (changes.length == 0 || previews.isEmpty()) {
			return changes;
		}

		Map<ICompilationUnit, List<ModuleChangeDependencies>> moduleDependencies= indexModuleChanges(moduleChangeSources);
		List<CoordinatedPreviewComponent> components= new ArrayList<>();
		for (CoordinatedCleanUpPreview preview : previews) {
			List<CoordinatedPreviewComponent> overlaps= new ArrayList<>();
			for (CoordinatedPreviewComponent component : components) {
				if (component.overlaps(preview)) {
					overlaps.add(component);
				}
			}
			if (overlaps.isEmpty()) {
				CoordinatedPreviewComponent component= new CoordinatedPreviewComponent();
				component.add(preview, moduleDependencies);
				components.add(component);
			} else {
				CoordinatedPreviewComponent target= overlaps.get(0);
				target.add(preview, moduleDependencies);
				for (int i= 1; i < overlaps.size(); i++) {
					CoordinatedPreviewComponent other= overlaps.get(i);
					target.merge(other);
					components.remove(other);
				}
			}
		}

		Map<CoordinatedPreviewComponent, List<Change>> changesByComponent= new LinkedHashMap<>();
		Map<Change, CoordinatedPreviewComponent> componentByChange= new LinkedHashMap<>();
		Map<CoordinatedPreviewComponent, Integer> firstChangeIndex= new LinkedHashMap<>();
		for (int changeIndex= 0; changeIndex < changes.length; changeIndex++) {
			Change change= changes[changeIndex];
			ICompilationUnit unit= getChangedCompilationUnit(change);
			if (unit == null) {
				continue;
			}
			for (CoordinatedPreviewComponent component : components) {
				if (component.compilationUnits.contains(unit)) {
					changesByComponent.computeIfAbsent(component, ignored -> new ArrayList<>()).add(change);
					componentByChange.put(change, component);
					firstChangeIndex.putIfAbsent(component, Integer.valueOf(changeIndex));
					break;
				}
			}
		}

		List<Integer> coordinatedSlots= firstChangeIndex.values().stream().sorted().toList();
		List<CoordinatedPreviewComponent> orderedComponents= components.stream()
				.filter(changesByComponent::containsKey)
				.toList();
		Map<Integer, Change> coordinatedBySlot= new LinkedHashMap<>();
		for (int index= 0; index < orderedComponents.size(); index++) {
			CoordinatedPreviewComponent component= orderedComponents.get(index);
			coordinatedBySlot.put(coordinatedSlots.get(index),
					createCoordinatedChange(component, changesByComponent.get(component)));
		}

		List<Change> result= new ArrayList<>(changes.length);
		for (int changeIndex= 0; changeIndex < changes.length; changeIndex++) {
			Change change= changes[changeIndex];
			CoordinatedPreviewComponent component= componentByChange.get(change);
			if (component == null) {
				result.add(change);
			} else {
				Change coordinated= coordinatedBySlot.get(Integer.valueOf(changeIndex));
				if (coordinated != null) {
					result.add(coordinated);
				}
			}
		}
		return result.toArray(new Change[result.size()]);
	}

	private static CoordinatedCleanUpChange createCoordinatedChange(
			CoordinatedPreviewComponent component, List<Change> changes) {
		List<String> candidateIds= component.previews.stream()
				.map(CoordinatedCleanUpPreview::id)
				.toList();
		String name;
		if (component.previews.size() == 1) {
			name= component.previews.get(0).name();
		} else {
			name= Messages.format(FixMessages.CleanUpRefactoring_coordinated_changes, component.previews.stream()
					.map(CoordinatedCleanUpPreview::name)
					.distinct()
					.reduce((left, right) -> left + ", " + right) //$NON-NLS-1$
					.orElse(FixMessages.CleanUpRefactoring_coordinated_migration));
		}
		String description= component.previews.stream()
				.map(CoordinatedCleanUpPreview::description)
				.filter(value -> !value.isBlank())
				.distinct()
				.reduce((left, right) -> left + System.lineSeparator() + right)
				.orElse(""); //$NON-NLS-1$
		List<String> details= component.previews.stream()
				.flatMap(preview -> preview.details().stream())
				.distinct()
				.toList();
		List<ICompilationUnit> units= List.copyOf(component.compilationUnits);
		Map<ICompilationUnit, Integer> unitIndexes= new HashMap<>();
		for (int i= 0; i < units.size(); i++) {
			unitIndexes.put(units.get(i), i);
		}
		List<Change> orderedChanges= new ArrayList<>(changes);
		orderedChanges.sort((left, right) -> {
			int leftIndex= unitIndexes.getOrDefault(getChangedCompilationUnit(left), -1);
			int rightIndex= unitIndexes.getOrDefault(getChangedCompilationUnit(right), -1);
			int unitOrder= Integer.compare(leftIndex, rightIndex);
			if (unitOrder != 0) {
				return unitOrder;
			}
			return left.getName().compareTo(right.getName());
		});
		return new CoordinatedCleanUpChange(name, description, candidateIds, details, units,
				orderedChanges.toArray(new Change[orderedChanges.size()]));
	}

	private static ICompilationUnit getChangedCompilationUnit(Change change) {
		if (change instanceof CompilationUnitChange compilationUnitChange) {
			return compilationUnitChange.getCompilationUnit().getPrimary();
		}
		if (change instanceof MultiStateCompilationUnitChange multiState) {
			return multiState.getCompilationUnit().getPrimary();
		}
		ICompilationUnit unit= change.getAdapter(ICompilationUnit.class);
		return unit == null ? null : unit.getPrimary();
	}

	private void findFilesToBeModified(Change change, List<IResource> result) throws JavaModelException {
		if (change instanceof CompositeChange composite) {
			for (Change child : composite.getChildren()) {
				findFilesToBeModified(child, result);
			}
		} else if (change instanceof CoordinatedCleanUpChange coordinated) {
			for (Change child : coordinated.getChanges()) {
				findFilesToBeModified(child, result);
			}
		} else if (change instanceof MultiStateCompilationUnitChange multiState) {
			result.add(multiState.getCompilationUnit().getCorrespondingResource());
		} else if (change instanceof CompilationUnitChange compilationUnitChange) {
			result.add(compilationUnitChange.getCompilationUnit().getCorrespondingResource());
		}
	}

	private Change[] cleanUpProject(IJavaProject project, CleanUpTarget[] targets, ICleanUp[] cleanUps, IProgressMonitor monitor) throws CoreException {
		CleanUpFixpointIterator iter= new CleanUpFixpointIterator(targets, cleanUps);

		IProgressMonitor subMonitor= Progress.subMonitor(monitor, 2 * targets.length * cleanUps.length);
		subMonitor.beginTask("", targets.length); //$NON-NLS-1$
		subMonitor.subTask(Messages.format(FixMessages.CleanUpRefactoring_Parser_Startup_message, BasicElementLabels.getResourceName(project.getProject())));
		try {
			while (iter.hasNext()) {
				iter.next(subMonitor);
			}

			return iter.getResult();
		} finally {
			iter.dispose();
			subMonitor.done();
		}
	}

	private RefactoringStatus setOptionsFromProfile(IJavaProject javaProject, ICleanUp[] cleanUps) {
		Map<String, String> options= CleanUpPreferenceUtil.loadOptions(new ProjectScope(javaProject.getProject()));
		if (options == null)
			return RefactoringStatus.createFatalErrorStatus(Messages.format(FixMessages.CleanUpRefactoring_could_not_retrive_profile, BasicElementLabels.getResourceName(javaProject.getProject())));

		CleanUpOptions cleanUpOptions= new MapCleanUpOptions(options);
		for (ICleanUp cleanUp : cleanUps) {
			cleanUp.setOptions(cleanUpOptions);
		}

		return new RefactoringStatus();
	}

	private RefactoringStatus checkPreConditions(IJavaProject javaProject, CleanUpTarget[] targets, IProgressMonitor monitor) throws CoreException {
		RefactoringStatus result= new RefactoringStatus();

		ICompilationUnit[] compilationUnits= new ICompilationUnit[targets.length];
		for (int i= 0; i < targets.length; i++) {
			compilationUnits[i]= targets[i].getCompilationUnit();
		}

		ICleanUp[] cleanUps= getCleanUps();
		monitor.beginTask("", compilationUnits.length * cleanUps.length); //$NON-NLS-1$
		monitor.subTask(Messages.format(FixMessages.CleanUpRefactoring_Initialize_message, BasicElementLabels.getResourceName(javaProject.getProject())));
		try {
			for (ICleanUp cleanUp : cleanUps) {
				result.merge(cleanUp.checkPreConditions(javaProject, compilationUnits, Progress.subMonitor(monitor, compilationUnits.length)));
				if (result.hasFatalError())
					return result;
			}
		} finally {
			monitor.done();
		}

		return result;
	}

	private RefactoringStatus checkPostConditions(IProgressMonitor monitor) throws CoreException {
		RefactoringStatus result= new RefactoringStatus();

		ICleanUp[] cleanUps= getCleanUps();
		monitor.beginTask("", cleanUps.length); //$NON-NLS-1$
		monitor.subTask(FixMessages.CleanUpRefactoring_checkingPostConditions_message);
		try {
			for (ICleanUp cleanUp : cleanUps) {
				result.merge(cleanUp.checkPostConditions(Progress.subMonitor(monitor, 1)));
			}
		} finally {
			monitor.done();
		}
		return result;
	}

	private static String getChangeName(ICompilationUnit compilationUnit) {
		StringBuffer buf= new StringBuffer();
		JavaElementLabels.getCompilationUnitLabel(compilationUnit, JavaElementLabels.ALL_DEFAULT, buf);
		buf.append(JavaElementLabels.CONCAT_STRING);

		StringBuffer buf2= new StringBuffer();
		JavaElementLabels.getPackageFragmentLabel((IPackageFragment)compilationUnit.getParent(), JavaElementLabels.P_QUALIFIED, buf2);
		buf.append(buf2.toString().replace('.', '/'));

		return buf.toString();
	}

	public static CleanUpChange calculateChange(CleanUpContext context, ICleanUp[] cleanUps, List<ICleanUp> undoneCleanUps, HashSet<ICleanUp> slowCleanUps) throws CoreException {
		if (cleanUps.length == 0)
			return null;

		CleanUpChange solution= null;
		int i= 0;
		do {
			ICleanUp cleanUp= cleanUps[i];
			ICleanUpFix fix;
			if (slowCleanUps != null) {
				long timeBefore= System.currentTimeMillis();
				fix= cleanUp.createFix(context);
				if (System.currentTimeMillis() - timeBefore > SLOW_CLEAN_UP_THRESHOLD)
					slowCleanUps.add(cleanUp);
			} else {
				fix= cleanUp.createFix(context);
			}
			if (fix != null) {
				CompilationUnitChange current= fix.createChange(null);
				TextEdit currentEdit= current.getEdit();

				if (solution != null) {
					if (TextEditUtil.overlaps(currentEdit, solution.getEdit())) {
						undoneCleanUps.add(cleanUp);
					} else {
						CleanUpChange merge= new CleanUpChange(FixMessages.CleanUpRefactoring_clean_up_multi_chang_name, context.getCompilationUnit());
						merge.setEdit(TextEditUtil.merge(currentEdit, solution.getEdit()));

						copyChangeGroups(merge, solution);
						copyChangeGroups(merge, current);

						solution= merge;
					}
				} else {
					solution= new CleanUpChange(current.getName(), context.getCompilationUnit());
					solution.setEdit(currentEdit);

					copyChangeGroups(solution, current);
				}
			}
			i++;
		} while (i < cleanUps.length && (context.getAST() == null || !cleanUps[i].getRequirements().requiresFreshAST()));

		for (; i < cleanUps.length; i++) {
			undoneCleanUps.add(cleanUps[i]);
		}
		return solution;
	}

	private static void copyChangeGroups(CompilationUnitChange target, CompilationUnitChange source) {
		for (TextEditBasedChangeGroup changeGroup : source.getChangeGroups()) {
			TextEditGroup textEditGroup= changeGroup.getTextEditGroup();
			TextEditGroup newGroup;
			if (textEditGroup instanceof CategorizedTextEditGroup) {
				String label= textEditGroup.getName();
				newGroup= new CategorizedTextEditGroup(label, changeGroup.getGroupCategorySet());
			} else {
				newGroup= new TextEditGroup(textEditGroup.getName());
			}
			for (TextEdit textEdit : textEditGroup.getTextEdits()) {
				newGroup.addTextEdit(textEdit);
			}
			target.addTextEditGroup(newGroup);
		}
	}

	@Override
	protected RefactoringTickProvider doGetRefactoringTickProvider() {
		return CLEAN_UP_REFACTORING_TICK_PROVIDER;
	}

	@Override
	public ISchedulingRule getSchedulingRule() {
		return ResourcesPlugin.getWorkspace().getRoot();
	}

	public static ASTParser createCleanUpASTParser() {
		ASTParser result= ASTParser.newParser(IASTSharedValues.SHARED_AST_LEVEL);

		result.setResolveBindings(true);
		result.setStatementsRecovery(IASTSharedValues.SHARED_AST_STATEMENT_RECOVERY);
		result.setBindingsRecovery(IASTSharedValues.SHARED_BINDING_RECOVERY);

		return result;
	}

}
