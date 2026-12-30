/*******************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package org.eclipse.jdt.internal.ui.fix;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;

import org.eclipse.text.edits.TextEditGroup;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.ClassInstanceCreation;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.Name;
import org.eclipse.jdt.core.dom.QualifiedName;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SimpleType;
import org.eclipse.jdt.core.dom.ThisExpression;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.rewrite.ASTRewrite;
import org.eclipse.jdt.core.dom.rewrite.ImportRewrite;
import org.eclipse.jdt.core.manipulation.JavaManipulation;
import org.eclipse.jdt.core.search.IJavaSearchConstants;
import org.eclipse.jdt.core.search.SearchEngine;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.jdt.core.search.SearchParticipant;
import org.eclipse.jdt.core.search.SearchPattern;
import org.eclipse.jdt.core.search.SearchRequestor;

import org.eclipse.jdt.internal.corext.codemanipulation.ContextSensitiveImportRewriteContext;
import org.eclipse.jdt.internal.corext.dom.ASTNodes;
import org.eclipse.jdt.internal.corext.dom.Bindings;
import org.eclipse.jdt.internal.corext.dom.IASTSharedValues;
import org.eclipse.jdt.internal.corext.dom.ScopeAnalyzer;
import org.eclipse.jdt.internal.corext.fix.CompilationUnitRewriteOperationsFixCore.CompilationUnitRewriteOperation;
import org.eclipse.jdt.internal.corext.fix.LinkedProposalModelCore;
import org.eclipse.jdt.internal.corext.refactoring.structure.CompilationUnitRewrite;
import org.eclipse.jdt.internal.corext.refactoring.structure.ImportRemover;
import org.eclipse.jdt.internal.corext.refactoring.util.RefactoringASTParser;
import org.eclipse.jdt.internal.corext.util.Messages;
import org.eclipse.jdt.internal.corext.util.SearchUtils;

import org.eclipse.jdt.internal.ui.fix.StaticInnerClassCleanUpCore.StaticInnerClassOperation;

/**
 * Plans the interactive, source-only extension of the static-inner cleanup.
 * The plan retains binding keys and compilation units, never AST nodes: cleanup
 * fixes can be retried on a fresh AST after another cleanup changes the source.
 */
final class StaticInnerClassCleanUpScope {

	private record Candidate(String key, String name, ICompilationUnit declaration, Map<ICompilationUnit, Integer> creations) {
		Candidate {
			creations= Collections.unmodifiableMap(new LinkedHashMap<>(creations));
		}

		List<ICompilationUnit> changedUnits() {
			return creations.entrySet().stream()
					.filter(entry -> declaration.equals(entry.getKey()) || entry.getValue().intValue() > 0)
					.map(Map.Entry::getKey).toList();
		}
	}

	private final IJavaProject fProject;
	private final Set<String> fLocalTypes;
	private final List<Candidate> fCandidates;
	private final IProgressMonitor fMonitor;
	private final Set<ICompilationUnit> fValidatedUnits= new HashSet<>();

	private StaticInnerClassCleanUpScope(IJavaProject project, Set<String> localTypes, List<Candidate> candidates, IProgressMonitor monitor) {
		fProject= project;
		fLocalTypes= Set.copyOf(localTypes);
		fCandidates= List.copyOf(candidates);
		fMonitor= monitor;
	}

	static StaticInnerClassCleanUpScope create(IJavaProject project, Collection<ICompilationUnit> units, IProgressMonitor progressMonitor) throws CoreException {
		IProgressMonitor monitor= progressMonitor == null ? new NullProgressMonitor() : progressMonitor;
		checkCanceled(monitor);
		Map<ICompilationUnit, CompilationUnit> roots= new HashMap<>();
		Map<ICompilationUnit, Set<String>> unsupportedReferences= new HashMap<>();
		Map<ICompilationUnit, CreationValidator> creationValidators= new HashMap<>();
		Set<String> localTypes= new HashSet<>();
		List<Candidate> candidates= new ArrayList<>();
		List<StaticInnerClassOperation> localOperations= new ArrayList<>();
		for (ICompilationUnit unit : units) {
			checkCanceled(monitor);
			if (!unit.exists() || unit.isReadOnly() || !project.equals(unit.getJavaProject())) {
				continue;
			}
			CompilationUnit root= parse(unit.getPrimary(), roots, monitor);
			for (StaticInnerClassOperation operation : StaticInnerClassCleanUpCore.findOperations(root)) {
				TypeDeclaration declaration= operation.visited;
				String key= typeKey(declaration.resolveBinding());
				if (key == null) {
					continue;
				}
				Set<ICompilationUnit> references= findReferences(declaration.resolveBinding(), project, monitor);
				if (references == null) {
					continue;
				}
				ICompilationUnit owner= unit.getPrimary();
				references.add(owner);
				// Preserve local fixes that can themselves repair existing errors,
				// such as references through different enclosing type arguments.
				if (references.size() == 1 && creations(root, key).equals(operation.dynamicClassInstanceCreations)) {
					localTypes.add(key);
					localOperations.add(operation);
					continue;
				}
				if (hasErrors(root) || !isSupportedDeclaration(declaration)) {
					continue;
				}
				Map<ICompilationUnit, Integer> counts= new LinkedHashMap<>();
				counts.put(owner, Integer.valueOf(0));
				boolean supported= true;
				for (ICompilationUnit reference : references) {
					CompilationUnit client= parse(reference, roots, monitor);
					List<ClassInstanceCreation> creations= creations(client, key);
					Set<String> unsupported= unsupportedReferences.computeIfAbsent(reference, source -> collectUnsupportedTypeReferences(roots.get(source), monitor));
					CreationValidator validator= creationValidators.computeIfAbsent(reference, source -> new CreationValidator(roots.get(source)));
					if (hasErrors(client) || unsupported.contains(key) || !validator.supports(creations)) {
						supported= false;
						break;
					}
					counts.put(reference, Integer.valueOf(creations.size()));
				}
				if (supported) {
					candidates.add(new Candidate(key, declaration.resolveBinding().getQualifiedName(), owner, counts));
				}
			}
		}

		// Removing a qualifier must not leave a previously used local unused. Count
		// all planned removals together, including other candidates in the same CU.
		Set<ASTNode> removedQualifiers= new HashSet<>();
		for (StaticInnerClassOperation operation : localOperations) {
			addQualifiers(removedQualifiers, operation.dynamicClassInstanceCreations);
		}
		for (Candidate candidate : candidates) {
			for (ICompilationUnit unit : candidate.creations().keySet()) {
				addQualifiers(removedQualifiers, creations(roots.get(unit), candidate.key()));
			}
		}
		Map<ICompilationUnit, Set<String>> retainedVariables= new HashMap<>();
		for (Candidate candidate : candidates) {
			for (ICompilationUnit unit : candidate.creations().keySet()) {
				retainedVariables.computeIfAbsent(unit, source -> collectRetainedVariables(roots.get(source), removedQualifiers, monitor));
			}
		}
		candidates.removeIf(candidate -> candidate.creations().keySet().stream()
				.anyMatch(unit -> creations(roots.get(unit), candidate.key()).stream()
						.anyMatch(creation -> !retainsQualifierUse(creation, retainedVariables.get(unit)))));
		checkCanceled(monitor);
		return new StaticInnerClassCleanUpScope(project, localTypes, candidates, monitor);
	}

	Collection<ICompilationUnit> getCompilationUnits() {
		Set<ICompilationUnit> result= new LinkedHashSet<>();
		for (Candidate candidate : fCandidates) {
			result.add(candidate.declaration());
			result.addAll(candidate.creations().keySet());
		}
		return List.copyOf(result);
	}

	List<CompilationUnitRewriteOperation> getOperations(CompilationUnit root, List<StaticInnerClassOperation> localOperations) throws CoreException {
		checkCanceled(fMonitor);
		ICompilationUnit unit= RefactoringASTParser.getCompilationUnit(root);
		if (unit == null || !fProject.equals(unit.getJavaProject())) {
			throw changedSource();
		}
		unit= unit.getPrimary();
		List<CompilationUnitRewriteOperation> result= new ArrayList<>();
		Set<ASTNode> removedQualifiers= new HashSet<>();
		for (StaticInnerClassOperation operation : localOperations) {
			String key= typeKey(operation.visited.resolveBinding());
			if (key != null && fLocalTypes.contains(key)) {
				result.add(operation);
				addQualifiers(removedQualifiers, operation.dynamicClassInstanceCreations);
			}
		}
		Map<Candidate, List<ClassInstanceCreation>> candidateCreations= new LinkedHashMap<>();
		Set<String> unsupportedReferences= null;
		CreationValidator validator= null;
		for (Candidate candidate : fCandidates) {
			Integer expected= candidate.creations().get(unit);
			if (expected == null) {
				continue;
			}
			if (unsupportedReferences == null) {
				unsupportedReferences= collectUnsupportedTypeReferences(root, fMonitor);
			}
			if (validator == null) {
				validator= new CreationValidator(root);
			}
			List<ClassInstanceCreation> creations= creations(root, candidate.key());
			if (hasErrors(root) || unsupportedReferences.contains(candidate.key()) || creations.size() != expected.intValue()
					|| !validator.supports(creations)) {
				throw changedSource();
			}
			if (unit.equals(candidate.declaration())) {
				TypeDeclaration declaration= localOperations.stream().map(operation -> operation.visited)
						.filter(type -> candidate.key().equals(typeKey(type.resolveBinding()))).findFirst().orElse(null);
				if (declaration == null || !isSupportedDeclaration(declaration)) {
					throw changedSource();
				}
				result.add(new StaticInnerClassOperation(declaration, List.of()));
			}
			candidateCreations.put(candidate, creations);
			addQualifiers(removedQualifiers, creations);
		}
		Set<String> retainedVariables= candidateCreations.isEmpty() ? Set.of() : collectRetainedVariables(root, removedQualifiers, fMonitor);
		List<ClassInstanceCreation> rewrittenCreations= new ArrayList<>();
		for (List<ClassInstanceCreation> creations : candidateCreations.values()) {
			if (creations.stream().anyMatch(creation -> !retainsQualifierUse(creation, retainedVariables))) {
				throw changedSource();
			}
			rewrittenCreations.addAll(creations);
		}
		if (!rewrittenCreations.isEmpty()) {
			result.add(new ConstructorCallsOperation(rewrittenCreations));
		}
		if (!candidateCreations.isEmpty()) {
			fValidatedUnits.add(unit);
		}
		checkCanceled(fMonitor);
		return result;
	}

	Collection<Map<String, Object>> getPreview(IJavaProject project) throws CoreException {
		checkCanceled(fMonitor);
		if (!fProject.equals(project) || !fValidatedUnits.containsAll(getCompilationUnits())) {
			throw changedSource();
		}
		List<Map<String, Object>> result= new ArrayList<>();
		for (Candidate candidate : fCandidates) {
			result.add(Map.of(
					"id", StaticInnerClassCleanUpCore.class.getName() + ':' + candidate.key(), //$NON-NLS-1$
					"name", Messages.format(MultiFixMessages.StaticInnerClassCleanUp_multifile_description, candidate.name()), //$NON-NLS-1$
					"description", MultiFixMessages.StaticInnerClassCleanUp_multifile_details, //$NON-NLS-1$
					"compilationUnits", candidate.changedUnits())); //$NON-NLS-1$
		}
		return List.copyOf(result);
	}

	private static CompilationUnit parse(ICompilationUnit unit, Map<ICompilationUnit, CompilationUnit> roots, IProgressMonitor monitor) {
		checkCanceled(monitor);
		return roots.computeIfAbsent(unit, source -> new RefactoringASTParser(IASTSharedValues.SHARED_AST_LEVEL).parse(source, true, monitor));
	}

	private static Set<ICompilationUnit> findReferences(ITypeBinding binding, IJavaProject project, IProgressMonitor monitor) throws CoreException {
		if (!(binding.getJavaElement() instanceof IType type)) {
			return null;
		}
		SearchPattern pattern= SearchPattern.createPattern(type, IJavaSearchConstants.REFERENCES, SearchUtils.GENERICS_AGNOSTIC_MATCH_RULE);
		if (pattern == null) {
			return null;
		}
		Set<ICompilationUnit> result= new LinkedHashSet<>();
		boolean[] complete= { true };
		new SearchEngine().search(pattern, new SearchParticipant[] { SearchEngine.getDefaultSearchParticipant() }, SearchEngine.createWorkspaceScope(), new SearchRequestor() {
			@Override
			public void acceptSearchMatch(SearchMatch match) {
				checkCanceled(monitor);
				if (match.isInsideDocComment()) {
					return;
				}
				if (match.getAccuracy() != SearchMatch.A_ACCURATE || !(match.getElement() instanceof IJavaElement element)) {
					complete[0]= false;
					return;
				}
				IJavaElement ancestor= element.getAncestor(IJavaElement.COMPILATION_UNIT);
				if (!(ancestor instanceof ICompilationUnit unit) || !unit.exists() || unit.isReadOnly() || !project.equals(unit.getJavaProject())) {
					complete[0]= false;
					return;
				}
				result.add(unit.getPrimary());
			}
		}, monitor);
		return complete[0] ? result : null;
	}

	private static boolean isSupportedDeclaration(TypeDeclaration type) {
		for (MethodDeclaration method : type.getMethods()) {
			if (method.isConstructor() && method.getReceiverType() != null) {
				return false;
			}
		}
		return Modifier.isFinal(type.getModifiers()) && type.typeParameters().isEmpty()
				&& type.getParent() instanceof TypeDeclaration outer && Modifier.isFinal(outer.getModifiers())
				&& outer.typeParameters().isEmpty() && outer.getParent() instanceof CompilationUnit
				&& typeKey(type.resolveBinding()) != null && typeKey(outer.resolveBinding()) != null;
	}

	private static String typeKey(ITypeBinding binding) {
		return binding == null || binding.isRecovered() ? null : binding.getTypeDeclaration().getKey();
	}

	private static boolean hasErrors(CompilationUnit root) {
		for (IProblem problem : root.getProblems()) {
			if (problem.isError()) {
				return true;
			}
		}
		return false;
	}

	private static Set<String> collectUnsupportedTypeReferences(CompilationUnit root, IProgressMonitor monitor) {
		Set<String> result= new HashSet<>();
		root.accept(new ASTVisitor() {
			@Override
			public boolean preVisit2(ASTNode node) {
				checkCanceled(monitor);
				if (node instanceof Type type) {
					ITypeBinding binding= type.resolveBinding();
					if (binding != null && binding.isArray()) {
						binding= binding.getElementType();
					}
					while (binding != null) {
						ITypeBinding enclosing= binding.getDeclaringClass();
						String key= typeKey(binding);
						// Use the reference binding: its enclosing type retains annotations
						// written before a field, return type, or other member-type use.
						if (key != null && enclosing != null && (enclosing.isRecovered() || enclosing.getTypeAnnotations().length > 0)) {
							result.add(key);
						}
						binding= enclosing;
					}
				}
				return true;
			}
		});
		return result;
	}

	private static List<ClassInstanceCreation> creations(CompilationUnit root, String key) {
		List<ClassInstanceCreation> result= new ArrayList<>();
		root.accept(new ASTVisitor() {
			@Override
			public boolean visit(ClassInstanceCreation creation) {
				if (creation.getExpression() != null && key.equals(typeKey(creation.getType().resolveBinding()))) {
					result.add(creation);
				}
				return true;
			}
		});
		return result;
	}

	private static boolean hasSafeQualifier(ClassInstanceCreation creation) {
		IMethodBinding constructor= creation.resolveConstructorBinding();
		if (constructor == null || constructor.isRecovered() || !(creation.getType() instanceof SimpleType simpleType)
				|| !simpleType.annotations().isEmpty() || creation.getAnonymousClassDeclaration() != null) {
			return false;
		}
		Expression expression= ASTNodes.getUnparenthesedExpression(creation.getExpression());
		if (expression instanceof ThisExpression) {
			return typeKey(expression.resolveTypeBinding()) != null;
		}
		if (!(expression instanceof SimpleName name) || !(name.resolveBinding() instanceof IVariableBinding variable)
				|| variable.isField() || variable.isParameter() || variable.isRecovered()
				|| !(Modifier.isFinal(variable.getModifiers()) || variable.isEffectivelyFinal())) {
			return false;
		}
		ASTNode declaration= ((CompilationUnit) creation.getRoot()).findDeclaringNode(variable);
		return declaration instanceof VariableDeclarationFragment fragment && fragment.getInitializer() != null
				&& ASTNodes.getUnparenthesedExpression(fragment.getInitializer()) instanceof ClassInstanceCreation initializer
				&& initializer.resolveConstructorBinding() != null && !initializer.resolveConstructorBinding().isRecovered();
	}

	private static void addQualifiers(Set<ASTNode> result, List<ClassInstanceCreation> creations) {
		for (ClassInstanceCreation creation : creations) {
			result.add(creation.getExpression());
		}
	}

	private static String variableKey(SimpleName name) {
		if (!(name.resolveBinding() instanceof IVariableBinding variable) || variable.isRecovered()) {
			return null;
		}
		IVariableBinding declaration= variable.getVariableDeclaration();
		return declaration == null || declaration.isRecovered() ? null : declaration.getKey();
	}

	private static Set<String> collectRetainedVariables(CompilationUnit root, Set<ASTNode> removedQualifiers, IProgressMonitor monitor) {
		Set<String> result= new HashSet<>();
		root.accept(new ASTVisitor() {
			@Override
			public boolean preVisit2(ASTNode node) {
				checkCanceled(monitor);
				return !removedQualifiers.contains(node);
			}

			@Override
			public boolean visit(SimpleName name) {
				if (!name.isDeclaration()) {
					String key= variableKey(name);
					if (key != null) {
						result.add(key);
					}
				}
				return true;
			}
		});
		return result;
	}

	private static boolean retainsQualifierUse(ClassInstanceCreation creation, Set<String> retainedVariables) {
		Expression expression= ASTNodes.getUnparenthesedExpression(creation.getExpression());
		if (!(expression instanceof SimpleName qualifier)) {
			return true;
		}
		String key= variableKey(qualifier);
		return key != null && retainedVariables.contains(key);
	}

	private static void checkCanceled(IProgressMonitor monitor) {
		if (monitor.isCanceled()) {
			throw new OperationCanceledException();
		}
	}

	private static CoreException changedSource() {
		return new CoreException(new Status(IStatus.ERROR, JavaManipulation.ID_PLUGIN, MultiFixMessages.StaticInnerClassCleanUp_changedSource));
	}

	/** Only used during one planning or rewrite pass; it is not part of the retained plan. */
	private static final class CreationValidator {
		private record TypeName(IType context, String name) {
		}

		private final CompilationUnit fRoot;
		private final ImportRewrite fImports;
		private final ScopeAnalyzer fScope;
		private final Map<TypeName, Boolean> fResolvedNames= new HashMap<>();

		CreationValidator(CompilationUnit root) {
			this(root, ImportRewrite.create(root, true));
		}

		CreationValidator(CompilationUnit root, ImportRewrite imports) {
			fRoot= root;
			fImports= imports;
			fScope= new ScopeAnalyzer(root);
		}

		boolean supports(List<ClassInstanceCreation> creations) throws CoreException {
			List<Type> outerTypes= new ArrayList<>();
			for (ClassInstanceCreation creation : creations) {
				if (!hasSafeQualifier(creation)) {
					return false;
				}
				outerTypes.add(outerType(creation));
			}
			for (int i= 0; i < creations.size(); i++) {
				if (!resolvesOuterType(creations.get(i), outerTypes.get(i))) {
					return false;
				}
			}
			return true;
		}

		Type outerType(ClassInstanceCreation creation) {
			ITypeBinding binding= creation.getType().resolveBinding();
			if (typeKey(binding) == null || typeKey(binding.getDeclaringClass()) == null) {
				return null;
			}
			return fImports.addImport(binding.getDeclaringClass(), fRoot.getAST(), new ContextSensitiveImportRewriteContext(creation, fImports));
		}

		boolean resolvesOuterType(ClassInstanceCreation creation, Type outerType) throws CoreException {
			if (!(outerType instanceof SimpleType simpleType)) {
				return false;
			}
			Name name= simpleType.getName();
			if (name.isSimpleName()) {
				return true;
			}
			while (name instanceof QualifiedName qualifiedName) {
				name= qualifiedName.getQualifier();
			}
			String firstSegment= ((SimpleName) name).getIdentifier();
			for (IBinding declaration : fScope.getDeclarationsInScope(creation.getStartPosition(), ScopeAnalyzer.TYPES)) {
				if (declaration instanceof ITypeBinding && firstSegment.equals(declaration.getName())) {
					return false;
				}
			}
			for (String addedImport : fImports.getAddedImports()) {
				if (firstSegment.equals(addedImport.substring(addedImport.lastIndexOf('.') + 1))) {
					return false;
				}
			}
			ITypeBinding enclosing= Bindings.getBindingOfParentType(creation);
			ICompilationUnit unit= RefactoringASTParser.getCompilationUnit(fRoot);
			if (enclosing == null || enclosing.isRecovered() || !(enclosing.getJavaElement() instanceof IType type) || unit == null) {
				return false;
			}
			TypeName lookup= new TypeName(type, firstSegment);
			Boolean resolved= fResolvedNames.get(lookup);
			if (resolved == null) {
				String[][] types= type.resolveType(firstSegment, unit.getOwner());
				resolved= Boolean.valueOf(types != null && types.length > 0);
				fResolvedNames.put(lookup, resolved);
			}
			return !resolved.booleanValue();
		}
	}

	private static final class ConstructorCallsOperation extends CompilationUnitRewriteOperation {
		private final List<ClassInstanceCreation> fCreations;

		ConstructorCallsOperation(List<ClassInstanceCreation> creations) {
			fCreations= creations;
		}

		@Override
		public void rewriteAST(CompilationUnitRewrite cuRewrite, LinkedProposalModelCore linkedModel) throws CoreException {
			AST ast= cuRewrite.getRoot().getAST();
			ASTRewrite rewrite= cuRewrite.getASTRewrite();
			ImportRewrite imports= cuRewrite.getImportRewrite();
			ImportRemover remover= cuRewrite.getImportRemover();
			CreationValidator validator= new CreationValidator(cuRewrite.getRoot(), imports);
			List<Type> outerTypes= new ArrayList<>();
			for (ClassInstanceCreation creation : fCreations) {
				outerTypes.add(validator.outerType(creation));
			}
			TextEditGroup group= createTextEditGroup(MultiFixMessages.StaticInnerClassCleanUp_description, cuRewrite);
			for (int i= 0; i < fCreations.size(); i++) {
				ClassInstanceCreation creation= fCreations.get(i);
				Type outer= outerTypes.get(i);
				if (!validator.resolvesOuterType(creation, outer)) {
					throw changedSource();
				}
				ITypeBinding binding= creation.getType().resolveBinding();
				remover.registerRemovedNode(creation.getType());
				remover.registerAddedImports(outer);
				rewrite.replace(creation.getType(), ast.newQualifiedType(outer, ast.newSimpleName(binding.getName())), group);
				rewrite.set(creation, ClassInstanceCreation.EXPRESSION_PROPERTY, null, group);
			}
		}
	}
}
