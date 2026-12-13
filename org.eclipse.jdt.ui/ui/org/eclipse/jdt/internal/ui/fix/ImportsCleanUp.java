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
package org.eclipse.jdt.internal.ui.fix;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;

import org.eclipse.ltk.core.refactoring.RefactoringStatus;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.refactoring.CompilationUnitChange;

import org.eclipse.jdt.internal.corext.codemanipulation.CodeGenerationSettings;
import org.eclipse.jdt.internal.corext.fix.CleanUpConstants;
import org.eclipse.jdt.internal.corext.fix.ImportsFix;

import org.eclipse.jdt.ui.cleanup.CleanUpContext;
import org.eclipse.jdt.ui.cleanup.CleanUpRequirements;
import org.eclipse.jdt.ui.cleanup.ICleanUpFix;

import org.eclipse.jdt.internal.ui.preferences.JavaPreferencesSettings;
import org.eclipse.jdt.internal.ui.text.correction.proposals.AddModuleRequiresCorrectionProposalCore;

public class ImportsCleanUp extends AbstractCleanUp {

	private CodeGenerationSettings fCodeGeneratorSettings;
	private RefactoringStatus fStatus;
	private Map<ICompilationUnit, Set<String>> fRequiredModules;
	private Map<ICompilationUnit, Set<ICompilationUnit>> fModuleChangeSources;

	public ImportsCleanUp(Map<String, String> options) {
		super(options);
    }

	public ImportsCleanUp() {
		super();
    }

	@Override
	public CleanUpRequirements getRequirements() {
		boolean isOrganizeImports= isEnabled(CleanUpConstants.ORGANIZE_IMPORTS);
		return new CleanUpRequirements(isOrganizeImports, isOrganizeImports, false, null);
	}

    @Override
	public ICleanUpFix createFix(CleanUpContext context) throws CoreException {
    	CompilationUnit compilationUnit= context.getAST();
    	if (compilationUnit == null)
    		return null;

		Map<ICompilationUnit, Set<String>> requiredModules= fRequiredModules == null ? null : new HashMap<>();
		ICleanUpFix fix= ImportsFix.createCleanUp(compilationUnit, fCodeGeneratorSettings,
				isEnabled(CleanUpConstants.ORGANIZE_IMPORTS), fStatus, requiredModules);
		if (requiredModules != null) {
			for (Map.Entry<ICompilationUnit, Set<String>> entry : requiredModules.entrySet()) {
				ICompilationUnit module= entry.getKey().getPrimary();
				fRequiredModules.computeIfAbsent(module, _ -> new HashSet<>()).addAll(entry.getValue());
				fModuleChangeSources.computeIfAbsent(module, _ -> new LinkedHashSet<>())
						.add(context.getCompilationUnit().getPrimary());
			}
		}
		return fix;
	}

    @Override
	public RefactoringStatus checkPreConditions(IJavaProject project, ICompilationUnit[] compilationUnits, IProgressMonitor monitor) throws CoreException {

		if (isEnabled(CleanUpConstants.ORGANIZE_IMPORTS)) {
    		fCodeGeneratorSettings= JavaPreferencesSettings.getCodeGenerationSettings(project);
    		fStatus= new RefactoringStatus();
			fRequiredModules= new HashMap<>();
			fModuleChangeSources= new HashMap<>();
		}

		return super.checkPreConditions(project, compilationUnits, monitor);
    }

    @Override
	public RefactoringStatus checkPostConditions(IProgressMonitor monitor) throws CoreException {
    	fCodeGeneratorSettings= null;
		fRequiredModules= null;
		fModuleChangeSources= null;
    	try {
	    	if (fStatus == null || fStatus.isOK()) {
	    		return super.checkPostConditions(monitor);
	    	} else {
	    		return fStatus;
	    	}
    	} finally {
    		fStatus= null;
    	}
    }

	public List<CompilationUnitChange> createModuleChanges() throws CoreException {
		if (fRequiredModules == null) {
			return List.of();
		}
		List<CompilationUnitChange> changes= new ArrayList<>();
		String description= MultiFixMessages.ImportsCleanUp_OrganizeImports_Description;
		for (Map.Entry<ICompilationUnit, Set<String>> entry : fRequiredModules.entrySet()) {
			AddModuleRequiresCorrectionProposalCore proposal= new AddModuleRequiresCorrectionProposalCore(entry.getValue(), description, description, entry.getKey(), 0);
			CompilationUnitChange change= (CompilationUnitChange) proposal.getChange();
			if (change != null) {
				changes.add(change);
			}
		}
		return changes;
	}

	public Set<ICompilationUnit> getModuleChangeSources(ICompilationUnit module) {
		return fModuleChangeSources == null ? Set.of()
				: Set.copyOf(fModuleChangeSources.getOrDefault(module.getPrimary(), Set.of()));
	}

    @Override
	public String[] getStepDescriptions() {
    	if (isEnabled(CleanUpConstants.ORGANIZE_IMPORTS))
    		return new String[] {MultiFixMessages.ImportsCleanUp_OrganizeImports_Description};

	    return null;
    }

    @Override
	public String getPreview() {
    	StringBuilder buf= new StringBuilder();

		if (isEnabled(CleanUpConstants.ORGANIZE_IMPORTS)) {
			buf.append("import org.model.Engine;\n"); //$NON-NLS-1$
		} else {
			buf.append("import org.model.*;\n"); //$NON-NLS-1$
		}

		return buf.toString();
    }

}
