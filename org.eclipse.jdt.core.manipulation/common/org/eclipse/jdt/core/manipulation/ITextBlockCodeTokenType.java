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

/**
 * Token type constants for structured code tokenization of text blocks
 * and fenced code blocks in Javadoc markdown comments.
 * <p>
 * This interface is not intended to be implemented or extended by clients.
 * </p>
 *
 * @since 1.27
 * @noimplement This interface is not intended to be implemented by clients.
 * @noextend This interface is not intended to be extended by clients.
 */
public interface ITextBlockCodeTokenType {

	/** Token type for a language keyword */
	int TOKEN_KEYWORD= 0;
	/** Token type for a string literal */
	int TOKEN_STRING= 1;
	/** Token type for a single-line comment */
	int TOKEN_SINGLE_LINE_COMMENT= 2;
	/** Token type for a multi-line or block comment */
	int TOKEN_MULTI_LINE_COMMENT= 3;
	/** Token type for a numeric literal */
	int TOKEN_NUMBER= 4;
	/** Token type for an operator symbol */
	int TOKEN_OPERATOR= 5;
	/** Token type for a type or class name */
	int TOKEN_TYPE= 6;
	/** Token type for a method or function name */
	int TOKEN_METHOD= 7;
	/** Token type for a variable reference */
	int TOKEN_VARIABLE= 8;
	/** Token type for a bracket, parenthesis, or brace */
	int TOKEN_BRACKET= 9;
	/** Token type for a default token with no specific category */
	int TOKEN_DEFAULT= 10;

}
