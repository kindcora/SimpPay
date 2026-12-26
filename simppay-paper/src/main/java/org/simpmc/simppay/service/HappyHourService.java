package org.simpmc.simppay.service;

import com.tcoded.folialib.wrapper.task.WrappedTask;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.HappyHourConfig;
import org.simpmc.simppay.util.MessageUtil;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Evaluates scheduled Happy Hour promo windows, broadcasts start/end events,
 * and manages an Adventure BossBar countdown for online players.
 */
public class HappyHourService implements Listener {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("H:mm");

    public record ActiveHappyHour(
            String name,
            double bonusRate,
            long remainingSeconds,
            long totalSeconds
    ) {
        public float progressRatio() {
            if (totalSeconds <= 0L) {
                return 1.0f;
            }
            float ratio = (float) remainingSeconds / (float) totalSeconds;
            return Math.max(0.0f, Math.min(1.0f, ratio));
        }

        public String formattedPercent() {
            return BigDecimal.valueOf(bonusRate * 100.0).stripTrailingZeros().toPlainString();
        }

        public String formattedRemaining() {
            return formatDuration(remainingSeconds);
        }
    }

    private final Supplier<HappyHourConfig> configSupplier;
    private final Object barLock = new Object();
    private final Set<UUID> barViewers = ConcurrentHashMap.newKeySet();
    private volatile BossBar activeBossBar;
    private volatile ActiveHappyHour currentActive;
    private WrappedTask tickerTask;

    public HappyHourService() {
        this(() -> ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(HappyHourConfig.class)
                : null);
    }

    public HappyHourService(Supplier<HappyHourConfig> configSupplier) {
        this.configSupplier = configSupplier;
    }

    public void start(SPPlugin plugin) {
        if (plugin == null) {
            return;
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        tick(ZonedDateTime.now());
        tickerTask = plugin.getFoliaLib().getScheduler().runTimerAsync(
                () -> {
                    HappyHourConfig cfg = configSupplier.get();
                    if ((cfg == null || !cfg.enabled) && currentActive == null && activeBossBar == null) {
                        return;
                    }
                    tick(ZonedDateTime.now());
                },
                20L * 5L,
                20L * 5L
        );
    }

    public void reload() {
        tick(ZonedDateTime.now());
    }

    public void shutdown() {
        if (tickerTask != null) {
            tickerTask.cancel();
            tickerTask = null;
        }
        clearBossBar();
        currentActive = null;
    }

    public Optional<ActiveHappyHour> getCurrentActive() {
        return Optional.ofNullable(currentActive);
    }

    public double getActiveBonusRate() {
        HappyHourConfig cfg = configSupplier.get();
        if (cfg == null || !cfg.enabled) {
            return 0.0;
        }
        if (tickerTask != null) {
            // Hot path (PlaceholderAPI / GUI): O(1) volatile read maintained by 5s background ticker
            ActiveHappyHour cached = currentActive;
            return cached != null ? cached.bonusRate() : 0.0;
        }
        ActiveHappyHour active = evaluateNow(cfg, ZonedDateTime.now(cfg.resolveZoneId())).orElse(null);
        return active != null ? active.bonusRate() : 0.0;
    }

    public boolean isStackWithManualPromo() {
        HappyHourConfig cfg = configSupplier.get();
        return cfg != null && cfg.stackWithManualPromo;
    }

    /**
     * Pure deterministic evaluator for scheduled Happy Hour windows (supports midnight-spanning windows).
     * When multiple schedules overlap, selects the one with the highest bonus rate.
     */
    public static Optional<ActiveHappyHour> evaluateNow(HappyHourConfig config, ZonedDateTime now) {
        if (config == null || !config.enabled || config.schedules == null || config.schedules.isEmpty() || now == null) {
            return Optional.empty();
        }
        ZonedDateTime localNow = now.withZoneSameInstant(config.resolveZoneId());
        LocalDate today = localNow.toLocalDate();
        LocalDate yesterday = today.minusDays(1);

        ActiveHappyHour best = null;
        for (HappyHourConfig.HappyHourWindow w : config.schedules) {
            if (w == null || !Double.isFinite(w.getBonusRate()) || w.getBonusRate() <= 0.0) {
                continue;
            }
            LocalTime start = parseTime(w.getStartTime());
            LocalTime end = parseTime(w.getEndTime());
            if (start == null || end == null || start.equals(end)) {
                continue;
            }

            ActiveHappyHour candidate = null;
            if (start.isBefore(end)) {
                // Same-day window: [today start, today end)
                if (matchesDay(w.getDays(), today.getDayOfWeek())) {
                    ZonedDateTime startDt = ZonedDateTime.of(today, start, localNow.getZone());
                    ZonedDateTime endDt = ZonedDateTime.of(today, end, localNow.getZone());
                    if (!localNow.isBefore(startDt) && localNow.isBefore(endDt)) {
                        long total = Duration.between(startDt, endDt).getSeconds();
                        long rem = Duration.between(localNow, endDt).getSeconds();
                        candidate = new ActiveHappyHour(safeName(w.getName()), w.getBonusRate(), rem, total);
                    }
                }
            } else {
                // Overnight window: e.g. 22:00 -> 02:00
                // Case 1: Started today at startTime, ends tomorrow at endTime
                if (matchesDay(w.getDays(), today.getDayOfWeek())) {
                    ZonedDateTime startDt = ZonedDateTime.of(today, start, localNow.getZone());
                    ZonedDateTime endDt = ZonedDateTime.of(today.plusDays(1), end, localNow.getZone());
                    if (!localNow.isBefore(startDt) && localNow.isBefore(endDt)) {
                        long total = Duration.between(startDt, endDt).getSeconds();
                        long rem = Duration.between(localNow, endDt).getSeconds();
                        candidate = new ActiveHappyHour(safeName(w.getName()), w.getBonusRate(), rem, total);
                    }
                }
                // Case 2: Started yesterday at startTime, ends today at endTime
                if (candidate == null && matchesDay(w.getDays(), yesterday.getDayOfWeek())) {
                    ZonedDateTime startDt = ZonedDateTime.of(yesterday, start, localNow.getZone());
                    ZonedDateTime endDt = ZonedDateTime.of(today, end, localNow.getZone());
                    if (!localNow.isBefore(startDt) && localNow.isBefore(endDt)) {
                        long total = Duration.between(startDt, endDt).getSeconds();
                        long rem = Duration.between(localNow, endDt).getSeconds();
                        candidate = new ActiveHappyHour(safeName(w.getName()), w.getBonusRate(), rem, total);
                    }
                }
            }

            if (candidate != null && (best == null || candidate.bonusRate() > best.bonusRate())) {
                best = candidate;
            }
        }
        return Optional.ofNullable(best);
    }

    void tick(ZonedDateTime now) {
        HappyHourConfig cfg = configSupplier.get();
        ActiveHappyHour previous = currentActive;
        ActiveHappyHour next = (cfg != null && cfg.enabled) ? evaluateNow(cfg, now).orElse(null) : null;
        currentActive = next;

        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null) {
            return;
        }

        if (next == null) {
            if (previous != null) {
                clearBossBar();
                if (cfg != null && cfg.broadcastAnnouncements && cfg.endMessage != null && !cfg.endMessage.isBlank()) {
                    String msg = cfg.endMessage.replace("{name}", previous.name());
                    broadcast(msg);
                }
            }
            return;
        }

        boolean newlyStarted = previous == null || !previous.name().equals(next.name());
        if (newlyStarted && cfg.broadcastAnnouncements && cfg.startMessage != null && !cfg.startMessage.isBlank()) {
            String msg = cfg.startMessage
                    .replace("{name}", next.name())
                    .replace("{percent}", next.formattedPercent())
                    .replace("{remaining}", next.formattedRemaining());
            broadcast(msg);
        }

        if (cfg.showBossBar) {
            updateBossBar(cfg, next);
        } else {
            clearBossBar();
        }
    }

    private void updateBossBar(HappyHourConfig cfg, ActiveHappyHour active) {
        String titleTemplate = cfg.bossBarTitle != null && !cfg.bossBarTitle.isBlank()
                ? cfg.bossBarTitle
                : "<gold><bold>★ GIỜ VÀNG {name} (+{percent}% XU) | Còn {remaining}";
        String parsed = titleTemplate
                .replace("{name}", active.name())
                .replace("{percent}", active.formattedPercent())
                .replace("{remaining}", active.formattedRemaining());
        Component title = MessageUtil.getComponentParsed(parsed, null);
        BossBar.Color color = cfg.bossBarColor != null ? cfg.bossBarColor : BossBar.Color.YELLOW;
        BossBar.Overlay overlay = cfg.bossBarOverlay != null ? cfg.bossBarOverlay : BossBar.Overlay.PROGRESS;

        SPPlugin plugin = SPPlugin.getInstance();
        synchronized (barLock) {
            BossBar bar = activeBossBar;
            if (bar == null) {
                bar = BossBar.bossBar(title, active.progressRatio(), color, overlay);
                activeBossBar = bar;
            } else {
                bar.name(title);
                bar.progress(active.progressRatio());
                bar.color(color);
                bar.overlay(overlay);
            }
            BossBar finalBar = bar;
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (barViewers.add(player.getUniqueId())) {
                    showBossBarSafe(plugin, player, finalBar);
                }
            }
        }
    }

    private void clearBossBar() {
        SPPlugin plugin = SPPlugin.getInstance();
        synchronized (barLock) {
            BossBar bar = activeBossBar;
            activeBossBar = null;
            if (bar != null) {
                for (UUID uuid : barViewers) {
                    Player player = Bukkit.getPlayer(uuid);
                    if (player != null) {
                        hideBossBarSafe(plugin, player, bar);
                    }
                }
            }
            barViewers.clear();
        }
    }

    private static void showBossBarSafe(SPPlugin plugin, Player player, BossBar bar) {
        if (plugin != null && plugin.getFoliaLib() != null) {
            plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> {
                if (player.isOnline()) {
                    player.showBossBar(bar);
                }
            });
        } else if (player.isOnline()) {
            player.showBossBar(bar);
        }
    }

    private static void hideBossBarSafe(SPPlugin plugin, Player player, BossBar bar) {
        if (plugin != null && plugin.getFoliaLib() != null) {
            plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> player.hideBossBar(bar));
        } else {
            player.hideBossBar(bar);
        }
    }

    private static void broadcast(String miniMessage) {
        Component comp = MessageUtil.getComponentParsed(miniMessage, null);
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.sendMessage(comp);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();
        synchronized (barLock) {
            BossBar bar = activeBossBar;
            if (bar != null) {
                Player player = event.getPlayer();
                if (barViewers.add(player.getUniqueId())) {
                    showBossBarSafe(plugin, player, bar);
                }
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();
        synchronized (barLock) {
            BossBar bar = activeBossBar;
            UUID uuid = event.getPlayer().getUniqueId();
            if (barViewers.remove(uuid) && bar != null) {
                hideBossBarSafe(plugin, event.getPlayer(), bar);
            }
        }
    }

    private static LocalTime parseTime(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalTime.parse(raw.trim(), TIME_FMT);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean matchesDay(List<String> days, DayOfWeek day) {
        if (days == null || days.isEmpty()) {
            return true;
        }
        for (String d : days) {
            if (d == null) {
                continue;
            }
            String norm = d.trim().toUpperCase(Locale.ROOT);
            if ("ALL".equals(norm) || "*".equals(norm) || day.name().equals(norm)) {
                return true;
            }
        }
        return false;
    }

    private static String safeName(String name) {
        return (name == null || name.isBlank()) ? "Giờ Vàng" : name.trim();
    }

    public static String formatDuration(long seconds) {
        long s = Math.max(0L, seconds);
        long hours = s / 3600L;
        long mins = (s % 3600L) / 60L;
        long secs = s % 60L;
        if (hours > 0L) {
            return String.format("%dh %02dm", hours, mins);
        }
        if (mins > 0L) {
            return String.format("%dm %02ds", mins, secs);
        }
        return secs + "s";
    }
}
