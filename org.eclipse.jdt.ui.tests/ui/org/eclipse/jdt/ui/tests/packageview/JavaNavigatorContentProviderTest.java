/*******************************************************************************
 * Copyright (c) 2026 Lars Vogel and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package org.eclipse.jdt.ui.tests.packageview;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.ILog;
import org.eclipse.core.runtime.ILogListener;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResourceStatus;
import org.eclipse.core.resources.IWorkspaceRoot;
import org.eclipse.core.resources.ResourcesPlugin;

import org.eclipse.jdt.internal.ui.JavaPlugin;
import org.eclipse.jdt.internal.ui.navigator.JavaNavigatorContentProvider;

public class JavaNavigatorContentProviderTest {

	@Test
	public void testConcurrentlyDeletedProjectIsNotLogged() {
		assertEquals(0, countLogEntries(IResourceStatus.RESOURCE_NOT_FOUND));
	}

	@Test
	public void testConcurrentlyClosedProjectIsNotLogged() {
		assertEquals(0, countLogEntries(IResourceStatus.PROJECT_NOT_OPEN));
	}

	@Test
	public void testOtherFailureIsLogged() {
		assertEquals(1, countLogEntries(IResourceStatus.INTERNAL_ERROR));
	}

	/**
	 * Requests the elements of a root whose only project reports to be open, but fails with the
	 * given code when its nature is checked.
	 */
	private static int countLogEntries(int errorCode) {
		CoreException failure= new CoreException(new Status(IStatus.ERROR, ResourcesPlugin.PI_RESOURCES, errorCode, "Test failure", null));
		IProject project= (IProject) Proxy.newProxyInstance(IProject.class.getClassLoader(), new Class<?>[] { IProject.class }, (_, method, _) -> switch (method.getName()) {
			case "isOpen" -> true;
			case "hasNature" -> throw failure;
			default -> throw new UnsupportedOperationException(method.getName());
		});
		IWorkspaceRoot root= (IWorkspaceRoot) Proxy.newProxyInstance(IWorkspaceRoot.class.getClassLoader(), new Class<?>[] { IWorkspaceRoot.class }, (_, method, _) -> switch (method.getName()) {
			case "getProjects" -> new IProject[] { project };
			default -> throw new UnsupportedOperationException(method.getName());
		});

		List<IStatus> logged= new ArrayList<>();
		ILogListener listener= (status, _) -> {
			if (status.getException() == failure) {
				logged.add(status);
			}
		};
		ILog log= JavaPlugin.getDefault().getLog();
		log.addLogListener(listener);
		JavaNavigatorContentProvider provider= new JavaNavigatorContentProvider();
		try {
			assertEquals(0, provider.getElements(root).length);
		} finally {
			// dispose() fails without a preceding init()
			JavaPlugin.getDefault().getPreferenceStore().removePropertyChangeListener(provider);
			log.removeLogListener(listener);
		}
		return logged.size();
	}
}
