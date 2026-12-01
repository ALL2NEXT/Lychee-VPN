package architecture;

import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles;
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment;
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer;
import org.jetbrains.kotlin.com.intellij.psi.PsiElement;
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement;
import org.jetbrains.kotlin.com.intellij.psi.PsiFile;
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.kotlin.config.CompilerConfiguration;
import org.jetbrains.kotlin.psi.KtProperty;
import org.jetbrains.kotlin.psi.KtTypeAlias;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;

public final class ArchitectureCheck {
    private static final String PACKAGE_PATH = BoundaryRules.NAMESPACE.replace('.', '/') + "/";
    private static final List<String> SOURCE_ROOTS = List.of("java", "kotlin");

    record Diagnostic(String rule, String file, int line, String detail) {
        @Override public String toString() {
            return file + (line == 0 ? "" : ":" + line) + " [" + rule + "] " + detail;
        }
    }

    record Result(List<Diagnostic> diagnostics, Map<String, Set<String>> modules, int files, int edges) {}

    private record Source(String path, BoundaryRules.Location location, String namespace, PsiFile tree, boolean test) {}

    private record Resolved(Source source, SourceSyntax.Symbol symbol) {}

    private final BoundaryRules rules = new BoundaryRules();
    private final Map<String, List<Resolved>> symbols = new LinkedHashMap<>();
    private final Map<String, Set<String>> files = new TreeMap<>();
    private final Map<String, Set<String>> modules = new TreeMap<>();
    private final Map<List<String>, Diagnostic> violations = new LinkedHashMap<>();

    public static void main(String[] args) throws IOException {
        if (args.length < 1 || args.length > 2 || args.length == 2 && !args[1].equals("--graph")) {
            throw new IllegalArgumentException("Usage: ArchitectureCheck <app/src> [--graph]");
        }
        var result = check(Path.of(args[0]));
        if (args.length == 2) {
            result.modules().forEach((from, to) -> System.out.println(from + " -> " + String.join(", ", to)));
        }
        result.diagnostics().forEach(System.err::println);
        System.out.printf("Checked %d production source files and %d file dependencies. %d architecture violations.%n",
            result.files(), result.edges(), result.diagnostics().size());
        if (!result.diagnostics().isEmpty()) System.exit(1);
    }

    static Result check(Path appSources) throws IOException {
        var lifetime = Disposer.newDisposable("Android architecture checker");
        try {
            var environment = KotlinCoreEnvironment.createForProduction(lifetime, new CompilerConfiguration(), EnvironmentConfigFiles.JVM_CONFIG_FILES);
            var check = new ArchitectureCheck();
            var sources = check.readSources(appSources, environment);
            check.indexSources(sources);
            for (var source : sources) {
                if (!source.test()) check.inspect(source);
            }
            check.findCycles(check.files, "file-cycle");
            check.findCycles(check.modules, "module-cycle");
            return new Result(List.copyOf(check.violations.values()), check.modules, check.files.size(),
                check.files.values().stream().mapToInt(Set::size).sum());
        } finally {
            Disposer.dispose(lifetime);
        }
    }

    private List<Source> readSources(Path appSources, KotlinCoreEnvironment environment) throws IOException {
        var sources = new ArrayList<Source>();
        try (var entries = Files.list(appSources)) {
            for (var sourceSet : entries.filter(Files::isDirectory).sorted().toList()) {
                String setName = sourceSet.getFileName().toString();
                boolean test = setName.startsWith("test") || setName.startsWith("androidTest");
                for (String languages : SOURCE_ROOTS) {
                    var directory = sourceSet.resolve(languages);
                    if (!Files.isDirectory(directory)) continue;
                    try (var paths = Files.walk(directory)) {
                        for (var path : paths.filter(Files::isRegularFile).sorted().toList()) {
                            String name = path.getFileName().toString();
                            if (!name.endsWith(".kt") && !name.endsWith(".java")) continue;
                            String relative = slash(directory.relativize(path));
                            String display = slash(appSources.relativize(path));
                            var tree = SourceSyntax.parse(environment.getProject(), name, Files.readString(path));
                            String namespace = SourceSyntax.packageName(tree);
                            String location = relative.startsWith(PACKAGE_PATH) ? relative.substring(PACKAGE_PATH.length()) : relative;
                            var source = new Source(display, new BoundaryRules.Location(location), namespace, tree, test);
                            checkLayout(source, relative, name);
                            sources.add(source);
                        }
                    }
                }
            }
        }
        return sources;
    }

    private void checkLayout(Source source, String path, String name) {
        String expected = source.namespace().replace('.', '/') + '/' + name;
        if (!path.equals(expected) || !path.startsWith(PACKAGE_PATH)) {
            report("package-path", source, null, "package " + source.namespace() + " does not match " + path);
        }
        var location = source.location();
        if (location.layer().equals("feature") || source.namespace().equals(BoundaryRules.NAMESPACE + ".feature") ||
            source.namespace().startsWith(BoundaryRules.NAMESPACE + ".feature.")) {
            report("legacy-feature", source, null, "Use modules/<owner> for feature sources");
        } else if (!BoundaryRules.LAYERS.contains(location.layer()) ||
            location.layer().equals("modules") && !BoundaryRules.MODULES.contains(String.valueOf(location.module()))) {
            report("source-owner", source, null, "Unknown source owner in " + path);
        }
        if (source.test()) {
            for (var item : SourceSyntax.imports(source.tree())) {
                if (item.target().startsWith(BoundaryRules.NAMESPACE + ".feature.")) {
                    report("legacy-feature", source, item.site(), "Obsolete import " + item.target());
                }
            }
        }
        for (var error : PsiTreeUtil.findChildrenOfType(source.tree(), PsiErrorElement.class)) {
            report("source-syntax", source, error, error.getErrorDescription());
        }
    }

    private void indexSources(List<Source> sources) {
        for (var source : sources) {
            if (source.test()) continue;
            files.put(source.path(), new TreeSet<>());
            if (source.location().module() != null) modules.computeIfAbsent(source.location().module(), ignored -> new TreeSet<>());
            for (var symbol : SourceSyntax.declarations(source.tree())) {
                symbols.computeIfAbsent(symbol.name(), ignored -> new ArrayList<>()).add(new Resolved(source, symbol));
            }
        }
    }

    private void inspect(Source source) {
        List<SourceSyntax.Import> imports = SourceSyntax.imports(source.tree());
        for (var item : imports) {
            if (item.target().startsWith(BoundaryRules.NAMESPACE + ".feature.")) {
                report("legacy-feature", source, item.site(), "Obsolete import " + item.target());
            }
            if (item.wildcard()) {
                external(source, item.target(), item.site(), false);
            } else {
                visitResolved(source, item.target(), item.site(), resolveQualified(item.target()), false);
            }
        }
        SourceSyntax.references(source.tree(), reference -> inspectReference(source, imports, reference, false));
        if (source.location().api()) {
            SourceSyntax.publicSignatures(source.tree(),
                signature -> SourceSyntax.references(signature, reference -> inspectReference(source, imports, reference, true)),
                expression -> inspectInferred(source, imports, expression, new LinkedHashSet<>()),
                mutable -> report("api-mutable", source, mutable, "API properties must expose read-only state"));
        }
    }

    private void inspectReference(Source source, List<SourceSyntax.Import> imports, SourceSyntax.Reference reference, boolean publicType) {
        String name = reference.name();
        if (name.startsWith(BoundaryRules.NAMESPACE + ".feature.")) {
            report("legacy-feature", source, reference.site(), "Obsolete reference " + name);
        }
        resolve(source, imports, reference, (qualified, targets) ->
            visitResolved(source, qualified, reference.site(), targets, publicType));
    }

    private void inspectInferred(Source source, List<SourceSyntax.Import> imports, PsiElement expression, Set<PsiElement> seen) {
        if (!seen.add(expression)) return;
        String name = SourceSyntax.kotlinExpressionName(expression);
        if (name == null) return;
        var local = SourceSyntax.enclosingProperty(expression, name);
        if (local != null) {
            if (local.getTypeReference() != null) {
                SourceSyntax.references(local.getTypeReference(), ref -> inspectReference(source, imports, ref, true));
            } else if (local.getInitializer() != null) {
                inspectInferred(source, imports, local.getInitializer(), seen);
            }
            return;
        }
        var reference = new SourceSyntax.Reference(name, expression, false);
        resolve(source, imports, reference, (qualified, targets) -> {
            // A value returned by a member call need not have the type of its receiver.
            if (targets.isEmpty() && name.contains(".") && !qualified.equals(name) && !rules.leaksExternal(qualified)) return;
            visitResolved(source, qualified, expression, targets, true);
            for (var target : targets) {
                if (target.symbol().declaration() instanceof KtProperty property) {
                    if (property.getTypeReference() != null) {
                        var owner = target.source();
                        var ownerImports = SourceSyntax.imports(owner.tree());
                        SourceSyntax.references(property.getTypeReference(), ref -> inspectReference(owner, ownerImports, ref, true));
                    } else if (property.getInitializer() != null && target.source().equals(source)) {
                        inspectInferred(source, imports, property.getInitializer(), seen);
                    }
                }
            }
        });
    }

    @FunctionalInterface
    private interface Resolution { void accept(String qualifiedName, List<Resolved> targets); }

    private void resolve(Source source, List<SourceSyntax.Import> imports, SourceSyntax.Reference reference, Resolution visit) {
        String name = reference.name();
        int dot = name.indexOf('.');
        String first = dot < 0 ? name : name.substring(0, dot);
        if (looksQualified(name)) {
            // A lowercase local may share a name with the first segment of a package.
            if (!SourceSyntax.shadowed(reference, first)) visit.accept(name, resolveQualified(name));
            return;
        }
        if (!reference.selector() && SourceSyntax.shadowed(reference, first)) return;
        for (var item : imports) {
            if (item.wildcard()) continue;
            String simple = item.alias() != null ? item.alias() : item.target().substring(item.target().lastIndexOf('.') + 1);
            if (!first.equals(simple)) continue;
            String qualified = item.target() + name.substring(first.length());
            var matches = forReference(resolveQualified(qualified), reference);
            if (!reference.selector() || !matches.isEmpty()) visit.accept(qualified, matches);
            return;
        }
        String samePackage = SourceSyntax.qualify(source.namespace(), name);
        var siblings = forReference(resolveQualified(samePackage), reference);
        if (!siblings.isEmpty()) {
            visit.accept(samePackage, siblings);
            return;
        }
        for (var item : imports) {
            if (!item.wildcard()) continue;
            String qualified = SourceSyntax.qualify(item.target(), name);
            var matches = forReference(resolveQualified(qualified), reference);
            if (!matches.isEmpty() || !reference.selector() && rules.leaksExternal(qualified)) visit.accept(qualified, matches);
        }
    }

    private List<Resolved> forReference(List<Resolved> declarations, SourceSyntax.Reference reference) {
        if (!reference.selector()) return declarations;
        return declarations.stream().filter(item -> item.symbol().extension()).toList();
    }

    private boolean looksQualified(String name) {
        return name.startsWith(BoundaryRules.NAMESPACE + ".") || name.startsWith("android.") ||
            name.startsWith("androidx.") || name.startsWith("java.") || name.startsWith("javax.") ||
            name.startsWith("kotlinx.") || name.startsWith("okhttp3.") || name.startsWith("retrofit2.") ||
            name.startsWith("net.zetetic.") || name.startsWith("net.sqlcipher.") || name.startsWith("org.chromium.net.");
    }

    private List<Resolved> resolveQualified(String qualified) {
        String candidate = qualified;
        while (!candidate.isEmpty()) {
            var declarations = symbols.get(candidate);
            if (declarations != null) return declarations;
            int dot = candidate.lastIndexOf('.');
            if (dot < 0) break;
            candidate = candidate.substring(0, dot);
        }
        return List.of();
    }

    private void visitResolved(Source source, String qualified, PsiElement site, List<Resolved> declarations, boolean publicType) {
        if (declarations.isEmpty()) {
            external(source, qualified, site, publicType);
            return;
        }
        for (var match : declarations) {
            var target = match.source();
            if (!target.equals(source)) {
                files.get(source.path()).add(target.path());
                String owner = source.location().module();
                String dependency = target.location().module();
                if (owner != null && dependency != null && !owner.equals(dependency)) modules.get(owner).add(dependency);
                String rule = rules.dependency(source.location(), target.location(), match.symbol().privateDeclaration());
                if (rule != null) report(rule, source, site, target.path());
            }
            if (publicType && rules.leaksImplementation(target.location(), match.symbol().privateDeclaration())) {
                report("api-implementation", source, site, "Public signature exposes " + match.symbol().name());
            }
            // A public typealias in another source has its own signature checked at the declaration.
            if (publicType && match.symbol().declaration() instanceof KtTypeAlias alias &&
                !target.location().api() && alias.getTypeReference() != null) {
                SourceSyntax.references(alias.getTypeReference(), reference -> resolve(target, SourceSyntax.imports(target.tree()), reference,
                    (name, types) -> {
                        if (rules.leaksExternal(name) || types.stream().anyMatch(type ->
                            rules.leaksImplementation(type.source().location(), type.symbol().privateDeclaration()))) {
                            report("api-implementation", source, site, "Public signature exposes " + name + " through " + match.symbol().name());
                        }
                    }));
            }
        }
    }

    private void external(Source source, String target, PsiElement site, boolean publicType) {
        String rule = rules.external(source.location(), target);
        if (rule != null) report(rule, source, site, target);
        if (publicType && rules.leaksExternal(target)) {
            report("api-implementation", source, site, "Public signature exposes " + target);
        }
    }

    private void report(String rule, Source from, PsiElement site, String detail) {
        int line = site == null ? 1 : 1 + (int) from.tree().getText().substring(0, site.getTextOffset()).chars().filter(ch -> ch == '\n').count();
        violations.putIfAbsent(List.of(rule, from.path(), detail), new Diagnostic(rule, from.path(), line, detail));
    }

    private void findCycles(Map<String, Set<String>> graph, String rule) {
        var visited = new LinkedHashSet<String>();
        var active = new LinkedHashSet<String>();
        for (var node : graph.keySet()) visitGraph(node, graph, visited, active, rule);
    }

    private void visitGraph(String node, Map<String, Set<String>> graph, Set<String> visited, Set<String> active, String rule) {
        if (active.contains(node)) {
            var cycle = new ArrayList<>(active);
            cycle = new ArrayList<>(cycle.subList(cycle.indexOf(node), cycle.size()));
            cycle.add(node);
            String detail = String.join(" -> ", cycle);
            violations.putIfAbsent(List.of(rule, node, detail), new Diagnostic(rule, node, 0, detail));
            return;
        }
        if (!visited.add(node)) return;
        active.add(node);
        for (var dependency : graph.getOrDefault(node, Set.of())) visitGraph(dependency, graph, visited, active, rule);
        active.remove(node);
    }

    private static String slash(Path path) { return path.toString().replace('\\', '/'); }
}
