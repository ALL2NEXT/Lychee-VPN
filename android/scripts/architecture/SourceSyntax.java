package architecture;

import org.jetbrains.kotlin.com.intellij.ide.highlighter.JavaFileType;
import org.jetbrains.kotlin.com.intellij.openapi.project.Project;
import org.jetbrains.kotlin.com.intellij.psi.*;
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.kotlin.lexer.KtTokens;
import org.jetbrains.kotlin.psi.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Extracts names from the Kotlin and Java syntax trees. Resolution is performed against the source index. */
final class SourceSyntax {
    record Import(String target, String alias, boolean wildcard, PsiElement site) {}

    record Symbol(String name, PsiElement declaration, boolean extension, boolean privateDeclaration) {}

    record Reference(String name, PsiElement site, boolean selector) {}

    private SourceSyntax() {}

    static PsiFile parse(Project project, String name, String contents) {
        // Kotlin PSI consumes normalized document text, including on Windows checkouts.
        contents = contents.replace("\r\n", "\n").replace('\r', '\n');
        if (contents.startsWith("\uFEFF")) contents = contents.substring(1);
        if (name.endsWith(".kt")) {
            return new KtPsiFactory(project, false).createFile(name, contents);
        }
        return PsiFileFactory.getInstance(project).createFileFromText(name, JavaFileType.INSTANCE, contents);
    }

    static String packageName(PsiFile file) {
        if (file instanceof KtFile kt) return kt.getPackageFqName().asString();
        return ((PsiJavaFile) file).getPackageName();
    }

    static List<Import> imports(PsiFile file) {
        var imports = new ArrayList<Import>();
        if (file instanceof KtFile kt) {
            for (var directive : kt.getImportDirectives()) {
                var name = directive.getImportedFqName();
                if (name != null) imports.add(new Import(name.asString(), directive.getAliasName(), directive.isAllUnder(), directive));
            }
        } else {
            var list = ((PsiJavaFile) file).getImportList();
            if (list == null) return imports;
            for (var directive : list.getAllImportStatements()) {
                var reference = directive.getImportReference();
                if (reference != null) imports.add(new Import(reference.getText(), null, directive.isOnDemand(), directive));
            }
        }
        return imports;
    }

    static List<Symbol> declarations(PsiFile file) {
        String namespace = packageName(file);
        var symbols = new ArrayList<Symbol>();
        if (file instanceof KtFile kt) {
            String facade = kotlinFacade(kt);
            for (var declaration : kt.getDeclarations()) {
                indexKotlin(symbols, namespace, declaration);
                // Kotlin top-level functions/properties can also be called through their Java file facade.
                if (declaration instanceof KtNamedFunction function && function.getName() != null) {
                    symbols.add(new Symbol(qualify(qualify(namespace, facade), function.getName()), function,
                        false, function.hasModifier(KtTokens.PRIVATE_KEYWORD)));
                } else if (declaration instanceof KtProperty property && property.getName() != null) {
                    String name = property.getName();
                    String getter = "get" + Character.toUpperCase(name.charAt(0)) + name.substring(1);
                    boolean isPrivate = property.hasModifier(KtTokens.PRIVATE_KEYWORD);
                    symbols.add(new Symbol(qualify(qualify(namespace, facade), getter), property, false, isPrivate));
                    symbols.add(new Symbol(qualify(qualify(namespace, facade), name), property, false, isPrivate));
                }
            }
        } else {
            for (var declaration : ((PsiJavaFile) file).getClasses()) indexJava(symbols, namespace, declaration);
        }
        return symbols;
    }

    private static String kotlinFacade(KtFile file) {
        for (var annotation : file.getAnnotationEntries()) {
            if (annotation.getShortName() == null || !annotation.getShortName().asString().equals("JvmName")) continue;
            if (annotation.getValueArguments().size() != 1) continue;
            var argument = annotation.getValueArguments().get(0).getArgumentExpression();
            if (argument instanceof KtStringTemplateExpression string && string.getEntries().length == 1 &&
                string.getEntries()[0] instanceof KtLiteralStringTemplateEntry literal) {
                return literal.getText();
            }
        }
        String basename = file.getName().substring(0, file.getName().length() - 3);
        return Character.toUpperCase(basename.charAt(0)) + basename.substring(1) + "Kt";
    }

    private static void indexKotlin(List<Symbol> index, String parent, KtDeclaration declaration) {
        if (!(declaration instanceof KtNamedDeclaration named) || named.getName() == null) return;
        String qualified = qualify(parent, named.getName());
        boolean extension = named instanceof KtCallableDeclaration callable && callable.getReceiverTypeReference() != null;
        boolean isPrivate = named.hasModifier(KtTokens.PRIVATE_KEYWORD);
        index.add(new Symbol(qualified, named, extension, isPrivate));
        if (named instanceof KtClassOrObject type) {
            for (var member : type.getDeclarations()) {
                indexKotlin(index, qualified, member);
                if (member instanceof KtObjectDeclaration companion && companion.isCompanion()) {
                    for (var staticMember : companion.getDeclarations()) indexKotlin(index, qualified, staticMember);
                }
            }
        }
    }

    private static void indexJava(List<Symbol> index, String parent, PsiClass type) {
        if (type.getName() == null) return;
        String qualified = qualify(parent, type.getName());
        index.add(new Symbol(qualified, type, false, type.hasModifierProperty(PsiModifier.PRIVATE)));
        for (var field : type.getFields()) {
            index.add(new Symbol(qualify(qualified, field.getName()), field, false, field.hasModifierProperty(PsiModifier.PRIVATE)));
        }
        for (var method : type.getMethods()) {
            index.add(new Symbol(qualify(qualified, method.getName()), method, false, method.hasModifierProperty(PsiModifier.PRIVATE)));
        }
        for (var nested : type.getInnerClasses()) indexJava(index, qualified, nested);
    }

    static void references(PsiElement root, Consumer<Reference> emit) {
        root.accept(new PsiRecursiveElementWalkingVisitor() {
            @Override public void visitElement(PsiElement element) {
                if (element instanceof KtImportList || element instanceof KtPackageDirective ||
                    element instanceof PsiImportList || element instanceof PsiPackageStatement) return;
                if (element instanceof KtUserType type) {
                    if (type.getParent() instanceof KtUserType parent && parent.getQualifier() == type) return;
                    String name = kotlinTypeName(type);
                    if (name != null) emit.accept(new Reference(name, type, false));
                    for (var qualifier = type; qualifier != null; qualifier = qualifier.getQualifier()) {
                        if (qualifier.getTypeArgumentList() != null) qualifier.getTypeArgumentList().accept(this);
                    }
                    return;
                }
                if (element instanceof KtDotQualifiedExpression qualified) {
                    String name = kotlinExpressionName(qualified);
                    if (name != null) emit.accept(new Reference(name, qualified, false));
                } else if (element instanceof KtNameReferenceExpression simple) {
                    boolean selector = false;
                    var parent = simple.getParent();
                    var expression = parent instanceof KtCallExpression call && call.getCalleeExpression() == simple
                        ? parent : simple;
                    if (expression.getParent() instanceof KtQualifiedExpression qualified) {
                        selector = qualified.getSelectorExpression() == expression;
                    }
                    emit.accept(new Reference(simple.getReferencedName(), simple, selector));
                } else if (element instanceof PsiJavaCodeReferenceElement java) {
                    String name = javaReferenceName(java);
                    if (name != null) emit.accept(new Reference(name, java, java.getQualifier() != null && !name.contains(".")));
                }
                super.visitElement(element);
            }
        });
    }

    private static String kotlinTypeName(KtUserType type) {
        String name = type.getReferencedName();
        if (type.getQualifier() == null || name == null) return name;
        String prefix = kotlinTypeName(type.getQualifier());
        return prefix == null ? null : qualify(prefix, name);
    }

    static String kotlinExpressionName(PsiElement expression) {
        if (expression instanceof KtNameReferenceExpression name) return name.getReferencedName();
        if (expression instanceof KtCallExpression call) return kotlinExpressionName(call.getCalleeExpression());
        if (expression instanceof KtDotQualifiedExpression qualified) {
            // Calls break a static path. Continue visiting the receiver and its arguments separately.
            if (qualified.getReceiverExpression() instanceof KtCallExpression) return null;
            String prefix = kotlinExpressionName(qualified.getReceiverExpression());
            String member = kotlinExpressionName(qualified.getSelectorExpression());
            if (prefix != null && member != null) return qualify(prefix, member);
        }
        return null;
    }

    private static String javaReferenceName(PsiJavaCodeReferenceElement reference) {
        String name = reference.getReferenceName();
        if (name == null || reference.getQualifier() == null) return name;
        if (reference.getQualifier() instanceof PsiJavaCodeReferenceElement qualifier) {
            String prefix = javaReferenceName(qualifier);
            if (prefix != null) return qualify(prefix, name);
        }
        return null;
    }

    static void publicSignatures(PsiFile file, Consumer<PsiElement> signature, Consumer<PsiElement> inferred,
                                 Consumer<PsiElement> mutable) {
        if (file instanceof KtFile kt) {
            for (var declaration : kt.getDeclarations()) kotlinSignature(declaration, signature, inferred, mutable);
        } else {
            for (var type : ((PsiJavaFile) file).getClasses()) javaSignature(type, signature, mutable);
        }
    }

    private static void kotlinSignature(KtDeclaration declaration, Consumer<PsiElement> signature,
                                        Consumer<PsiElement> inferred, Consumer<PsiElement> mutable) {
        if (declaration.hasModifier(KtTokens.PRIVATE_KEYWORD)) return;
        declaration.getAnnotationEntries().forEach(signature);
        if (declaration instanceof KtCallableDeclaration callable) {
            emit(callable.getTypeReference(), signature);
            emit(callable.getReceiverTypeReference(), signature);
            for (var parameter : callable.getValueParameters()) emit(parameter.getTypeReference(), signature);
        }
        if (declaration instanceof KtTypeParameterListOwner generic) {
            emit(generic.getTypeParameterList(), signature);
            emit(generic.getTypeConstraintList(), signature);
        }
        if (declaration instanceof KtClassOrObject type) {
            for (var entry : type.getSuperTypeListEntries()) emit(entry.getTypeReference(), signature);
            var constructor = type.getPrimaryConstructor();
            if (constructor != null) {
                kotlinSignature(constructor, signature, inferred, mutable);
                for (var parameter : constructor.getValueParameters()) {
                    if (parameter.hasValOrVar() && parameter.isMutable() && !parameter.hasModifier(KtTokens.PRIVATE_KEYWORD)) {
                        emit(parameter, mutable);
                    }
                    if (parameter.hasValOrVar() && !parameter.hasModifier(KtTokens.PRIVATE_KEYWORD)) {
                        emit(parameter.getTypeReference(), signature);
                    }
                }
            }
            for (var member : type.getDeclarations()) kotlinSignature(member, signature, inferred, mutable);
        } else if (declaration instanceof KtTypeAlias alias) {
            emit(alias.getTypeReference(), signature);
        } else if (declaration instanceof KtProperty property) {
            if (property.isVar() && (property.getSetter() == null ||
                !property.getSetter().hasModifier(KtTokens.PRIVATE_KEYWORD))) emit(property, mutable);
            if (property.getTypeReference() == null) {
                emit(property.getInitializer(), inferred);
                if (property.getGetter() != null && !property.getGetter().hasBlockBody()) {
                    emit(property.getGetter().getBodyExpression(), inferred);
                }
            }
        } else if (declaration instanceof KtNamedFunction function && function.getTypeReference() == null && !function.hasBlockBody()) {
            emit(function.getBodyExpression(), inferred);
        }
    }

    private static void javaSignature(PsiClass type, Consumer<PsiElement> signature, Consumer<PsiElement> mutable) {
        if (type.hasModifierProperty(PsiModifier.PRIVATE)) return;
        if (type.getModifierList() != null) {
            for (var annotation : type.getModifierList().getAnnotations()) emit(annotation, signature);
        }
        emit(type.getExtendsList(), signature);
        emit(type.getImplementsList(), signature);
        emit(type.getTypeParameterList(), signature);
        for (var field : type.getFields()) {
            if (field.hasModifierProperty(PsiModifier.PRIVATE) || field instanceof PsiEnumConstant) continue;
            emit(field.getTypeElement(), signature);
            if (!field.hasModifierProperty(PsiModifier.FINAL)) emit(field, mutable);
        }
        for (var method : type.getMethods()) {
            if (method.hasModifierProperty(PsiModifier.PRIVATE)) continue;
            emit(method.getReturnTypeElement(), signature);
            emit(method.getTypeParameterList(), signature);
            emit(method.getThrowsList(), signature);
            for (var parameter : method.getParameterList().getParameters()) emit(parameter.getTypeElement(), signature);
        }
        for (var nested : type.getInnerClasses()) javaSignature(nested, signature, mutable);
    }

    static boolean shadowed(Reference reference, String firstName) {
        int offset = reference.site().getTextOffset();
        boolean typeReference = reference.site() instanceof KtUserType ||
            PsiTreeUtil.getParentOfType(reference.site(), PsiTypeElement.class) != null;
        for (PsiElement cursor = reference.site().getParent(); cursor != null; cursor = cursor.getParent()) {
            if (cursor instanceof KtTypeParameterListOwner generic && generic.getTypeParameters().stream()
                .anyMatch(decl -> firstName.equals(decl.getName()))) return true;
            if (cursor instanceof KtFunction function && !typeReference && function.getValueParameters().stream()
                .anyMatch(decl -> firstName.equals(decl.getName()))) return true;
            if (cursor instanceof KtClassOrObject type && !typeReference && type.getPrimaryConstructorParameters().stream()
                .anyMatch(decl -> firstName.equals(decl.getName()))) return true;
            if (cursor instanceof KtBlockExpression block) {
                for (var statement : block.getStatements()) {
                    if (statement.getTextOffset() >= offset) break;
                    if (statement instanceof KtNamedDeclaration named && firstName.equals(named.getName()) &&
                        (!typeReference || named instanceof KtClassOrObject)) return true;
                    if (!typeReference && statement instanceof KtDestructuringDeclaration destructured &&
                        destructured.getEntries().stream().anyMatch(entry -> firstName.equals(entry.getName()))) return true;
                }
            }
            if (!typeReference && cursor instanceof KtClassOrObject type && type.getDeclarations().stream()
                .anyMatch(decl -> decl instanceof KtNamedDeclaration named && firstName.equals(named.getName()))) return true;
            if (!typeReference && cursor instanceof PsiMethod method && List.of(method.getParameterList().getParameters())
                .stream().anyMatch(parameter -> firstName.equals(parameter.getName()))) return true;
            if (!typeReference && cursor instanceof PsiCodeBlock block) {
                for (var statement : block.getStatements()) {
                    if (statement.getTextOffset() >= offset) break;
                    if (statement instanceof PsiDeclarationStatement declarations) {
                        for (var declared : declarations.getDeclaredElements()) {
                            if (declared instanceof PsiVariable variable && firstName.equals(variable.getName())) return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    static KtProperty enclosingProperty(PsiElement expression, String name) {
        for (var parent = expression.getParent(); parent != null; parent = parent.getParent()) {
            List<KtDeclaration> declarations;
            if (parent instanceof KtClassOrObject type) declarations = type.getDeclarations();
            else if (parent instanceof KtFile file) declarations = file.getDeclarations();
            else continue;
            for (var declaration : declarations) {
                if (declaration instanceof KtProperty property && name.equals(property.getName()) &&
                    !PsiTreeUtil.isAncestor(property, expression, false)) return property;
            }
        }
        return null;
    }

    private static void emit(PsiElement element, Consumer<PsiElement> consumer) {
        if (element != null) consumer.accept(element);
    }

    static String qualify(String parent, String name) {
        return parent.isEmpty() ? name : parent + "." + name;
    }
}
