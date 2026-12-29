package org.simpmc.simppay.menu.bank;

import me.devnatan.inventoryframework.View;
import me.devnatan.inventoryframework.ViewConfigBuilder;
import me.devnatan.inventoryframework.context.OpenContext;
import me.devnatan.inventoryframework.context.RenderContext;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.service.LeaderboardService;
import org.simpmc.simppay.service.LeaderboardService.LeaderboardEntry;
import org.simpmc.simppay.service.LeaderboardService.LeaderboardSnapshot;
import org.simpmc.simppay.service.LeaderboardService.PlayerRankInfo;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sleek Chest GUI for the Live Recharge Leaderboard ({@code /bank top}) with period switching
 * and psychological "Gap-to-Overtake" rank indicator.
 */
public class TopMenuView extends View {
    private static final ConcurrentHashMap<UUID, LeaderboardSnapshot> pendingSnapshots = new ConcurrentHashMap<>();
    private static final int[] RANK_SLOTS = {13, 21, 23, 28, 29, 30, 31, 32, 33, 34};

    public static void openWithSnapshot(Player player, LeaderboardSnapshot snapshot) {
        if (player == null || !player.isOnline()) {
            return;
        }
        pendingSnapshots.put(player.getUniqueId(), snapshot);
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && plugin.getViewFrame() != null) {
            plugin.getViewFrame().open(TopMenuView.class, player);
        }
    }

    @Override
    public void onInit(ViewConfigBuilder config) {
        config.cancelInteractions();
        config.size(5);
    }

    @Override
    public void onOpen(@NotNull OpenContext open) {
        LeaderboardSnapshot snap = pendingSnapshots.get(open.getPlayer().getUniqueId());
        String periodTitle = snap != null ? snap.period().getDisplayName() : "Tháng này";
        open.modifyConfig().title(MessageUtil.getComponentParsed(
                "<gradient:#F59E0B:#F43F5E><bold>🏆 Top Nạp</bold></gradient> <#64748B>┃ <white>" + periodTitle,
                open.getPlayer()));
    }

    @Override
    public void onFirstRender(@NotNull RenderContext render) {
        Player player = render.getPlayer();
        SPPlugin plugin = SPPlugin.getInstance();
        LeaderboardSnapshot snap = pendingSnapshots.remove(player.getUniqueId());
        if (snap == null && plugin != null && plugin.getLeaderboardService() != null) {
            snap = plugin.getLeaderboardService().getCachedSnapshot(LeaderboardService.Period.MONTHLY);
        }
        if (snap == null) {
            snap = LeaderboardSnapshot.empty(LeaderboardService.Period.MONTHLY);
        }
        final LeaderboardSnapshot finalSnap = snap;

        // Sleek border
        ItemStack darkGlass = simpleItem(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), player);
        ItemStack grayGlass = simpleItem(Material.GRAY_STAINED_GLASS_PANE, " ", List.of(), player);
        for (int i = 0; i < 45; i++) {
            int row = i / 9;
            int col = i % 9;
            if (row == 0 || row == 4 || col == 0 || col == 8) {
                render.slot(i, (row == 0 || row == 4) ? darkGlass : grayGlass);
            }
        }

        // Top 1–10 slots
        List<LeaderboardEntry> entries = finalSnap.entries();
        for (int i = 0; i < RANK_SLOTS.length; i++) {
            int slot = RANK_SLOTS[i];
            if (i < entries.size()) {
                render.slot(slot, buildRankItem(entries.get(i), player));
            } else {
                render.slot(slot, simpleItem(
                        Material.LIGHT_GRAY_STAINED_GLASS_PANE,
                        "<#64748B>Hạng #" + (i + 1) + " — Trống",
                        List.of("<#94A3B8>Nạp ngay để chiếm vị trí này!"),
                        player
                ));
            }
        }

        // Period switcher buttons (bottom row)
        render.slot(37, buildPeriodButton(LeaderboardService.Period.MONTHLY, finalSnap.period(), player))
                .onClick(click -> {
                    click.closeForPlayer();
                    BankingCommand.openLeaderboardGui(click.getPlayer(), LeaderboardService.Period.MONTHLY, GuiType.MENU);
                });
        render.slot(38, buildPeriodButton(LeaderboardService.Period.WEEKLY, finalSnap.period(), player))
                .onClick(click -> {
                    click.closeForPlayer();
                    BankingCommand.openLeaderboardGui(click.getPlayer(), LeaderboardService.Period.WEEKLY, GuiType.MENU);
                });
        render.slot(39, buildPeriodButton(LeaderboardService.Period.DAILY, finalSnap.period(), player))
                .onClick(click -> {
                    click.closeForPlayer();
                    BankingCommand.openLeaderboardGui(click.getPlayer(), LeaderboardService.Period.DAILY, GuiType.MENU);
                });
        render.slot(41, buildPeriodButton(LeaderboardService.Period.ALL, finalSnap.period(), player))
                .onClick(click -> {
                    click.closeForPlayer();
                    BankingCommand.openLeaderboardGui(click.getPlayer(), LeaderboardService.Period.ALL, GuiType.MENU);
                });

        // Personal Rank & Gap-to-Overtake center star (slot 40)
        long fallbackSpent = 0L;
        if (plugin != null && plugin.getCacheDataService() != null) {
            AtomicLong cached = switch (finalSnap.period()) {
                case ALL -> plugin.getCacheDataService().getPlayerTotalValue().get(player.getUniqueId());
                case MONTHLY -> plugin.getCacheDataService().getPlayerMonthlyTotalValue().get(player.getUniqueId());
                case WEEKLY -> plugin.getCacheDataService().getPlayerWeeklyTotalValue().get(player.getUniqueId());
                case DAILY -> plugin.getCacheDataService().getPlayerDailyTotalValue().get(player.getUniqueId());
            };
            if (cached != null) {
                fallbackSpent = cached.get();
            }
        }
        PlayerRankInfo myRank = finalSnap.findPlayerRank(player.getUniqueId(), fallbackSpent);
        List<String> myLore = new ArrayList<>();
        myLore.add("<#334155>━━━━━━━━━━━━━━━━━━━━━━━");
        myLore.add("<#94A3B8>▸ Chu kỳ: <white>" + finalSnap.period().getDisplayName());
        myLore.add("<#94A3B8>▸ Hạng của bạn: " + (myRank.isRanked()
                ? "<#FBBF24><bold>#" + myRank.rank() + "</bold>"
                : "<#64748B>Chưa lọt Top"));
        myLore.add("<#94A3B8>▸ Đã nạp: <#34D399><bold>" + String.format("%,dđ", myRank.totalVnd()));
        if (myRank.rank() == 1) {
            myLore.add("<#FBBF24><bold>👑 Bạn đang giữ ngôi VƯƠNG #1!");
        } else if (myRank.targetAbove() != null) {
            String targetName = MessageUtil.escapeUserInput(myRank.targetAbove().playerName());
            myLore.add("<#F59E0B>⚡ Cần nạp thêm <#FBBF24><bold>" + String.format("%,dđ", myRank.gapToAboveVnd())
                    + "</bold> <#F59E0B>để vượt <white>" + targetName + " <#94A3B8>(#" + myRank.targetAbove().rank() + ")");
        }
        myLore.add("<#334155>━━━━━━━━━━━━━━━━━━━━━━━");
        myLore.add("<#34D399>▶ Bấm để mở menu Nạp Ngay!");
        render.slot(40, simpleItem(Material.NETHER_STAR, "<gradient:#FF5F6D:#FFC371><bold>✦ Thứ Hạng Của Bạn</bold></gradient>", myLore, player))
                .onClick(click -> {
                    click.closeForPlayer();
                    BankingCommand.openBankGui(click.getPlayer(), "bank", GuiType.MENU);
                });

        // Back button (slot 43)
        render.slot(43, simpleItem(Material.ARROW, "<#F87171><bold>← Quay Lại Nạp VietQR",
                List.of("<#94A3B8>Trở về giao diện nạp tiền chính"), player))
                .onClick(click -> {
                    click.closeForPlayer();
                    BankingCommand.openBankGui(click.getPlayer(), "bank", GuiType.MENU);
                });
    }

    private static ItemStack buildRankItem(LeaderboardEntry entry, Player viewer) {
        Material mat = switch (entry.rank()) {
            case 1 -> Material.GOLD_BLOCK;
            case 2 -> Material.DIAMOND_BLOCK;
            case 3 -> Material.EMERALD_BLOCK;
            default -> Material.PLAYER_HEAD;
        };
        String medal = switch (entry.rank()) {
            case 1 -> "<#FBBF24><bold>👑 TOP #1";
            case 2 -> "<#38BDF8><bold>🥈 TOP #2";
            case 3 -> "<#34D399><bold>🥉 TOP #3";
            default -> "<#E2E8F0><bold>#" + entry.rank();
        };
        String safeName = MessageUtil.escapeUserInput(entry.playerName());
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            if (meta instanceof SkullMeta skullMeta && entry.playerUuid() != null) {
                try {
                    skullMeta.setOwningPlayer(Bukkit.getOfflinePlayer(entry.playerUuid()));
                } catch (Throwable ignored) {
                }
            }
            meta.displayName(MessageUtil.getComponentParsed(medal + " <#475569>┃ <white><bold>" + safeName, viewer));
            List<Component> lore = List.of(
                    MessageUtil.getComponentParsed("<#334155>━━━━━━━━━━━━━━━━━━━━", viewer),
                    MessageUtil.getComponentParsed("<#94A3B8>▸ Tổng nạp: <#34D399><bold>" + String.format("%,dđ", entry.totalVnd()), viewer),
                    MessageUtil.getComponentParsed("<#334155>━━━━━━━━━━━━━━━━━━━━", viewer)
            );
            meta.lore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static ItemStack buildPeriodButton(LeaderboardService.Period target, LeaderboardService.Period active, Player player) {
        boolean selected = target == active;
        Material mat = selected ? Material.LIME_DYE : Material.CLOCK;
        String name = (selected ? "<#34D399><bold>✔ " : "<#94A3B8>○ ") + target.getDisplayName();
        List<String> lore = selected
                ? List.of("<#34D399>Đang xem bảng xếp hạng này")
                : List.of("<#94A3B8>Bấm để chuyển sang Top " + target.getDisplayName());
        return simpleItem(mat, name, lore, player);
    }

    private static ItemStack simpleItem(Material mat, String name, List<String> loreLines, Player player) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(MessageUtil.getComponentParsed(name, player));
            if (loreLines != null && !loreLines.isEmpty()) {
                List<Component> lore = new ArrayList<>(loreLines.size());
                for (String line : loreLines) {
                    lore.add(MessageUtil.getComponentParsed(line, player));
                }
                meta.lore(lore);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }
}
