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
 *     Vector Informatik GmbH - extraction from JUnitLaunchShortcut
 *******************************************************************************/
package org.eclipse.jdt.internal.junit.launcher;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;

import org.eclipse.debug.core.DebugPlugin;
import org.eclipse.debug.core.ILaunchConfigurationType;
import org.eclipse.debug.core.ILaunchConfigurationWorkingCopy;
import org.eclipse.debug.core.ILaunchManager;

import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;

import org.eclipse.jdt.internal.core.manipulation.JavaElementLabelsCore;
import org.eclipse.jdt.internal.junit.util.CoreJUnitStubUtility;

import org.eclipse.jdt.launching.IJavaLaunchConfigurationConstants;

/**
 * Creates JUnit launch configurations for Java elements as "Run As &gt; JUnit Test" does, without
 * depending on the workbench. Clients that run without UI, such as headless tools, use it to create
 * the same configurations as the launch shortcut {@code JUnitLaunchShortcut}.
 * <p>
 * A configuration can be created for a Java project, a source folder, a package, a type or a
 * method. Launch configuration types that extend the JUnit launch configuration, such as JUnit
 * Plug-in Test, can be passed to {@link #create(IJavaElement, String, String, boolean)} and
 * initialized further by their contributors.
 * </p>
 */
public final class JUnitLaunchConfigurations {

	private static final String EMPTY_STRING= ""; //$NON-NLS-1$

	// see org.junit.runner.Description.METHOD_AND_CLASS_NAME_PATTERN
	private static final Pattern METHOD_AND_CLASS_NAME_PATTERN= Pattern.compile("(.*)\\((.*)\\)"); //$NON-NLS-1$

	private JUnitLaunchConfigurations() {
	}

	/**
	 * Creates an unsaved launch configuration of the given type for a Java element, named by
	 * {@link #suggestName(IJavaElement, String, boolean)} and made unique, and initialized by
	 * {@link #initialize(ILaunchConfigurationWorkingCopy, IJavaElement, String)}.
	 *
	 * @param element the Java project, source folder, package, type or method to launch
	 * @param testName the name of the test to run within a type, or <code>null</code>; ignored for a
	 *            method. See org.eclipse.jdt.internal.junit4.runner.DescriptionMatcher for supported
	 *            formats.
	 * @param launchConfigurationTypeId the identifier of the JUnit launch configuration type or of a
	 *            type that extends it
	 * @param useFullyQualifiedName whether the name uses the fully qualified name of a type, as the
	 *            "Launching" preference of JDT UI chooses for the launch shortcut
	 * @return the unsaved launch configuration
	 * @throws CoreException if the launch configuration cannot be created
	 * @throws IllegalArgumentException if the element is of another kind, or the launch configuration
	 *             type does not exist
	 */
	public static ILaunchConfigurationWorkingCopy create(IJavaElement element, String testName, String launchConfigurationTypeId, boolean useFullyQualifiedName)
			throws CoreException {
		ILaunchManager launchManager= DebugPlugin.getDefault().getLaunchManager();
		ILaunchConfigurationType configType= launchManager.getLaunchConfigurationType(launchConfigurationTypeId);
		if (configType == null) {
			throw new IllegalArgumentException("Unknown launch configuration type: " + launchConfigurationTypeId); //$NON-NLS-1$
		}
		String configName= launchManager.generateLaunchConfigurationName(suggestName(element, testName, useFullyQualifiedName));
		ILaunchConfigurationWorkingCopy configuration= configType.newInstance(null, configName);
		initialize(configuration, element, testName);
		return configuration;
	}

	/**
	 * Sets the attributes of a launch configuration that runs the tests of a Java element: the project,
	 * the container or main type, the test name, the test kind, the mapped resources, the assertion VM
	 * argument and the JUnit Platform flag.
	 *
	 * @param configuration a new or already used working copy; its VM arguments are replaced and
	 *            keeping JUnit running is switched off, while settings that do not depend on the
	 *            element, such as tags and program arguments, are kept
	 * @param element the Java project, source folder, package, type or method to launch
	 * @param testName the name of the test to run within a type, or <code>null</code>; ignored for a
	 *            method, whose test name is derived from its name and parameter types
	 * @throws CoreException if the resources of the configuration cannot be mapped
	 * @throws IllegalArgumentException if the element is of another kind
	 */
	public static void initialize(ILaunchConfigurationWorkingCopy configuration, IJavaElement element, String testName) throws CoreException {
		final String mainTypeQualifiedName;
		final String containerHandleId;

		switch (element.getElementType()) {
			case IJavaElement.JAVA_PROJECT:
			case IJavaElement.PACKAGE_FRAGMENT_ROOT:
			case IJavaElement.PACKAGE_FRAGMENT: {
				containerHandleId= element.getHandleIdentifier();
				mainTypeQualifiedName= EMPTY_STRING;
				break;
			}
			case IJavaElement.TYPE: {
				containerHandleId= EMPTY_STRING;
				mainTypeQualifiedName= ((IType) element).getFullyQualifiedName('.'); // don't replace, fix for binary inner types
				break;
			}
			case IJavaElement.METHOD: {
				IMethod method= (IMethod) element;
				testName= CoreJUnitStubUtility.getTestName(method); // Test-names can not be specified when launching a Java method.
				containerHandleId= EMPTY_STRING;
				IType declaringType= method.getDeclaringType();
				mainTypeQualifiedName= declaringType.getFullyQualifiedName('.');
				break;
			}
			default:
				throw new IllegalArgumentException("Invalid element type to create a launch configuration: " + element.getClass().getName()); //$NON-NLS-1$
		}

		String testKindId= TestKindRegistry.getContainerTestKindId(element);

		configuration.setAttribute(IJavaLaunchConfigurationConstants.ATTR_MAIN_TYPE_NAME, mainTypeQualifiedName);
		configuration.setAttribute(IJavaLaunchConfigurationConstants.ATTR_PROJECT_NAME, element.getJavaProject().getElementName());
		configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_KEEPRUNNING, false);
		configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_CONTAINER, containerHandleId);
		configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_RUNNER_KIND, testKindId);
		JUnitMigrationDelegate.mapResources(configuration);
		AssertionVMArg.setArgDefault(configuration);
		if (testName != null) {
			configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_NAME, testName);
		} else {
			configuration.removeAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_NAME);
		}
		boolean isRunWithJUnitPlatform= TestKindRegistry.isRunWithJUnitPlatform(element);
		if (isRunWithJUnitPlatform) {
			configuration.setAttribute(JUnitLaunchConfigurationConstants.ATTR_RUN_WITH_JUNIT_PLATFORM_ANNOTATION, true);
		} else {
			configuration.removeAttribute(JUnitLaunchConfigurationConstants.ATTR_RUN_WITH_JUNIT_PLATFORM_ANNOTATION);
		}
		// Left behind by a rerun from the JUnit view, they still refer to the old test
		configuration.removeAttribute(JUnitLaunchConfigurationConstants.ATTR_TEST_UNIQUE_ID);
		configuration.removeAttribute(JUnitLaunchConfigurationConstants.ATTR_FAILURES_NAMES);
		configuration.removeAttribute(JUnitLaunchConfigurationConstants.ATTR_RERUN_LAUNCH_CONFIG_MEMENTO);
	}

	/**
	 * Computes a human-readable name for a launch configuration of a Java element. The name is a
	 * suggestion; it is the caller's responsibility to make it valid and unique.
	 *
	 * @param element the Java project, source folder, package, type or method to launch
	 * @param fullTestName the name of the test to run within a type, or <code>null</code>. See
	 *            org.eclipse.jdt.internal.junit4.runner.DescriptionMatcher for supported formats.
	 * @param useFullyQualifiedName whether to use the fully qualified name of a type
	 * @return the suggested name for the launch configuration
	 * @throws IllegalArgumentException if the element is of another kind
	 */
	public static String suggestName(IJavaElement element, String fullTestName, boolean useFullyQualifiedName) {
		switch (element.getElementType()) {
			case IJavaElement.JAVA_PROJECT:
			case IJavaElement.PACKAGE_FRAGMENT_ROOT:
			case IJavaElement.PACKAGE_FRAGMENT:
				String name= JavaElementLabelsCore.getTextLabel(element, JavaElementLabelsCore.ALL_FULLY_QUALIFIED);
				return name.substring(name.lastIndexOf(IPath.SEPARATOR) + 1);
			case IJavaElement.TYPE:
				if (fullTestName != null) {
					Matcher matcher= METHOD_AND_CLASS_NAME_PATTERN.matcher(fullTestName);
					if (matcher.matches()) {
						String typeFQN= matcher.group(2);
						String testName= matcher.group(1);
						int typeFQNDot= typeFQN.lastIndexOf('.');
						String typeName= typeFQNDot >= 0 ? typeFQN.substring(typeFQNDot + 1) : typeFQN;
						return typeName + " " + testName; //$NON-NLS-1$
					}
					return (useFullyQualifiedName ? ((IType) element).getFullyQualifiedName('.') : element.getElementName()) + " " + fullTestName;//$NON-NLS-1$
				}
				return useFullyQualifiedName ? ((IType) element).getFullyQualifiedName('.') : element.getElementName();
			case IJavaElement.METHOD:
				IMethod method= (IMethod) element;
				String methodName= method.getElementName();
				methodName+= CoreJUnitStubUtility.getParameterTypes(method, true); // use simple names of parameter types
				return useFullyQualifiedName ? method.getDeclaringType().getFullyQualifiedName('.') : method.getDeclaringType().getElementName() + '.' + methodName;
			default:
				throw new IllegalArgumentException("Invalid element type to create a launch configuration: " + element.getClass().getName()); //$NON-NLS-1$
		}
	}

	/**
	 * Returns the names of the attributes by which two launch configurations launch the same Java
	 * element, so that an existing configuration can be found before a new one is created.
	 *
	 * @return the attribute names
	 */
	public static String[] getAttributeNamesToCompare() {
		return new String[] {
				IJavaLaunchConfigurationConstants.ATTR_PROJECT_NAME, JUnitLaunchConfigurationConstants.ATTR_TEST_CONTAINER,
				IJavaLaunchConfigurationConstants.ATTR_MAIN_TYPE_NAME, JUnitLaunchConfigurationConstants.ATTR_TEST_NAME
		};
	}
}
