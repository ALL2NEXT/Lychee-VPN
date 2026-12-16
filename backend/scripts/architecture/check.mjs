import { existsSync, readFileSync, readdirSync, statSync } from "node:fs";
import { isBuiltin } from "node:module";
import { dirname, relative, resolve } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";
import ts from "typescript";

const backend = fileURLToPath(new URL("../../", import.meta.url));
const serverLayers = {
  entry: ["entry", "app", "infrastructure", "shared"],
  app: ["app", "middleware", "modules", "infrastructure", "shared"],
  middleware: ["middleware", "modules", "infrastructure", "shared"],
  modules: ["modules", "infrastructure", "shared"],
  infrastructure: ["infrastructure", "shared"],
  shared: ["shared"],
};
const browserLayers = {
  app: ["app", "layout", "modules", "core", "shared"],
  layout: ["layout", "core", "shared"],
  modules: ["modules", "core", "shared"],
  core: ["core", "shared"],
  shared: ["shared"],
};
const storageLayer = /^(server\/infrastructure\/storage\/|server\/entry\/[^/]+\/storage\.)/;
const repositoryFile = /(?:\/repository\/|\.repository\.ts$|\.rows\.ts$)/;
const routeFile = /(?:\/routes\/|\.routes\.ts$|\/routes\.ts$)/;
const domainFile = /(?:\/(?:domain|format)\/|\.domain\.ts$|\/policy\.ts$)/;
const applicationFile = /(?:\/application\/|\.service\.ts$)/;
const runtimeBinding = /^(?:USERS_DB|SUBSCRIPTIONS_DB|ACTIVITY_DB|CONFIG)$/;
const platformType = /^(?:D1Database|D1PreparedStatement|KVNamespace|CloudflareBindings|ExecutionContext)$/;
const nativeStorageType = /^(?:D1Database(?:Session)?|D1PreparedStatement|D1Result|DatabaseSync|StatementSync|SQLInputValue)$/;
const httpType = /^(?:Request|RequestInit|Response|ResponseInit|Headers)$/;

function sourceFiles(root) {
  const directories = ["server", "admin-ui", "contracts"].filter((dir) => existsSync(resolve(root, dir)));
  return ["serverless.js", ...directories.flatMap((dir) =>
    readdirSync(resolve(root, dir), { recursive: true })
      .filter((file) => /\.(?:[cm]?[jt]s|[jt]sx)$/.test(file))
      .map((file) => resolve(root, dir, file)),
  )].map((file) => resolve(root, file)).filter((file) => existsSync(file));
}

function sourcePath(root, file) {
  return relative(root, file).replaceAll("\\", "/");
}

function modulePath(path) {
  return path.match(/^(?:server|admin-ui)\/modules\/[^/]+(?=\/)/)?.[0];
}

function dependencyRule(from, to, typeOnly) {
  const [surface, layer, part] = from.split("/");
  const [targetSurface, targetLayer, targetPart] = to.split("/");
  if (from === "serverless.js") return to === "server/entry/worker/index.ts" ? null : "worker-entry";
  if (targetSurface === "contracts") return null;
  if (from === "server/app/admin-ui.ts" && to === "admin-ui/app/render.ts") return null;
  if (from === "admin-ui/app/render.ts" && to === ".wrangler/admin-ui.bundle.client.js") return null;
  if (surface !== targetSurface) return "application-boundary";
  const layers = surface === "server" ? serverLayers : browserLayers;
  if (!layers[layer]?.includes(targetLayer)) return "layer-direction";
  if (layer === "entry" && targetLayer === "entry" && part !== targetPart) return "platform-boundary";

  const targetModule = modulePath(to);
  if (targetModule && targetModule !== modulePath(from)) {
    const publicFile = to.slice(targetModule.length + 1);
    if (surface === "server") {
      if (!["index.ts", "policy.ts"].includes(publicFile) && !(layer === "app" && publicFile === "routes.ts")) {
        return "private-module";
      }
    } else if (publicFile !== "index.client.js" && !(layer === "app" && /\.(html|css)$/.test(to))) {
      return "private-module";
    }
  }
  if (surface === "server" && routeFile.test(from) && (storageLayer.test(to) || repositoryFile.test(to))) {
    return "route-storage";
  }
  if (surface === "server" && repositoryFile.test(from) && (applicationFile.test(to) || routeFile.test(to))) {
    return "repository-direction";
  }
  if (surface === "server" && domainFile.test(from) && (
    targetLayer === "infrastructure" || repositoryFile.test(to) || applicationFile.test(to) || routeFile.test(to) ||
    (targetModule && targetModule !== modulePath(from) && !typeOnly && to !== `${targetModule}/policy.ts`)
  )) return "domain-purity";
  if (surface === "server" && applicationFile.test(from) && (
    to.startsWith("server/infrastructure/http/") || routeFile.test(to)
  )) return "application-http";
  return null;
}

function moduleReferences(node) {
  if (ts.isImportDeclaration(node) || ts.isExportDeclaration(node)) {
    const typeOnly = ts.isExportDeclaration(node) ? node.isTypeOnly : Boolean(node.importClause?.isTypeOnly);
    return node.moduleSpecifier ? [{ expression: node.moduleSpecifier, typeOnly }] : [];
  }
  if (ts.isImportEqualsDeclaration(node) && ts.isExternalModuleReference(node.moduleReference)) {
    return [{ expression: node.moduleReference.expression, typeOnly: node.isTypeOnly }];
  }
  if (ts.isImportTypeNode(node) && ts.isLiteralTypeNode(node.argument)) {
    return [{ expression: node.argument.literal, typeOnly: true }];
  }
  if (ts.isCallExpression(node) && (node.expression.kind === ts.SyntaxKind.ImportKeyword ||
      ts.isIdentifier(node.expression) && node.expression.text === "require")) {
    return [{ expression: node.arguments[0], typeOnly: false }];
  }
  return [];
}

function propertyName(expression) {
  if (ts.isPropertyAccessExpression(expression)) return expression.name.text;
  if (ts.isElementAccessExpression(expression) && ts.isStringLiteralLike(expression.argumentExpression)) {
    return expression.argumentExpression.text;
  }
  return "";
}

function findCycles(graph, rule, report) {
  const visited = new Set();
  const active = new Set();
  const path = [];
  function visit(file) {
    if (active.has(file)) {
      const cycle = [...path.slice(path.indexOf(file)), file];
      report(rule, cycle[0], cycle.join(" -> "));
      return;
    }
    if (visited.has(file)) return;
    visited.add(file);
    active.add(file);
    path.push(file);
    for (const dependency of graph.get(file) ?? []) visit(dependency);
    path.pop();
    active.delete(file);
  }
  for (const file of [...graph.keys()].sort()) visit(file);
}

export function checkArchitecture(root = backend) {
  const configFile = resolve(root, "tsconfig.json");
  const config = ts.readConfigFile(configFile, ts.sys.readFile);
  const options = ts.parseJsonConfigFileContent(config.config ?? {}, ts.sys, root).options;
  const violations = new Map();
  const files = new Map();
  const modules = new Map();
  function report(rule, from, detail) {
    violations.set(`${rule}: ${from}: ${detail}`, { rule, from, detail });
  }

  for (const file of sourceFiles(root).sort()) {
    const from = sourcePath(root, file);
    const source = ts.createSourceFile(file, readFileSync(file, "utf8"), ts.ScriptTarget.Latest, true);
    const dependencies = new Set();
    const owner = modulePath(from);
    files.set(from, dependencies);
    if (owner && !modules.has(owner)) modules.set(owner, new Set());
    if (from.startsWith("admin-ui/") && from.endsWith(".client.js") && !ts.isExternalModule(source)) {
      report("browser-module", from, "ES module declarations required");
    }

    function addReference(specifier, typeOnly, node) {
      const physicalPath = resolve(dirname(file), specifier);
      const target = specifier.startsWith(".") && existsSync(physicalPath) && statSync(physicalPath).isFile()
        ? physicalPath
        : ts.resolveModuleName(specifier, file, options, ts.sys).resolvedModule?.resolvedFileName;
      const path = target ? sourcePath(root, target) : sourcePath(root, physicalPath);
      if (!target && path === ".wrangler/admin-ui.bundle.client.js" && from === "admin-ui/app/render.ts") return;
      const platformModule = isBuiltin(specifier) || /^(?:cloudflare:|@cloudflare\/)/.test(specifier);
      if (from.startsWith("server/modules/") && /^(?:node:sqlite|sqlite)$/.test(specifier)) {
        report("platform-boundary", from, specifier);
      }
      if (platformModule && (domainFile.test(from) || from.startsWith("contracts/") ||
        from.startsWith("admin-ui/") || from.startsWith("server/shared/"))) {
        report("platform-boundary", from, specifier);
      }
      if (path.startsWith("node_modules/") || platformModule) {
        return;
      }
      if (!target) {
        report("unresolved-import", from, specifier);
        return;
      }
      const rule = dependencyRule(from, path, typeOnly);
      if (rule) report(rule, from, path);
      const publicFile = owner && from.slice(owner.length + 1);
      if (["index.ts", "routes.ts", "policy.ts", "index.client.js"].includes(publicFile) && node && ts.isExportDeclaration(node)) {
        if (!node.exportClause) report("public-wildcard", from, path);
        if (repositoryFile.test(path) && (typeOnly || node.exportClause && ts.isNamedExports(node.exportClause) &&
          node.exportClause.elements.some((element) => element.isTypeOnly))) report("public-storage-type", from, path);
      }
      dependencies.add(path);
      const targetOwner = modulePath(path);
      if (owner && targetOwner && targetOwner !== owner) modules.get(owner).add(targetOwner);
    }

    function visit(node) {
      for (const { expression, typeOnly } of moduleReferences(node)) {
        if (expression && ts.isStringLiteralLike(expression)) addReference(expression.text, typeOnly, node);
        else report("computed-import", from, node.getText(source));
      }
      if (owner && from.startsWith("server/") && routeFile.test(from)) {
        if (ts.isCallExpression(node)) {
          const name = propertyName(node.expression);
          if (name === "prepare" || name === "batch" || (name === "exec" &&
              !ts.isRegularExpressionLiteral(node.expression.expression))) report("route-sql", from, name);
        }
        if (runtimeBinding.test(propertyName(node))) report("route-storage", from, propertyName(node));
        if (ts.isBindingElement(node)) {
          const name = (node.propertyName ?? node.name).getText(source).replace(/^["']|["']$/g, "");
          if (runtimeBinding.test(name)) report("route-storage", from, name);
        }
      }
      if (ts.isIdentifier(node) && from.startsWith("server/") &&
          /^(?:CONFIG|KVNamespace|ConfigStore|CloudflareConfigStore|SqliteConfigStore)$/.test(node.text)) {
        report("legacy-storage", from, node.text);
      }
      if (ts.isIdentifier(node) && from.startsWith("server/modules/") && nativeStorageType.test(node.text)) {
        report("platform-boundary", from, node.text);
      }
      if (ts.isIdentifier(node) && (domainFile.test(from) || from.startsWith("contracts/")) &&
          (httpType.test(node.text) || platformType.test(node.text))) {
        report("domain-purity", from, node.text);
      }
      if (ts.isIdentifier(node) && applicationFile.test(from) && httpType.test(node.text)) {
        report("application-http", from, node.text);
      }
      ts.forEachChild(node, visit);
    }
    for (const reference of source.referencedFiles) addReference(reference.fileName, true);
    visit(source);
  }
  findCycles(files, "file-cycle", report);
  findCycles(modules, "module-cycle", report);
  return [...violations.values()];
}

if (process.argv[1] && import.meta.url === pathToFileURL(resolve(process.argv[1])).href) {
  const violations = checkArchitecture();
  if (violations.length) {
    for (const { rule, from, detail } of violations) console.error(`${rule}: ${from}: ${detail}`);
    console.error(`${violations.length} architecture violations`);
    process.exitCode = 1;
  } else {
    console.info("Architecture checks passed");
  }
}
