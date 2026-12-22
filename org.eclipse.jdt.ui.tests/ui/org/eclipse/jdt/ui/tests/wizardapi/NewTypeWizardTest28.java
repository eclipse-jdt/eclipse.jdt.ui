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
 * This is an implementation of an early-draft specification developed under the Java
 * Community Process (JCP) and is made available for testing and evaluation purposes
 * only. The code is not compatible with any specification of the JCP.
 *
 * Contributors:
 *     IBM Corporation - initial API and implementation
 *******************************************************************************/
package org.eclipse.jdt.ui.tests.wizardapi;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import java.util.ArrayList;
import java.util.Hashtable;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;

import org.eclipse.jdt.testplugin.JavaProjectHelper;
import org.eclipse.jdt.testplugin.StringAsserts;
import org.eclipse.jdt.testplugin.TestOptions;

import org.eclipse.core.runtime.IStatus;

import org.eclipse.jface.preference.IPreferenceStore;

import org.eclipse.jdt.core.Flags;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.formatter.DefaultCodeFormatterConstants;

import org.eclipse.jdt.internal.core.manipulation.CodeTemplateContextType;
import org.eclipse.jdt.internal.core.manipulation.StubUtility;

import org.eclipse.jdt.ui.PreferenceConstants;
import org.eclipse.jdt.ui.tests.core.rules.Java28ProjectTestSetup;
import org.eclipse.jdt.ui.tests.core.rules.ProjectTestSetup;
import org.eclipse.jdt.ui.wizards.NewClassWizardPage;

import org.eclipse.jdt.internal.ui.JavaPlugin;
import org.eclipse.jdt.internal.ui.wizards.NewWizardMessages;

public class NewTypeWizardTest28 {

	private IJavaProject fJProject;
	private IPackageFragmentRoot fSourceFolder;
	private IPackageFragment fpack1;

	@Rule
	public ProjectTestSetup projectSetup= new Java28ProjectTestSetup(true);

	@Before
	public void setUp() throws Exception {
		Hashtable<String, String> options= TestOptions.getDefaultOptions();
		options.put(DefaultCodeFormatterConstants.FORMATTER_TAB_CHAR, JavaCore.SPACE);
		options.put(DefaultCodeFormatterConstants.FORMATTER_TAB_SIZE, "4");
		JavaCore.setOptions(options);

		IPreferenceStore store= JavaPlugin.getDefault().getPreferenceStore();
		store.setValue(PreferenceConstants.CODEGEN_ADD_COMMENTS, false);

		String newFileTemplate= "${package_declaration}\n\n${type_declaration}";
		StubUtility.setCodeTemplate(CodeTemplateContextType.NEWTYPE_ID, newFileTemplate, null);
		StubUtility.setCodeTemplate(CodeTemplateContextType.CLASSBODY_ID, "", null);

		fJProject= projectSetup.getProject();
		fSourceFolder= JavaProjectHelper.addSourceContainer(fJProject, "src");
		fpack1= fSourceFolder.createPackageFragment("p1", false, null);
	}

	@After
	public void tearDown() throws Exception {
		JavaProjectHelper.clear(fJProject, projectSetup.getDefaultClasspath());
	}

	@Test
	public void testCreatePublicValueClass() throws Exception {
		NewClassWizardPage wizardPage= new NewClassWizardPage();
		wizardPage.setPackageFragmentRoot(fSourceFolder, true);
		wizardPage.setPackageFragment(fpack1, true);
		wizardPage.setEnclosingTypeSelection(false, true);
		wizardPage.setTypeName("Point", true);
		wizardPage.setSuperClass("", true);
		wizardPage.setSuperInterfaces(new ArrayList<>(), true);
		wizardPage.setMethodStubSelection(false, false, false, true);
		wizardPage.setAddComments(false, true);

		wizardPage.setModifiers(Flags.AccPublic | Modifier.VALUE, true);
		assertEquals(Flags.AccPublic | Modifier.VALUE, wizardPage.getModifiers());

		wizardPage.createType(null);

		String actual= wizardPage.getCreatedType().getCompilationUnit().getSource();
		String expected= """
			package p1;

			public value class Point {

			}
			""";

		StringAsserts.assertEqualStringIgnoreDelim(actual, expected);
	}

	@Test
	public void testCreateStaticValueClass() throws Exception {
		NewClassWizardPage wizardPage= new NewClassWizardPage();
		wizardPage.setPackageFragmentRoot(fSourceFolder, true);
		wizardPage.setPackageFragment(fpack1, true);
		wizardPage.setEnclosingTypeSelection(false, true);
		wizardPage.setTypeName("Color", true);
		wizardPage.setSuperClass("", true);
		wizardPage.setSuperInterfaces(new ArrayList<>(), true);
		wizardPage.setMethodStubSelection(false, false, false, true);
		wizardPage.setAddComments(false, true);

		wizardPage.setModifiers(Flags.AccPublic | Flags.AccStatic | Modifier.VALUE, true);
		assertEquals(Flags.AccPublic | Flags.AccStatic | Modifier.VALUE, wizardPage.getModifiers());

		wizardPage.createType(null);

		String actual= wizardPage.getCreatedType().getCompilationUnit().getSource();
		String expected= """
			package p1;

			public static value class Color {

			}
			""";

		StringAsserts.assertEqualStringIgnoreDelim(actual, expected);
	}

	@Test
	public void testValueAndAbstractValidation() throws Exception {
		NewClassWizardPage wizardPage= new NewClassWizardPage();
		wizardPage.setPackageFragmentRoot(fSourceFolder, true);
		wizardPage.setPackageFragment(fpack1, true);
		wizardPage.setTypeName("InvalidValueClass", true);

		wizardPage.setModifiers(Flags.AccPublic | Flags.AccAbstract | Modifier.VALUE, true);
		IStatus status= wizardPage.getModifierStatus();
		assertFalse("Status should not be OK when value and abstract are both selected", status.isOK());
		assertEquals(IStatus.ERROR, status.getSeverity());
		assertEquals(NewWizardMessages.NewTypeWizardPage_error_ModifiersValueAndAbstract, status.getMessage());
	}
}