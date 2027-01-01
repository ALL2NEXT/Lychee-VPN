package architecture;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Standalone fixtures exercise the checker without Android dependencies or a device. */
public final class ArchitectureCheckTest {
    private static final String ROOT = "main/java/io/github/all2next/vpn/";
    private static final String NS = BoundaryRules.NAMESPACE;

    public static void main(String[] args) throws IOException {
        var policy = new BoundaryRules.Location("modules/node/assembly/ConnectionSnapshotReader.kt");
        var rules = new BoundaryRules();
        if (rules.dependency(new BoundaryRules.Location("modules/connection/data/ConnectionPreferences.kt"), policy, false) != null ||
            !"private-module".equals(rules.dependency(new BoundaryRules.Location("modules/connection/data/Other.kt"), policy, false))) {
            throw new AssertionError("Connection snapshot must be scoped to VPN preferences");
        }
        acceptsPublicDependencies();
        rejectsReverseAndPrivateDependencies();
        rejectsStorageAndNetworkInUi();
        rejectsImpureDomain();
        rejectsLeakedApiTypes();
        enforcesNavigationAssemblyAllowlist();
        findsFileCycleWithoutImports();
        findsModuleCycleWithoutFileCycle();
        enforcesSourceLayout();
        System.out.println("Passed 9 architecture checker fixtures.");
    }

    private static void acceptsPublicDependencies() throws IOException {
        var diagnostics = fixture(Map.of(
            "modules/node/api/Nodes.kt", """
                import kotlinx.coroutines.flow.MutableStateFlow
                import kotlinx.coroutines.flow.StateFlow
                interface Nodes { val idle: StateFlow<Boolean> }
                private class Implementation : Nodes {
                    private val mutable = MutableStateFlow(false)
                    override val idle: StateFlow<Boolean> = mutable
                }
                fun create(): Nodes = Implementation()
                """,
            "modules/home/ui/Screen.kt", """
                import io.github.all2next.vpn.modules.account.data.*
                import io.github.all2next.vpn.modules.node.api.Nodes as Inventory
                class Screen(val nodes: Inventory) {
                    fun shadow(Secret: String) = Secret.length
                    val sample = "io.github.all2next.vpn.modules.account.data.Secret"
                    // io.github.all2next.vpn.modules.account.data.Secret()
                }
                """,
            "modules/account/data/Secret.kt", "\r\nclass Secret\r\n",
            "app/Bridge.java", """
                import static io.github.all2next.vpn.modules.node.api.NodesKt.create;
                class Bridge {
                    io.github.all2next.vpn.modules.node.api.Nodes call() { return create(); }
                }
                """
        ));
        if (!diagnostics.isEmpty()) throw new AssertionError(diagnostics);
    }

    private static void rejectsReverseAndPrivateDependencies() throws IOException {
        var diagnostics = fixture(Map.of(
            "modules/account/api/Account.kt", "class Account",
            "modules/account/data/PrivateStore.kt", """
                class PrivateStore
                fun loadRecord(): PrivateStore = PrivateStore()
                """,
            "modules/home/ui/Screen.kt", """
                import io.github.all2next.vpn.modules.account.data.*
                fun screen() = PrivateStore()
                """,
            "modules/settings/Prefs.java", """
                import static io.github.all2next.vpn.modules.account.data.PrivateStoreKt.loadRecord;
                class Prefs { Object read() { return loadRecord(); } }
                """,
            "core/platform/Worker.kt", """
                import io.github.all2next.vpn.modules.account.api.Account as User
                fun active(): User = User()
                """,
            "shared/model/Shared.kt", "fun invalid() = io.github.all2next.vpn.core.platform.active()",
            "modules/home/application/Flow.kt", "class Flow : io.github.all2next.vpn.app.Entry()",
            "app/Entry.kt", "open class Entry"
        ));
        require(diagnostics, "private-module", "Screen.kt", "PrivateStore.kt");
        require(diagnostics, "private-module", "Prefs.java", "PrivateStore.kt");
        require(diagnostics, "layer-direction", "Worker.kt", "Account.kt");
        require(diagnostics, "layer-direction", "Shared.kt", "Worker.kt");
        require(diagnostics, "layer-direction", "Flow.kt", "Entry.kt");
    }

    private static void rejectsStorageAndNetworkInUi() throws IOException {
        var diagnostics = fixture(Map.of(
            "core/database/NodeDao.kt", "interface NodeDao",
            "modules/node/NodeViewModel.kt", """
                import io.github.all2next.vpn.core.database.NodeDao as Data
                import androidx.datastore.core.*
                class NodeViewModel(val dao: Data, val store: DataStore<Int>)
                """,
            "modules/home/ui/Scope.kt", """
                fun connect() = okhttp3.OkHttpClient()
                fun open() = android.database.sqlite.SQLiteDatabase.openDatabase("", null, 0)
                """,
            "modules/home/ui/JavaScreen.java", """
                import retrofit2.Retrofit;
                class JavaScreen { Retrofit service; }
                """
        ));
        require(diagnostics, "ui-storage", "NodeViewModel.kt", "NodeDao.kt");
        require(diagnostics, "ui-storage", "NodeViewModel.kt", "androidx.datastore.core");
        require(diagnostics, "ui-storage", "Scope.kt", "android.database.sqlite");
        require(diagnostics, "ui-network", "Scope.kt", "okhttp3.OkHttpClient");
        require(diagnostics, "ui-network", "JavaScreen.java", "retrofit2.Retrofit");
    }

    private static void rejectsImpureDomain() throws IOException {
        var diagnostics = fixture(Map.of(
            "modules/node/domain/Rules.kt", """
                import android.app.Activity as Screen
                import androidx.compose.runtime.Composable
                import androidx.room.RoomDatabase
                import io.github.all2next.vpn.modules.node.data.Remote
                @Composable fun rule(screen: Screen, db: RoomDatabase, remote: Remote) = screen
                """,
            "modules/node/data/Remote.kt", "class Remote",
            "modules/connection/domain/JavaPolicy.java", "class JavaPolicy extends java.net.HttpURLConnection {}"
        ));
        for (String dependency : List.of("android.app.Activity", "androidx.compose.runtime.Composable", "androidx.room.RoomDatabase", "Remote.kt")) {
            require(diagnostics, "domain-purity", "Rules.kt", dependency);
        }
        require(diagnostics, "domain-purity", "JavaPolicy.java", "java.net.HttpURLConnection");
    }

    private static void rejectsLeakedApiTypes() throws IOException {
        var diagnostics = fixture(Map.of(
            "modules/node/api/NodeApi.kt", """
                import io.github.all2next.vpn.core.database.Row
                import io.github.all2next.vpn.modules.node.data.Repository
                import kotlinx.coroutines.flow.MutableStateFlow as Mutable
                interface NodeApi<F : Row> { fun results(): List<Row> }
                typealias Exported = Repository
                val inferred = Repository()
                val state = Mutable(false)
                class Forwarded {
                    private val backing = kotlinx.coroutines.flow.MutableSharedFlow<String>()
                    val publicState = backing
                }
                @androidx.room.Entity class InlineRow
                var replaceable = false
                """,
            "core/database/Row.java", "public class Row {}",
            "modules/node/data/Repository.kt", "class Repository",
            "modules/node/api/JavaApi.java", """
                import io.github.all2next.vpn.core.database.Row;
                interface JavaApi { Row read(); }
                """
        ));
        require(diagnostics, "api-implementation", "NodeApi.kt", "database.Row");
        require(diagnostics, "api-implementation", "NodeApi.kt", "data.Repository");
        require(diagnostics, "api-implementation", "NodeApi.kt", "MutableStateFlow");
        require(diagnostics, "api-implementation", "NodeApi.kt", "MutableSharedFlow");
        require(diagnostics, "api-implementation", "NodeApi.kt", "androidx.room.Entity");
        require(diagnostics, "api-implementation", "JavaApi.java", "database.Row");
        require(diagnostics, "api-mutable", "NodeApi.kt", "read-only state");
    }

    private static void enforcesNavigationAssemblyAllowlist() throws IOException {
        var allowed = fixture(Map.of(
            "app/navigation/AppNavigation.kt", """
                import io.github.all2next.vpn.modules.connection.ui.HysteriaBandwidthSettingsContent
                import io.github.all2next.vpn.modules.connection.ui.VpnInboundSettingsContent
                import io.github.all2next.vpn.modules.settings.ui.CoreSettingsScreen
                import io.github.all2next.vpn.modules.settings.ui.NetworkSettingsScreen
                """,
            "modules/connection/ui/HysteriaBandwidthSettingsContent.kt", "class HysteriaBandwidthSettingsContent",
            "modules/connection/ui/VpnInboundSettingsContent.kt", "class VpnInboundSettingsContent",
            "modules/settings/ui/CoreSettingsScreen.kt", "class CoreSettingsScreen",
            "modules/settings/ui/NetworkSettingsScreen.kt", "class NetworkSettingsScreen"
        ));
        if (!allowed.isEmpty()) throw new AssertionError(allowed);

        var rejected = fixture(Map.of(
            "app/navigation/AppNavigation.kt", """
                import io.github.all2next.vpn.modules.connection.ui.UnlistedConnectionScreen
                """,
            "modules/connection/ui/UnlistedConnectionScreen.kt", "class UnlistedConnectionScreen"
        ));
        require(rejected, "private-module", "AppNavigation.kt", "UnlistedConnectionScreen.kt");
    }

    private static void findsFileCycleWithoutImports() throws IOException {
        var diagnostics = fixture(Map.of(
            "modules/node/application/A.kt", "class A(val b: B)",
            "modules/node/application/B.java", "class B { A fromKotlin; }"
        ));
        require(diagnostics, "file-cycle", "A.kt", "B.java");
    }

    private static void findsModuleCycleWithoutFileCycle() throws IOException {
        var diagnostics = fixture(Map.of(
            "modules/node/api/Read.kt", "interface Read",
            "modules/account/api/Session.kt", "interface Session",
            "modules/node/application/NodeFlow.kt", "class NodeFlow(val session: io.github.all2next.vpn.modules.account.api.Session)",
            "modules/account/application/AccountFlow.kt", "class AccountFlow(val read: io.github.all2next.vpn.modules.node.api.Read)"
        ));
        require(diagnostics, "module-cycle", "account", "account -> node -> account");
        if (diagnostics.stream().anyMatch(item -> item.rule().equals("file-cycle"))) throw new AssertionError(diagnostics);
    }

    private static void enforcesSourceLayout() throws IOException {
        var diagnostics = fixture(Map.of(
            "feature/home/Old.kt", "class Old",
            "modules/node/Bad.kt", "package io.github.all2next.vpn.modules.home\nclass Bad",
            "legacy/Old.java", "class Old {}",
            "modules/unknown/More.kt", "class More"
        ));
        require(diagnostics, "legacy-feature", "Old.kt", "modules/<owner>");
        require(diagnostics, "package-path", "Bad.kt", "modules/node/Bad.kt");
        require(diagnostics, "source-owner", "Old.java", "legacy/Old.java");
        require(diagnostics, "source-owner", "More.kt", "modules/unknown/More.kt");
    }

    private static List<ArchitectureCheck.Diagnostic> fixture(Map<String, String> sources) throws IOException {
        Path project = Files.createTempDirectory("android-architecture-test-");
        try {
            for (var source : sources.entrySet()) {
                String logicalPath = source.getKey();
                Path file = project.resolve(ROOT + logicalPath);
                Files.createDirectories(file.getParent());
                String namespace = NS + "." + logicalPath.substring(0, logicalPath.lastIndexOf('/')).replace('/', '.');
                String declaration = "package " + namespace + (logicalPath.endsWith(".java") ? ";\n" : "\n");
                Files.writeString(file, source.getValue().startsWith("package ") ? source.getValue() : declaration + source.getValue());
            }
            return ArchitectureCheck.check(project).diagnostics();
        } finally {
            try (var files = Files.walk(project)) {
                for (var path : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void require(List<ArchitectureCheck.Diagnostic> diagnostics, String rule, String file, String detail) {
        if (diagnostics.stream().noneMatch(item -> item.rule().equals(rule) && item.file().endsWith(file) && item.detail().contains(detail))) {
            throw new AssertionError("Expected " + rule + " in " + file + " for " + detail + ", found " + diagnostics);
        }
    }
}
