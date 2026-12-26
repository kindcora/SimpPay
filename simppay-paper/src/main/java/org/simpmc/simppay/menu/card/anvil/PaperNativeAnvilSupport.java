package org.simpmc.simppay.menu.card.anvil;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;
import org.simpmc.simppay.SPPlugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Zero-NMS Paper native Anvil input using {@link MenuType#ANVIL} and {@link AnvilView}
 * (supported natively on Paper/Purpur/Folia 1.21.4 through 26.x+ without version-specific NMS wrappers).
 * Loaded lazily only when {@code org.bukkit.inventory.MenuType} is present at runtime.
 */
final class PaperNativeAnvilSupport implements Listener {
    private static final PaperNativeAnvilSupport INSTANCE = new PaperNativeAnvilSupport();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);
    private final Map<UUID, Session> activeSessions = new ConcurrentHashMap<>();

    private record Session(
            AnvilView view,
            ItemStack templateItem,
            Predicate<String> validator,
            Consumer<String> onAccepted
    ) {
    }

    private PaperNativeAnvilSupport() {
    }

    static void open(
            SPPlugin plugin,
            Player player,
            Component title,
            ItemStack itemLeft,
            Predicate<String> validator,
            Consumer<String> onAccepted
    ) {
        if (REGISTERED.compareAndSet(false, true)) {
            plugin.getServer().getPluginManager().registerEvents(INSTANCE, plugin);
        }

        plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> {
            if (!player.isOnline()) {
                return;
            }
            UUID uuid = player.getUniqueId();
            Session existing = INSTANCE.activeSessions.remove(uuid);
            if (existing != null) {
                existing.view().getTopInventory().clear();
            }

            AnvilView view = MenuType.ANVIL.builder()
                    .title(title != null ? title : Component.empty())
                    .checkReachable(false)
                    .build(player);

            ItemStack template = itemLeft != null ? itemLeft.clone() : new ItemStack(Material.PAPER);
            view.getTopInventory().setItem(0, template.clone());
            view.setRepairCost(0);
            view.setMaximumRepairCost(Integer.MAX_VALUE);

            Session session = new Session(view, template, validator, onAccepted);
            INSTANCE.activeSessions.put(uuid, session);
            player.openInventory(view);
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareAnvil(PrepareAnvilEvent event) {
        if (!(event.getView().getPlayer() instanceof Player player)) {
            return;
        }
        Session session = activeSessions.get(player.getUniqueId());
        if (session == null || event.getView() != session.view()) {
            return;
        }
        session.view().setRepairCost(0);
        session.view().setRepairItemCountCost(0);

        ItemStack result = session.templateItem().clone();
        String renameText = session.view().getRenameText();
        if (renameText != null && !renameText.isEmpty()) {
            ItemMeta meta = result.getItemMeta();
            if (meta != null) {
                meta.displayName(Component.text(renameText));
                result.setItemMeta(meta);
            }
        }
        event.setResult(result);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Session session = activeSessions.get(player.getUniqueId());
        if (session == null || event.getView() != session.view()) {
            return;
        }
        // Always cancel + DENY to prevent stealing or duplicating virtual GUI items via hotbar/offhand/drop swaps
        event.setCancelled(true);
        event.setResult(org.bukkit.event.Event.Result.DENY);

        if (event.getRawSlot() != 2) {
            player.updateInventory();
            return;
        }
        String rawText = session.view().getRenameText();
        String text = rawText != null ? rawText.trim() : "";
        if (!session.validator().test(text)) {
            player.updateInventory();
            return;
        }

        if (activeSessions.remove(player.getUniqueId(), session)) {
            session.view().getTopInventory().clear();
            player.closeInventory();
            session.onAccepted().accept(text);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Session session = activeSessions.get(player.getUniqueId());
        if (session != null && event.getView() == session.view()) {
            event.setCancelled(true);
            event.setResult(org.bukkit.event.Event.Result.DENY);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        Session session = activeSessions.get(player.getUniqueId());
        if (session != null && event.getView() == session.view()) {
            activeSessions.remove(player.getUniqueId(), session);
            session.view().getTopInventory().clear();
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        Session session = activeSessions.remove(event.getEntity().getUniqueId());
        if (session != null) {
            session.view().getTopInventory().clear();
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerQuit(PlayerQuitEvent event) {
        Session session = activeSessions.remove(event.getPlayer().getUniqueId());
        if (session != null) {
            session.view().getTopInventory().clear();
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPluginDisable(org.bukkit.event.server.PluginDisableEvent event) {
        if (event.getPlugin() != SPPlugin.getInstance()) {
            return;
        }
        for (Map.Entry<UUID, Session> entry : activeSessions.entrySet()) {
            Session s = activeSessions.remove(entry.getKey());
            if (s != null) {
                s.view().getTopInventory().clear();
                if (s.view().getPlayer() instanceof Player p && p.isOnline()) {
                    p.closeInventory();
                }
            }
        }
    }
}
