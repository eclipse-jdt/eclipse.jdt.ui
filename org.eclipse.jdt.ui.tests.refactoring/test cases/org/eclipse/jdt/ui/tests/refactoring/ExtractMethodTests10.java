/*******************************************************************************
 * Copyright (c) 2018, 2026 IBM Corporation and others.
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
package org.eclipse.jdt.ui.tests.refactoring;

import static org.eclipse.jdt.ui.tests.refactoring.AbstractJunit4SelectionTestCase.TestMode.COMPARE_WITH_OUTPUT;
import static org.eclipse.jdt.ui.tests.refactoring.AbstractJunit4SelectionTestCase.TestMode.INVALID_SELECTION;

import java.util.Map;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;

import org.eclipse.jdt.ui.tests.CustomBaseRunner;
import org.eclipse.jdt.ui.tests.IgnoreInheritedTests;

@IgnoreInheritedTests
@RunWith(CustomBaseRunner.class)
public class ExtractMethodTests10 extends ExtractMethodTests {

	@SuppressWarnings("hiding")
	@Rule
	public ExtractMethodTestSetup10 fgTestSetup= new ExtractMethodTestSetup10();

	protected void try10Test() throws Exception {
		performTest(fgTestSetup.getTry10Package(), "A", COMPARE_WITH_OUTPUT, "try10_out");
	}

	protected void try10InvalidTest() throws Exception {
		performTest(fgTestSetup.getTry10Package(), "A", INVALID_SELECTION, null);
	}

	//====================================================================================
	// Testing var type
	//====================================================================================

	@Test
	public void testVar1() throws Exception {
		try10Test();
	}

	@Test
	public void testIssue3345() throws Exception {
		try10InvalidTest();
	}

	@Test
	public void testIssue3344_record() throws Exception {
		IJavaProject project= fgTestSetup.getTry10Package().getJavaProject();
		Map<String, String> oldOptions= project.getOptions(false);
		Map<String, String> options= project.getOptions(false);
		JavaCore.setComplianceOptions(JavaCore.VERSION_16, options);
		project.setOptions(options);
		try {
			try10InvalidTest();
		} finally {
			project.setOptions(oldOptions);
		}
	}

}
