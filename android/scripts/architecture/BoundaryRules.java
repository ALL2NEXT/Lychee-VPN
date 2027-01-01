package architecture;

import java.util.List;
import java.util.Map;
import java.util.Set;

final class BoundaryRules {
    static final String NAMESPACE = "io.github.all2next.vpn";
    static final Set<String> LAYERS = Set.of("app", "modules", "core", "shared");
    static final Set<String> MODULES = Set.of("account", "connection", "home", "node", "notification",
        "routing", "security", "settings", "subscription");

    record Location(String path) {
        List<String> parts() { return List.of(path.split("/")); }
        String layer() { return parts().get(0); }
        String module() { return layer().equals("modules") && parts().size() > 2 ? parts().get(1) : null; }
        boolean inside(String segment) { return parts().contains(segment); }
        boolean api() { return module() != null && parts().size() > 3 && parts().get(2).equals("api"); }
        boolean ui() {
            return inside("ui") || path.startsWith("app/navigation/") ||
                (path.endsWith("ViewModel.kt") || path.endsWith("ViewModel.java")) && !path.startsWith("app/composition/");
        }
        boolean domain() { return module() != null && inside("domain"); }
    }

    // Only the application's constructor wiring, concrete navigation entries, and the atomic VPN snapshot may cross here.
    private static final Map<String, Set<String>> ASSEMBLY = Map.of(
        "app/composition/ClientViewModel.kt", Set.of(
            "account/application/AccountSessionCoordinator.kt", "account/data/AccountManager.kt",
            "connection/application/ConnectionController.kt", "connection/application/ConnectionSession.kt",
            "home/application/HomeDisplaySettings.kt", "home/ui/HomeViewModel.kt",
            "node/application/NodeCatalog.kt", "node/data/NodeSelectionPreferences.kt", "node/data/NodeTestPreferences.kt",
            "node/data/NodeRepository.kt", "node/location/NodeLocationSettings.kt", "node/testing/NodeTesting.kt",
            "node/testing/data/NodeTestResultsStore.kt",
            "notification/application/NotificationCenter.kt", "routing/application/RoutingSettingsController.kt",
            "routing/inbound/ui/PerAppInboundViewModel.kt", "settings/application/AppSettings.kt",
            "subscription/application/PersonalSources.kt", "subscription/application/SubscriptionRefresh.kt",
            "subscription/data/SubscriptionPreferences.kt", "subscription/data/PersonalSourceStore.kt",
            "subscription/importer/SubscriptionImportService.kt"
        ),
        "app/navigation/AppNavigation.kt", Set.of(
            "account/ui/StartupAccountScreen.kt",
            "connection/ui/HysteriaBandwidthSettingsContent.kt", "connection/ui/LanSharingScreen.kt",
            "connection/ui/VpnInboundSettingsContent.kt",
            "home/ui/HomeViewModel.kt", "home/ui/HomeNavigation.kt", "home/ui/MainScreen.kt",
            "node/testing/ui/SpeedTestSettingsScreen.kt",
            // Dedicated preference destinations are wired here; data access stays behind NodeTests.
            "node/testing/ui/PreferredConnectionSettingsScreen.kt",
            "routing/assets/ui/RoutingAssetsScreen.kt", "routing/assets/ui/RoutingAssetsViewModel.kt",
            "routing/inbound/ui/PerAppInboundScreen.kt", "routing/inbound/ui/PerAppInboundViewModel.kt",
            "routing/ui/CoreRoutingScreen.kt", "routing/ui/RoutingConnectionSettings.kt", "routing/ui/SplitRoutingSettingsScreen.kt",
            "settings/ui/CoreSettingsScreen.kt", "settings/ui/NetworkSettingsScreen.kt",
            "settings/ui/RoutingConnectionSettings.kt", "settings/ui/SkinSettingsScreen.kt",
            "subscription/importer/ui/QrScannerScreen.kt", "subscription/ui/grouping/NodeGroupingDestination.kt",
            "subscription/ui/grouping/NodeGroupingScreenState.kt"
        ),
        "app/navigation/settings/AccountSettingsScreen.kt", Set.of(
            "account/ui/AccountSettingsContent.kt", "notification/ui/NotificationCenterContent.kt",
            "settings/ui/AboutSettingsContent.kt", "settings/update/AppUpdateChecker.kt", "settings/update/AppUpdateModels.kt"
        ),
        // Decode routing and group connection preferences from the exact same VPN startup snapshot.
        "modules/connection/data/ConnectionPreferences.kt", Set.of(
            "routing/assembly/RoutingSnapshotReader.kt", "node/assembly/ConnectionSnapshotReader.kt")
    );

    private static final Map<String, Set<String>> DIRECTIONS = Map.of(
        "app", LAYERS, "modules", Set.of("modules", "core", "shared"),
        "core", Set.of("core", "shared"), "shared", Set.of("shared")
    );

    String dependency(Location from, Location to, boolean privateDeclaration) {
        if (!DIRECTIONS.getOrDefault(from.layer(), Set.of()).contains(to.layer())) return "layer-direction";
        if (to.module() != null && !to.module().equals(from.module()) &&
            (privateDeclaration || !to.api() && !allowedAssembly(from, to))) return "private-module";
        if (from.ui()) {
            if (to.layer().equals("core") && (to.inside("database") || to.inside("datastore"))) return "ui-storage";
            if (to.layer().equals("core") && to.parts().get(1).equals("network") || to.inside("remote")) return "ui-network";
        }
        if (from.domain() && (to.layer().equals("core") || to.ui() || to.inside("data") || to.inside("application") ||
            to.inside("assembly"))) return "domain-purity";
        if (from.module() != null && !from.inside("data") && to.layer().equals("core") &&
            (to.inside("database") || to.inside("datastore"))) return "module-storage";
        if (from.module() != null && from.module().equals(to.module()) &&
            (from.inside("application") && to.ui() || from.inside("data") && (to.ui() || to.inside("application")))) {
            return "module-layer-direction";
        }
        return null;
    }

    private boolean allowedAssembly(Location from, Location to) {
        return ASSEMBLY.getOrDefault(from.path(), Set.of()).contains(to.path().substring("modules/".length()));
    }

    String external(Location from, String target) {
        if (from.ui() && isStorage(target)) return "ui-storage";
        if (from.ui() && isNetwork(target)) return "ui-network";
        if (from.domain() && (within(target, "android", "androidx", "java.io", "java.net", "java.nio.file",
            "kotlinx.coroutines.android") || isStorage(target) || isNetwork(target))) return "domain-purity";
        return null;
    }

    boolean leaksImplementation(Location destination, boolean privateDeclaration) {
        return privateDeclaration || destination.layer().equals("core") &&
            (destination.inside("database") || destination.inside("datastore") || destination.inside("network")) ||
            destination.layer().equals("modules") && !destination.api() &&
                (destination.inside("data") || destination.inside("application") || destination.inside("assembly"));
    }

    boolean leaksExternal(String target) {
        return isStorage(target) || isNetwork(target) ||
            within(target, "kotlinx.coroutines.flow.MutableStateFlow", "kotlinx.coroutines.flow.MutableSharedFlow");
    }

    private boolean isStorage(String target) {
        return within(target, "androidx.room", "androidx.sqlite", "android.database", "androidx.datastore", "net.zetetic", "net.sqlcipher");
    }

    private boolean isNetwork(String target) {
        return within(target, "okhttp3", "retrofit2", "org.chromium.net", "java.net.HttpURLConnection", "javax.net.ssl.HttpsURLConnection");
    }

    private boolean within(String target, String... prefixes) {
        for (String prefix : prefixes) {
            if (target.equals(prefix) || target.startsWith(prefix + ".")) return true;
        }
        return false;
    }
}
