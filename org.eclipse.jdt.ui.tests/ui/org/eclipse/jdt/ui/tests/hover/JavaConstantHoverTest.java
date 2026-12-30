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
package org.eclipse.jdt.ui.tests.hover;

import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Proxy;

import org.junit.jupiter.api.Test;

import org.eclipse.jface.text.ITextViewer;
import org.eclipse.jface.text.Region;

import org.eclipse.jdt.internal.ui.text.java.hover.JavaConstantHover;

public class JavaConstantHoverTest {

	@Test
	public void testNoHoverWithoutDocument() {
		ITextViewer viewer= (ITextViewer) Proxy.newProxyInstance(ITextViewer.class.getClassLoader(), new Class<?>[] { ITextViewer.class }, (_, _, _) -> null);
		assertNull(new JavaConstantHover().getHoverInfo2(viewer, new Region(5, 3)));
	}
}
