/*******************************************************************************
 * Copyright (c) 2026 Red Hat Inc. and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     Red Hat Inc. - initial API and implementation
 *******************************************************************************/
package org.eclipse.jdt.core.manipulation;

import java.util.List;
import java.util.Optional;

/**
 * Interface for tokenizing non-Java code in text blocks annotated with
 * {@code // language=xxx} comments and in fenced code blocks within Javadoc
 * markdown comments. Implementations provide structured token data for
 * syntax coloring.
 * <p>
 * Implementations are contributed via the
 * <code>org.eclipse.jdt.core.manipulation.textBlockCodeTokenizers</code>
 * extension point.
 * </p>
 *
 * @since 1.27
 */
public interface ITextBlockCodeTokenizer {

	/**
	 * A structured code token with position, length, and type information.
	 *
	 * @param offset the offset relative to the start of the code string
	 * @param length the length of the token
	 * @param type the token type category, one of the {@link ITextBlockCodeTokenType} constants
	 * @param data optional data for future usage
	 * @since 1.27
	 */
	record CodeToken(int offset, int length, int type, Optional<Object> data) {}

	/**
	 * Tokenizes the given source code for the specified language and returns
	 * structured token data suitable for editor-level syntax coloring.
	 *
	 * @param language the language identifier (e.g., "python", "sql"),
	 *            already lowercased
	 * @param code the source code to tokenize
	 * @return list of code tokens with offsets relative to the start of
	 *         {@code code}, or {@code null} if the language is not supported
	 * @since 1.27
	 */
	List<CodeToken> tokenizeCode(String language, String code);
}
