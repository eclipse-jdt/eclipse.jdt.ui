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
package org.eclipse.jdt.ui.tests.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import org.eclipse.core.runtime.ILogListener;
import org.eclipse.core.runtime.Platform;

import org.eclipse.jface.text.Document;
import org.eclipse.jface.text.IDocument;

import org.eclipse.jdt.internal.ui.util.SelectionUtil;

public class SelectionUtilTest {

	@Test
	public void testLogExceptionWithoutDocument() {
		RuntimeException exception= new IllegalStateException();
		assertEquals(List.of(exception), logException(exception, null));
		assertEquals(0, exception.getSuppressed().length);
	}

	@Test
	public void testLogExceptionWithDocument() {
		RuntimeException exception= new IllegalArgumentException();
		assertEquals(List.of(exception), logException(exception, new Document("class A {}")));
		assertEquals(1, exception.getSuppressed().length);
	}

	private static List<Throwable> logException(RuntimeException exception, IDocument document) {
		List<Throwable> logged= new ArrayList<>();
		ILogListener listener= (status, _) -> {
			if (status.getException() == exception) {
				logged.add(status.getException());
			}
		};
		Platform.addLogListener(listener);
		try {
			SelectionUtil.logException("testing", exception, "A.java", document, 3);
		} finally {
			Platform.removeLogListener(listener);
		}
		return logged;
	}
}
