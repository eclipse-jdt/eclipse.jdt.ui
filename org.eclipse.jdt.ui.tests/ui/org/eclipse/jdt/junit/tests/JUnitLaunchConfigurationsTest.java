/*******************************************************************************
 * Copyright (c) 2026 Vector Informatik GmbH and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     Vector Informatik GmbH - initial API and implementation
 *******************************************************************************/
package org.eclipse.jdt.junit.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.eclipse.jdt.junit.JUnitCore;
import org.eclipse.jdt.junit.launcher.JUnitLaunchShortcut;
import org.eclipse.jdt.testplugin.JavaProjectHelper;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;

import org.eclipse.debug.core.ILaunchConfigurationWorkingCopy;

import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.JavaModelException;

import org.eclipse.jdt.internal.junit.launcher.JUnitLaunchConfigurationConstants;
import org.eclipse.jdt.internal.junit.launcher.JUnitLaunchConfigurations;

import org.eclipse.jdt.launching.IJavaLaunchConfigurationConstants;

import org.eclipse.jdt.ui.JavaElementLabels;

public class JUnitLaunchConfigurationsTest {

	private IJavaProject fProject;
	private IPackageFragmentRoot fRoot;
	private IPackageFragment fPackage;
	private IType fType;

	@BeforeEach
	public void setUp() throws Exception {
		fProject= JavaProjectHelper.createJavaProject("LaunchConfigurationsProject", "bin");
		JavaProjectHelper.addRTJar(fProject);
		JavaProjectHelper.addToClasspath(fProject, JavaCore.newContainerEntry(JUnitCore.JUNIT4_CONTAINER_PATH));
		fRoot= JavaProjectHelper.addSourceContainer(fProject, "src");
		fPackage= fRoot.createPackageFragment("p", true, null);
		fType= fPackage.createCompilationUnit("FooTest.java", """
				package p;
				import java.util.List;
				import org.junit.Test;
				public class FooTest {
					@Test public void plain() {}
					public void params(String s, int[] a, List<String>[][] b) {}
					public <T> void generic(T t) {}
				}
				""", true, null).getType("FooTest");
	}

	@AfterEach
	public void tearDown() throws Exception {
		JavaProjectHelper.delete(fProject);
	}

	@Test
	public void testCreate_method() throws Exception {
		ILaunchConfigurationWorkingCopy configuration= create(method("params"));

		assertEquals("FooTest.params(String, int[], List[][])", configuration.getName());
		assertEquals("params(java.lang.String, int[], java.util.List[][])",
				configuration.getAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_NAME, ""));
		assertEquals("p.FooTest", configuration.getAttribute(IJavaLaunchConfigurationConstants.ATTR_MAIN_TYPE_NAME, ""));
		assertEquals("", configuration.getAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_CONTAINER, "x"));
		assertEquals(fProject.getElementName(), configuration.getAttribute(IJavaLaunchConfigurationConstants.ATTR_PROJECT_NAME, ""));
		assertEquals("org.eclipse.jdt.junit.launchconfig", configuration.getType().getIdentifier());
	}

	@Test
	public void testCreate_methodWithTypeParameter() throws Exception {
		ILaunchConfigurationWorkingCopy configuration= create(method("generic"));

		assertEquals("FooTest.generic(Object)", configuration.getName());
		assertEquals("generic(java.lang.Object)", configuration.getAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_NAME, ""));
	}

	@Test
	public void testCreate_type() throws Exception {
		ILaunchConfigurationWorkingCopy configuration= create(fType);

		assertEquals("FooTest", configuration.getName());
		assertEquals("p.FooTest", configuration.getAttribute(IJavaLaunchConfigurationConstants.ATTR_MAIN_TYPE_NAME, ""));
		assertFalse(configuration.hasAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_NAME));
	}

	@Test
	public void testInitialize_usedConfiguration() throws Exception {
		ILaunchConfigurationWorkingCopy configuration= create(method("plain"));
		configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_RUN_WITH_JUNIT_PLATFORM_ANNOTATION, true);
		configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_UNIQUE_ID, "[engine:junit-jupiter]");
		configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_FAILURES_NAMES, "failures.txt");
		configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_RERUN_LAUNCH_CONFIG_MEMENTO, "memento");

		JUnitLaunchConfigurations.initialize(configuration, fType, null);

		assertEquals(create(fType).getAttributes(), configuration.getAttributes());
	}

	@Test
	public void testCreate_containers() throws Exception {
		for (IJavaElement container : new IJavaElement[] { fProject, fRoot, fPackage }) {
			ILaunchConfigurationWorkingCopy configuration= create(container);

			assertEquals(container.getHandleIdentifier(), configuration.getAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_CONTAINER, ""));
			assertEquals("", configuration.getAttribute(IJavaLaunchConfigurationConstants.ATTR_MAIN_TYPE_NAME, "x"));
		}
	}

	@Test
	public void testCreate_unknownType() throws Exception {
		try {
			JUnitLaunchConfigurations.create(fType, null, "unknown.type", false);
			fail("IllegalArgumentException expected");
		} catch (IllegalArgumentException e) {
			// expected
		}
	}

	@Test
	public void testSuggestName_fullyQualified() throws Exception {
		assertEquals("p.FooTest", JUnitLaunchConfigurations.suggestName(fType, null, true));
		assertEquals("FooTest plain", JUnitLaunchConfigurations.suggestName(fType, "plain(p.FooTest)", true));
	}

	@Test
	public void testSuggestName_containersAsWithUILabels() {
		for (IJavaElement container : new IJavaElement[] { fProject, fRoot, fPackage }) {
			String label= JavaElementLabels.getTextLabel(container, JavaElementLabels.ALL_FULLY_QUALIFIED);
			assertEquals(label.substring(label.lastIndexOf(IPath.SEPARATOR) + 1), JUnitLaunchConfigurations.suggestName(container, null, false));
		}
	}

	@Test
	public void testShortcutCreatesSameConfiguration() throws Exception {
		for (IJavaElement element : new IJavaElement[] { fProject, fRoot, fPackage, fType, method("plain"), method("params"), method("generic") }) {
			ILaunchConfigurationWorkingCopy expected= create(element);
			ILaunchConfigurationWorkingCopy actual= new ExposingLaunchShortcut().createLaunchConfiguration(element);

			assertEquals(expected.getName(), actual.getName());
			assertEquals(expected.getAttributes(), actual.getAttributes());
		}
	}

	private static ILaunchConfigurationWorkingCopy create(IJavaElement element) throws CoreException {
		return JUnitLaunchConfigurations.create(element, null, JUnitLaunchConfigurationConstants.ID_JUNIT_APPLICATION, false);
	}

	private IMethod method(String name) throws JavaModelException {
		for (IMethod method : fType.getMethods()) {
			if (method.getElementName().equals(name)) {
				return method;
			}
		}
		throw new IllegalArgumentException(name);
	}

	private static class ExposingLaunchShortcut extends JUnitLaunchShortcut {
		@Override
		public ILaunchConfigurationWorkingCopy createLaunchConfiguration(IJavaElement element) throws CoreException {
			return super.createLaunchConfiguration(element);
		}
	}
}
