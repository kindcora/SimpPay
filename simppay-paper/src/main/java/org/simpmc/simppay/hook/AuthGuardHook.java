package org.simpmc.simppay.hook;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.SecurityConfig;
import org.simpmc.simppay.util.MessageUtil;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Zero-dependency reflection hook for cracked-server authentication plugins:
 * AuthMeReloaded, nLogin, and OpeNLogin.
 * <p>
 * When an authentication plugin is installed on the backend server and {@code security-config.yml}
 * has {@code require-auth-plugin-login: true}, players who have not yet completed {@code /login}
 * are blocked from SimpPay commands/GUIs and have their reward commands safely queued until login.
 */
public final class AuthGuardHook {
    public enum AuthProvider {
        NONE,
        AUTHME,
        NLOGIN,
        OPENLOGIN
    }

    private static volatile Predicate<Player> testAuthOverride;
    private static volatile AuthProvider detectedProvider = AuthProvider.NONE;
    private static volatile boolean initialized = false;

    private AuthGuardHook() {
    }

    /**
     * Test hook for deterministic unit tests without requiring AuthMe/nLogin JARs at runtime.
     */
    public static void setTestAuthOverride(Predicate<Player> override) {
        testAuthOverride = override;
    }

    public static AuthProvider getDetectedProvider() {
        return detectedProvider;
    }

    /**
     * Detects installed auth plugins and registers dynamic login listeners (via reflection)
     * so queued offline/pre-login rewards can be delivered immediately after authentication completes.
     */
    public static void init(SPPlugin plugin, Consumer<Player> onAuthenticatedCallback) {
        detectedProvider = AuthProvider.NONE;
        initialized = true;
        if (plugin == null || plugin.getServer() == null) {
            return;
        }
        PluginManager pm = plugin.getServer().getPluginManager();
        if (isPluginActive(pm, "AuthMe")) {
            detectedProvider = AuthProvider.AUTHME;
            plugin.getLogger().info("[SimpPay-Security] Detected AuthMeReloaded — AuthGuard protection active.");
            registerDynamicLoginEvent(plugin, "fr.xephi.authme.events.LoginEvent", onAuthenticatedCallback);
        } else if (isPluginActive(pm, "nLogin")) {
            detectedProvider = AuthProvider.NLOGIN;
            plugin.getLogger().info("[SimpPay-Security] Detected nLogin — AuthGuard protection active.");
            registerDynamicLoginEvent(plugin, "com.nickuc.login.api.event.bukkit.auth.LoginEvent", onAuthenticatedCallback);
            registerDynamicLoginEvent(plugin, "com.nickuc.login.api.event.bukkit.auth.RegisterEvent", onAuthenticatedCallback);
        } else if (isPluginActive(pm, "OpeNLogin")) {
            detectedProvider = AuthProvider.OPENLOGIN;
            plugin.getLogger().info("[SimpPay-Security] Detected OpeNLogin — AuthGuard protection active.");
            registerDynamicLoginEvent(plugin, "com.nickuc.openlogin.bukkit.api.events.AsyncLoginEvent", onAuthenticatedCallback);
            registerDynamicLoginEvent(plugin, "com.nickuc.openlogin.bukkit.api.events.AsyncRegisterEvent", onAuthenticatedCallback);
        } else {
            plugin.getLogger().info("[SimpPay-Security] No backend auth plugin (AuthMe/nLogin/OpeNLogin) detected on this server.");
        }
    }

    public static void reset() {
        detectedProvider = AuthProvider.NONE;
        initialized = false;
        testAuthOverride = null;
    }

    /**
     * Checks whether the given online player is authenticated.
     * Returns {@code true} if no backend auth plugin is installed (e.g. proxy-side auth or online-mode),
     * or if {@code require-auth-plugin-login} is disabled.
     * Fails closed ({@code false}) if an auth plugin IS active and reports unauthenticated or errors out.
     */
    public static boolean isAuthenticated(Player player) {
        if (player == null) {
            return false;
        }
        Predicate<Player> override = testAuthOverride;
        if (override != null) {
            return override.test(player);
        }
        SecurityConfig cfg = getSecurityConfig();
        if (cfg != null && !cfg.requireAuthPluginLogin) {
            return true;
        }
        if (!initialized) {
            detectLazily();
        }
        return switch (detectedProvider) {
            case NONE -> true;
            case AUTHME -> checkAuthMe(player);
            case NLOGIN -> checkNLogin(player);
            case OPENLOGIN -> checkOpenLogin(player);
        };
    }

    /**
     * Guard helper for player commands, GUIs, dialogs, and forms.
     * Sends the configured warning message and returns {@code false} if the player has not logged in yet.
     */
    public static boolean ensureAuthenticated(Player player) {
        if (player == null) {
            return false;
        }
        if (isAuthenticated(player)) {
            return true;
        }
        SecurityConfig cfg = getSecurityConfig();
        String msg = (cfg != null && cfg.unauthenticatedMessage != null && !cfg.unauthenticatedMessage.isBlank())
                ? cfg.unauthenticatedMessage
                : "<color:#ff5555>Vui lòng đăng nhập tài khoản (AuthMe/nLogin) trước khi thực hiện giao dịch!";
        MessageUtil.sendMessage(player, msg);
        return false;
    }

    private static void detectLazily() {
        try {
            if (Bukkit.getServer() == null) {
                return;
            }
            PluginManager pm = Bukkit.getPluginManager();
            if (isPluginActive(pm, "AuthMe")) {
                detectedProvider = AuthProvider.AUTHME;
            } else if (isPluginActive(pm, "nLogin")) {
                detectedProvider = AuthProvider.NLOGIN;
            } else if (isPluginActive(pm, "OpeNLogin")) {
                detectedProvider = AuthProvider.OPENLOGIN;
            }
            initialized = true;
        } catch (Throwable ignored) {
        }
    }

    private static boolean isPluginActive(PluginManager pm, String name) {
        if (pm == null) {
            return false;
        }
        Plugin p = pm.getPlugin(name);
        return p != null && p.isEnabled();
    }

    private static boolean checkAuthMe(Player player) {
        try {
            Class<?> apiClass = Class.forName("fr.xephi.authme.api.v3.AuthMeApi");
            Object api = apiClass.getMethod("getInstance").invoke(null);
            if (api == null) {
                return false;
            }
            Object result = apiClass.getMethod("isAuthenticated", Player.class).invoke(api, player);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            logCheckFailure("AuthMe", t);
            return false; // Fail-closed when AuthMe is installed
        }
    }

    private static boolean checkNLogin(Player player) {
        try {
            Class<?> apiClass = Class.forName("com.nickuc.login.api.nLoginAPI");
            Object api = apiClass.getMethod("getApi").invoke(null);
            if (api == null) {
                return false;
            }
            Boolean result = invokeIsAuthenticatedFlexible(apiClass, api, player);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            logCheckFailure("nLogin", t);
            return false; // Fail-closed when nLogin is installed
        }
    }

    private static boolean checkOpenLogin(Player player) {
        try {
            Class<?> pluginClass = Class.forName("com.nickuc.openlogin.bukkit.OpeNLoginBukkit");
            Object api = pluginClass.getMethod("getApi").invoke(null);
            if (api == null) {
                return false;
            }
            Boolean result = invokeIsAuthenticatedFlexible(api.getClass(), api, player);
            return Boolean.TRUE.equals(result);
        } catch (Throwable t) {
            logCheckFailure("OpeNLogin", t);
            return false; // Fail-closed when OpeNLogin is installed
        }
    }

    private static Boolean invokeIsAuthenticatedFlexible(Class<?> apiClass, Object api, Player player) throws Exception {
        for (String methodName : new String[]{"isAuthenticated", "isLogged"}) {
            try {
                Method m = apiClass.getMethod(methodName, Player.class);
                return (Boolean) m.invoke(api, player);
            } catch (NoSuchMethodException ignored) {
            }
            try {
                Method m = apiClass.getMethod(methodName, UUID.class);
                return (Boolean) m.invoke(api, player.getUniqueId());
            } catch (NoSuchMethodException ignored) {
            }
            try {
                Method m = apiClass.getMethod(methodName, String.class);
                return (Boolean) m.invoke(api, player.getName());
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException("No compatible isAuthenticated method on " + apiClass.getName());
    }

    @SuppressWarnings("unchecked")
    private static void registerDynamicLoginEvent(SPPlugin plugin, String eventClassName, Consumer<Player> callback) {
        if (callback == null) {
            return;
        }
        try {
            Class<?> raw = Class.forName(eventClassName);
            if (!Event.class.isAssignableFrom(raw)) {
                return;
            }
            Class<? extends Event> eventClass = (Class<? extends Event>) raw;
            Listener marker = new Listener() {
            };
            EventExecutor executor = (listener, event) -> {
                if (!eventClass.isInstance(event)) {
                    return;
                }
                try {
                    Method getPlayer = event.getClass().getMethod("getPlayer");
                    Object p = getPlayer.invoke(event);
                    if (p instanceof Player player) {
                        callback.accept(player);
                    }
                } catch (Throwable t) {
                    plugin.getLogger().warning("[SimpPay-Security] Error handling " + eventClassName + ": " + t.getMessage());
                }
            };
            plugin.getServer().getPluginManager().registerEvent(
                    eventClass, marker, EventPriority.MONITOR, executor, plugin, true);
            plugin.getLogger().info("[SimpPay-Security] Hooked login event: " + eventClassName);
        } catch (ClassNotFoundException ignored) {
            // Event class absent in this version of the auth plugin; safe to skip
        } catch (Throwable t) {
            plugin.getLogger().warning("[SimpPay-Security] Could not register login hook " + eventClassName + ": " + t.getMessage());
        }
    }

    private static void logCheckFailure(String providerName, Throwable t) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().warning("[SimpPay-Security] Failed to query " + providerName
                    + " authentication state (failing closed for safety): " + t.getMessage());
        }
    }

    private static SecurityConfig getSecurityConfig() {
        return ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(SecurityConfig.class)
                : null;
    }
}
