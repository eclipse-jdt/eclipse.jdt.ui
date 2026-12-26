/*******************************************************************************
 * Copyright (c) 2026 Red Hat, Inc. and others.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *     Red Hat, Inc. - Initial API and implementation
 *******************************************************************************/
package org.eclipse.jdt.internal.ui.javaeditor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.eclipse.core.runtime.IConfigurationElement;
import org.eclipse.core.runtime.Platform;

import org.eclipse.jdt.core.ITypeRoot;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.TextBlock;
import org.eclipse.jdt.core.manipulation.ITextBlockCodeTokenizer;
import org.eclipse.jdt.core.manipulation.ITextBlockCodeTokenType;
import org.eclipse.jdt.core.manipulation.ITextBlockCodeTokenizer.CodeToken;
import org.eclipse.jdt.core.manipulation.JavaManipulation;
import org.eclipse.jdt.core.manipulation.internal.javadoc.JavaCodeTokenizer;
import org.eclipse.jdt.core.manipulation.internal.javadoc.JavaCodeTokenizer.JavaCodeToken;

import org.eclipse.jdt.ui.text.java.ISemanticTokensProvider;

import org.eclipse.jdt.internal.ui.JavaPlugin;

/**
 * Provides semantic tokens for text blocks annotated with {@code // language=xxx}
 * comments. When a line comment matching the pattern {@code // language=xxx}
 * precedes a text block, the text block content is tokenized according to the
 * specified language and semantic tokens are returned for editor-level syntax
 * coloring.
 * <p>
 * For {@code language=java}, the built-in {@link JavaCodeTokenizer} is used to
 * provide rich semantic-level coloring. For other languages, the
 * {@link ITextBlockCodeTokenizer} extension point is used (typically backed by tm4e).
 * </p>
 */
public class TextBlockLanguageTokensProvider implements ISemanticTokensProvider {

	private static final String EXTENSION_POINT_ID= JavaManipulation.ID_PLUGIN + ".textBlockCodeTokenizers"; //$NON-NLS-1$

	private static final Pattern LANGUAGE_COMMENT_PATTERN= Pattern.compile("^\\s*//\\s*language\\s*=\\s*(\\S+)\\s*$"); //$NON-NLS-1$

	private static final Set<String> JAVA_LANGUAGES= Set.of("java"); //$NON-NLS-1$

	private static volatile ITextBlockCodeTokenizer fTokenizer;
	private static volatile boolean fTokenizerInitialized;
	private static volatile boolean fTokenizerFailed;

	@Override
	public Collection<SemanticToken> computeSemanticTokens(CompilationUnit ast) {
		ITypeRoot typeRoot= ast.getTypeRoot();
		if (typeRoot == null) {
			return Collections.emptyList();
		}
		String source;
		try {
			source= typeRoot.getSource();
		} catch (JavaModelException e) {
			return Collections.emptyList();
		}
		if (source == null) {
			return Collections.emptyList();
		}

		List<SemanticToken> result= new ArrayList<>();
		ast.accept(new ASTVisitor() {
			@Override
			public boolean visit(TextBlock node) {
				String language= findLanguageComment(source, node);
				if (language != null) {
					result.addAll(tokenizeTextBlock(node, language));
				}
				return false;
			}
		});
		return result;
	}

	private static String findLanguageComment(String source, TextBlock textBlock) {
		int tbStart= textBlock.getStartPosition();
 		if (tbStart < 0 || tbStart > source.length() - textBlock.getLength()) {
 			return null;
 		}
 		int lineStart= findLineStart(source, tbStart);
		int prevLineEnd= lineStart - 1;
		if (prevLineEnd < 0) {
			return null;
		}
		// Skip blank lines
		while (prevLineEnd >= 0 && (source.charAt(prevLineEnd) == '\n' || source.charAt(prevLineEnd) == '\r')) {
			prevLineEnd--;
		}
		if (prevLineEnd < 0) {
			return null;
		}
		int prevLineStart= findLineStart(source, prevLineEnd);
		String prevLine= source.substring(prevLineStart, prevLineEnd + 1);
		Matcher matcher= LANGUAGE_COMMENT_PATTERN.matcher(prevLine);
		if (matcher.matches()) {
			return matcher.group(1).toLowerCase(java.util.Locale.ROOT);
		}
		return null;
	}

	private static int findLineStart(String source, int offset) {
		int pos= offset - 1;
		while (pos >= 0) {
			char ch= source.charAt(pos);
			if (ch == '\n' || ch == '\r') {
				return pos + 1;
			}
			pos--;
		}
		return 0;
	}

	private static List<SemanticToken> tokenizeTextBlock(TextBlock textBlock, String language) {
		String escaped= textBlock.getEscapedValue();
		int contentStart= escaped.indexOf('\n');
		if (contentStart < 0) {
			return Collections.emptyList();
		}
		contentStart++;
		int contentEnd= escaped.length() - 3; // before closing """
		if (contentEnd <= contentStart) {
			return Collections.emptyList();
		}
		String content= escaped.substring(contentStart, contentEnd);
		int baseOffset= textBlock.getStartPosition() + contentStart;

		if (JAVA_LANGUAGES.contains(language)) {
			return tokenizeJava(content, baseOffset);
		}
		return tokenizeWithTextBlockCodeTokenizer(content, baseOffset, language);
	}

	private static List<SemanticToken> tokenizeJava(String content, int baseOffset) {
		List<JavaCodeToken> javaTokens= JavaCodeTokenizer.tokenizeToTokens(content);
		List<SemanticToken> result= new ArrayList<>(javaTokens.size());
		for (JavaCodeToken jt : javaTokens) {
 			TokenType type= "jc-comment".equals(jt.cssClass()) && content.startsWith("/*", jt.offset()) //$NON-NLS-1$ //$NON-NLS-2$
 					? TokenType.MULTI_LINE_COMMENT
 					: mapJavaCssClassToTokenType(jt.cssClass());
			result.add(new SemanticToken(baseOffset + jt.offset(), jt.length(), type));
		}
		return result;
	}

	private static TokenType mapJavaCssClassToTokenType(String cssClass) {
		if (cssClass == null) {
			return TokenType.DEFAULT;
		}
		return switch (cssClass) {
			case "jc-keyword", "jc-keyword-return" -> TokenType.KEYWORD; //$NON-NLS-1$ //$NON-NLS-2$
			case "jc-string" -> TokenType.STRING; //$NON-NLS-1$
			case "jc-comment" -> TokenType.SINGLE_LINE_COMMENT; //$NON-NLS-1$
			case "jc-annotation" -> TokenType.ANNOTATION; //$NON-NLS-1$
			case "jc-type" -> TokenType.CLASS; //$NON-NLS-1$
			case "jc-method-decl" -> TokenType.METHOD_DECLARATION; //$NON-NLS-1$
			case "jc-method" -> TokenType.METHOD; //$NON-NLS-1$
			case "jc-param" -> TokenType.PARAMETER_VARIABLE; //$NON-NLS-1$
			case "jc-local-var-decl" -> TokenType.LOCAL_VARIABLE_DECLARATION; //$NON-NLS-1$
			case "jc-local-var" -> TokenType.LOCAL_VARIABLE; //$NON-NLS-1$
			case "jc-number" -> TokenType.NUMBER; //$NON-NLS-1$
			case "jc-type-arg" -> TokenType.TYPE_ARGUMENT; //$NON-NLS-1$
			case "jc-field" -> TokenType.FIELD; //$NON-NLS-1$
			case "jc-static-field" -> TokenType.STATIC_FIELD; //$NON-NLS-1$
			case "jc-static-final-field" -> TokenType.STATIC_FINAL_FIELD; //$NON-NLS-1$
			case "jc-enum" -> TokenType.ENUM; //$NON-NLS-1$
			default -> TokenType.DEFAULT;
		};
	}

	private static List<SemanticToken> tokenizeWithTextBlockCodeTokenizer(String content, int baseOffset, String language) {
		ITextBlockCodeTokenizer tokenizer= getTokenizer();
		if (tokenizer == null) {
			return Collections.emptyList();
		}
		List<CodeToken> codeTokens;
		try {
			codeTokens= tokenizer.tokenizeCode(language, content);
		} catch (Exception | LinkageError e) {
			if (!fTokenizerFailed) {
				fTokenizerFailed= true;
				JavaPlugin.logErrorMessage("Text block code tokenizer failed: " + e.getMessage()); //$NON-NLS-1$
			}
			return Collections.emptyList();
		}
		if (codeTokens == null) {
			return Collections.emptyList();
		}
		List<SemanticToken> result= new ArrayList<>(codeTokens.size());
		for (CodeToken ct : codeTokens) {
			TokenType type= mapCodeTokenTypeToTokenType(ct.type());
			result.add(new SemanticToken(baseOffset + ct.offset(), ct.length(), type));
		}
		return result;
	}

	private static TokenType mapCodeTokenTypeToTokenType(int type) {
		return switch (type) {
			case ITextBlockCodeTokenType.TOKEN_KEYWORD -> TokenType.KEYWORD;
			case ITextBlockCodeTokenType.TOKEN_STRING -> TokenType.STRING;
			case ITextBlockCodeTokenType.TOKEN_SINGLE_LINE_COMMENT -> TokenType.SINGLE_LINE_COMMENT;
			case ITextBlockCodeTokenType.TOKEN_MULTI_LINE_COMMENT -> TokenType.MULTI_LINE_COMMENT;
			case ITextBlockCodeTokenType.TOKEN_NUMBER -> TokenType.NUMBER;
			case ITextBlockCodeTokenType.TOKEN_OPERATOR -> TokenType.OPERATOR;
			case ITextBlockCodeTokenType.TOKEN_TYPE -> TokenType.CLASS;
			case ITextBlockCodeTokenType.TOKEN_METHOD -> TokenType.METHOD;
			case ITextBlockCodeTokenType.TOKEN_VARIABLE -> TokenType.LOCAL_VARIABLE;
			case ITextBlockCodeTokenType.TOKEN_BRACKET -> TokenType.BRACKET;
			default -> TokenType.DEFAULT;
		};
	}

	private static ITextBlockCodeTokenizer getTokenizer() {
		if (!fTokenizerInitialized) {
			initTokenizer();
		}
		return fTokenizer;
	}

	private static synchronized void initTokenizer() {
		if (fTokenizerInitialized) {
			return;
		}
		try {
			IConfigurationElement[] elements= Platform.getExtensionRegistry()
					.getConfigurationElementsFor(EXTENSION_POINT_ID);
			for (IConfigurationElement element : elements) {
				try {
					Object obj= element.createExecutableExtension("class"); //$NON-NLS-1$
					if (obj instanceof ITextBlockCodeTokenizer tokenizer) {
						fTokenizer= tokenizer;
						break;
					}
				} catch (Exception | LinkageError e) {
					JavaPlugin.logErrorMessage("Failed to load text block code tokenizer: " + e.getMessage()); //$NON-NLS-1$
				}
			}
		} catch (Exception e) {
			JavaPlugin.logErrorMessage("Failed to load text block code tokenizer: " + e.getMessage()); //$NON-NLS-1$
		}
		fTokenizerInitialized= true;
	}
}
