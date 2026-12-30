/*******************************************************************************
 * Copyright (c) 2026 IBM Corporation and others.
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
package org.eclipse.jdt.ui.tests.packageview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.eclipse.jdt.testplugin.JavaProjectHelper;

import org.eclipse.core.commands.ExecutionEvent;

import org.eclipse.core.runtime.NullProgressMonitor;

import org.eclipse.core.expressions.EvaluationContext;

import org.eclipse.jface.viewers.StructuredSelection;

import org.eclipse.ui.ISources;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;

import org.eclipse.jdt.internal.ui.commands.CreatePackageInfoHandler;

/**
 * Tests for {@link CreatePackageInfoHandler}.
 */
public class CreatePackageInfoHandlerTest {

	private static final String PACKAGE_INFO= "package-info.java";

	private IJavaProject fJProject;

	private IPackageFragmentRoot fSourceFolder;

	@BeforeEach
	public void setUp() throws Exception {
		fJProject= JavaProjectHelper.createJavaProject(getClass().getSimpleName(), "bin");
		fSourceFolder= JavaProjectHelper.addSourceContainer(fJProject, "src");
	}

	@AfterEach
	public void tearDown() throws Exception {
		JavaProjectHelper.delete(fJProject);
	}

	private static ExecutionEvent createEvent(Object... selectedElements) {
		EvaluationContext context= new EvaluationContext(null, new Object());
		context.addVariable(ISources.ACTIVE_CURRENT_SELECTION_NAME, new StructuredSelection(selectedElements));
		return new ExecutionEvent(null, Collections.emptyMap(), null, context);
	}

	@Test
	public void testCreatesPackageInfoInSelectedPackage() throws Exception {
		IPackageFragment pack= fSourceFolder.createPackageFragment("test1", false, new NullProgressMonitor());

		new CreatePackageInfoHandler().execute(createEvent(pack));

		ICompilationUnit packageInfo= pack.getCompilationUnit(PACKAGE_INFO);
		assertTrue(packageInfo.exists(), "package-info.java must be created");
		assertTrue(packageInfo.getSource().contains("package test1;"), "unexpected content: " + packageInfo.getSource());
	}

	@Test
	public void testDoesNotOverwriteExistingPackageInfo() throws Exception {
		IPackageFragment pack= fSourceFolder.createPackageFragment("test1", false, new NullProgressMonitor());
		String existing= "/** existing */\npackage test1;\n";
		pack.createCompilationUnit(PACKAGE_INFO, existing, false, new NullProgressMonitor());

		new CreatePackageInfoHandler().execute(createEvent(pack));

		assertEquals(existing, pack.getCompilationUnit(PACKAGE_INFO).getSource());
	}

	@Test
	public void testIgnoresSelectionThatIsNotAPackage() throws Exception {
		IPackageFragment pack= fSourceFolder.createPackageFragment("test1", false, new NullProgressMonitor());

		new CreatePackageInfoHandler().execute(createEvent(fSourceFolder));

		assertFalse(pack.getCompilationUnit(PACKAGE_INFO).exists(), "nothing must be created for a source folder selection");
		assertFalse(fSourceFolder.getPackageFragment("").getCompilationUnit(PACKAGE_INFO).exists(), "nothing must be created in the default package");
	}
}
