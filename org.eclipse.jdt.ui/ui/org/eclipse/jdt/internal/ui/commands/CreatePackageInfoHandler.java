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
package org.eclipse.jdt.internal.ui.commands;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.commands.ExecutionException;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;

import org.eclipse.jface.viewers.IStructuredSelection;

import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.IWorkbenchWindow;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.handlers.HandlerUtil;
import org.eclipse.ui.ide.IDE;

import org.eclipse.jdt.core.IPackageFragment;

import org.eclipse.jdt.internal.corext.util.InfoFilesUtil;

import org.eclipse.jdt.internal.ui.JavaPlugin;

/**
 * Creates a file with a fixed name in the selected package, without opening a wizard.
 */
public class CreatePackageInfoHandler extends AbstractHandler {

	public static final String CREATE_FIXED_NAME_FILE_COMMAND_ID= "org.eclipse.jdt.ui.commands.createFixedNameFile"; //$NON-NLS-1$

	private static final String PACKAGE_INFO_JAVA_FILENAME= "package-info.java"; //$NON-NLS-1$

	@Override
	public Object execute(ExecutionEvent event) throws ExecutionException {
		IStructuredSelection selection= HandlerUtil.getCurrentStructuredSelection(event);
		if (!(selection.getFirstElement() instanceof IPackageFragment pack) || pack.isDefaultPackage()) {
			return null;
		}
		if (!(pack.getResource() instanceof IContainer container)) {
			return null;
		}

		IFile file= container.getFile(IPath.fromOSString(PACKAGE_INFO_JAVA_FILENAME));
		if (file.exists()) {
			return null;
		}
		try {
			generatePackageInfoContent(pack);
			openInEditor(HandlerUtil.getActiveWorkbenchWindow(event), file);
		} catch (CoreException e) {
			JavaPlugin.log(e);
		}
		return null;
	}

	private void openInEditor(IWorkbenchWindow window, IFile file) {
		if (window == null) {
			return;
		}
		IWorkbenchPage page= window.getActivePage();
		if (page == null || !file.exists()) {
			return;
		}
		try {
			IDE.openEditor(page, file, true);
		} catch (PartInitException e) {
			JavaPlugin.log(e);
		}
	}

	private void generatePackageInfoContent(IPackageFragment pack) throws CoreException {
		StringBuilder fileContent= new StringBuilder();
		fileContent.append("package "); //$NON-NLS-1$
		fileContent.append(pack.getElementName());
		fileContent.append(";"); //$NON-NLS-1$
		InfoFilesUtil.createInfoJavaFile(PACKAGE_INFO_JAVA_FILENAME, fileContent.toString(), pack, false, new NullProgressMonitor());
	}

	public static boolean checkIfPackageInfoExists(IStructuredSelection selection) {
		if (selection.getFirstElement() instanceof IPackageFragment pack) {
			if (pack.getResource() instanceof IContainer container) {
				IFile iFile = container.getFile(IPath.fromOSString(PACKAGE_INFO_JAVA_FILENAME));
				return iFile.exists();
			}
		}
		return false;
	}
}
