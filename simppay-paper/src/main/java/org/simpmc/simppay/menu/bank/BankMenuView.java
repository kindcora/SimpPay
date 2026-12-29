package org.simpmc.simppay.menu.bank;

import me.devnatan.inventoryframework.View;
import me.devnatan.inventoryframework.ViewConfigBuilder;
import me.devnatan.inventoryframework.component.Pagination;
import me.devnatan.inventoryframework.context.OpenContext;
import me.devnatan.inventoryframework.context.RenderContext;
import me.devnatan.inventoryframework.state.State;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.commands.sub.banking.CancelCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.config.types.data.menu.DisplayItem;
import org.simpmc.simppay.config.types.data.menu.RoleType;
import org.simpmc.simppay.config.types.menu.BankMenuConfig;
import org.simpmc.simppay.menu.PaymentHistoryView;
import org.simpmc.simppay.util.MessageUtil;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Classic Chest Inventory GUI for quick VietQR bank deposits (compatible with all Minecraft 1.21.0–26.4+ clients).
 */
public class BankMenuView extends View {
    private static final List<Long> FALLBACK_AMOUNTS = List.of(10_000L, 20_000L, 50_000L, 100_000L, 200_000L, 500_000L);

    private final State<Pagination> paginationState = buildLazyPaginationState(context -> {
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        if (bankingConfig != null && bankingConfig.suggestedAmounts != null && !bankingConfig.suggestedAmounts.isEmpty()) {
            return bankingConfig.suggestedAmounts.stream()
                    .filter(a -> a != null && a >= 1000L)
                    .toList();
        }
        return FALLBACK_AMOUNTS;
    }).elementFactory((ctx, builder, index, amount) -> {
        BankMenuConfig menuConfig = ConfigManager.getInstance().getConfig(BankMenuConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);

        long coins = coinsConfig != null ? coinsConfig.calculateBankCoins(amount) : amount / 1000L;
        double rate = coinsConfig != null ? coinsConfig.getEffectiveBankRatePer1000() : 1.0;
        String rateStr = BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();
        String provider = bankingConfig != null && bankingConfig.bankApi != null ? bankingConfig.bankApi.name() : "PAYOS";
        String formattedAmount = String.format("%,d", amount);
        String formattedCoins = String.format("%,d", coins);

        ItemStack stack = menuConfig.amountItem.clone()
                .replaceStringInName("{amount}", formattedAmount)
                .replaceStringInName("{coins}", formattedCoins)
                .replaceStringInName("{rate}", rateStr)
                .replaceStringInName("{provider}", provider)
                .replaceInLores("{amount}", formattedAmount)
                .replaceInLores("{coins}", formattedCoins)
                .replaceInLores("{rate}", rateStr)
                .replaceInLores("{provider}", provider)
                .getItemStack(ctx.getPlayer());

        builder.withItem(stack).onClick(click -> {
            Player player = click.getPlayer();
            click.closeForPlayer();
            BankingCommand.initiateDeposit(player, amount);
        });
    }).build();

    @Override
    public void onInit(ViewConfigBuilder config) {
        config.cancelInteractions();
        BankMenuConfig menuConfig = ConfigManager.getInstance().getConfig(BankMenuConfig.class);
        config.layout(menuConfig.layout.toArray(new String[0]));
    }

    @Override
    public void onOpen(@NotNull OpenContext open) {
        BankMenuConfig menuConfig = ConfigManager.getInstance().getConfig(BankMenuConfig.class);
        paginationState.get(open);
        open.modifyConfig().title(MessageUtil.getComponentParsed(menuConfig.title, open.getPlayer()));
    }

    @Override
    public void onFirstRender(@NotNull RenderContext render) {
        BankMenuConfig menuConfig = ConfigManager.getInstance().getConfig(BankMenuConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        Player player = render.getPlayer();
        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;

        if (menuConfig.displayItems != null) {
            for (Map.Entry<Character, DisplayItem> entry : menuConfig.displayItems.entrySet()) {
                DisplayItem item = entry.getValue();
                if (item == null) {
                    continue;
                }
                if (item.getRole() == RoleType.NONE) {
                    render.layoutSlot(entry.getKey(), item.getItemStack(player));
                } else if (item.getRole() == RoleType.PREV_PAGE) {
                    render.layoutSlot(entry.getKey(), item.getItemStack(player))
                            .updateOnStateChange(paginationState)
                            .onClick(ctx -> paginationState.get(ctx).back());
                } else if (item.getRole() == RoleType.NEXT_PAGE) {
                    render.layoutSlot(entry.getKey(), item.getItemStack(player))
                            .updateOnStateChange(paginationState)
                            .onClick(ctx -> paginationState.get(ctx).advance());
                }
            }
        }

        SPPlugin plugin = SPPlugin.getInstance();
        String activeCode = (plugin != null && plugin.getCouponService() != null)
                ? plugin.getCouponService().getActiveCode(player.getUniqueId())
                : null;
        String codeLabel = (activeCode != null && !activeCode.isBlank()) ? activeCode : "Chưa có";

        if (menuConfig.infoItem != null && hasLayoutChar(menuConfig.layout, 'I')) {
            CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);
            String provider = bankingConfig != null && bankingConfig.bankApi != null ? bankingConfig.bankApi.name() : "PAYOS";
            double rate = coinsConfig != null ? coinsConfig.getEffectiveBankRatePer1000() : 1.0;
            String rateStr = BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();
            long streak = 0L;
            if (plugin != null && plugin.getCacheDataService() != null) {
                java.util.concurrent.atomic.AtomicLong cachedStreak =
                        plugin.getCacheDataService().getPlayerStreakValue().get(player.getUniqueId());
                if (cachedStreak != null) {
                    streak = cachedStreak.get();
                }
            }
            String happyHourStr = "<#64748B>Không có";
            if (plugin != null && plugin.getHappyHourService() != null) {
                var hh = plugin.getHappyHourService().getCurrentActive();
                if (hh.isPresent()) {
                    happyHourStr = "<#FBBF24><bold>" + hh.get().name() + " (+" + hh.get().formattedPercent()
                            + "%, còn " + hh.get().formattedRemaining() + ")";
                }
            }
            ItemStack infoStack = menuConfig.infoItem.clone()
                    .replaceInLores("{provider}", provider)
                    .replaceInLores("{rate}", rateStr)
                    .replaceInLores("{streak}", String.valueOf(streak))
                    .replaceInLores("{code}", codeLabel)
                    .replaceInLores("{happy_hour}", happyHourStr)
                    .getItemStack(player);
            // Dynamically append live VIP Tier progress bar & Community Goal so players see conversion triggers right in /bank menu
            if (infoStack.getItemMeta() != null) {
                org.bukkit.inventory.meta.ItemMeta meta = infoStack.getItemMeta();
                java.util.List<net.kyori.adventure.text.Component> lore = meta.lore() != null
                        ? new java.util.ArrayList<>(meta.lore())
                        : new java.util.ArrayList<>();
                if (plugin != null && plugin.getVipTierService() != null && plugin.getVipTierService().isEnabled()) {
                    long totalSpent = 0L;
                    if (plugin.getCacheDataService() != null) {
                        java.util.concurrent.atomic.AtomicLong cachedTot =
                                plugin.getCacheDataService().getPlayerTotalValue().get(player.getUniqueId());
                        if (cachedTot != null) {
                            totalSpent = cachedTot.get();
                        }
                    }
                    var vip = plugin.getVipTierService().resolveStatus(totalSpent);
                    String bar = org.simpmc.simppay.service.VipTierService.buildProgressBar(vip.progressPercent(), 10);
                    if (vip.isMaxTier()) {
                        lore.add(MessageUtil.getComponentParsed("<#FBBF24>✦ Hạng VIP: " + vip.currentTierDisplayName()
                                + " <gray>(<#34D399>+" + vip.formattedBonusPercent() + "% xu<gray>)", player));
                    } else if (vip.nextTier() != null) {
                        lore.add(MessageUtil.getComponentParsed("<#FBBF24>✦ Hạng VIP: " + vip.currentTierDisplayName()
                                + " " + bar, player));
                        lore.add(MessageUtil.getComponentParsed("<#94A3B8>  Thiếu <#FBBF24>" + String.format("%,dđ", vip.remainingToNextVnd())
                                + " <#94A3B8>→ " + vip.nextTier().getDisplayName(), player));
                    }
                }
                if (plugin != null && plugin.getCelebrationService() != null) {
                    var goal = plugin.getCelebrationService().getCachedGoalProgress();
                    if (goal.enabled()) {
                        lore.add(MessageUtil.getComponentParsed("<#F59E0B>★ Mục tiêu server: <white>"
                                + String.format("%,dđ", goal.currentVnd()) + "<#475569>/<#34D399>"
                                + String.format("%,dđ", goal.targetVnd()) + " <#94A3B8>("
                                + String.format("%.0f%%", goal.percent()) + ")", player));
                    }
                }
                meta.lore(lore);
                infoStack.setItemMeta(meta);
            }
            render.layoutSlot('I', infoStack).onClick(click -> {
                click.closeForPlayer();
                org.simpmc.simppay.util.HelpFormatter.sendPlayerHelp(click.getPlayer(), "bank");
            });
        }

        // Top row dynamic growth shortcuts: slot 1 = Top Leaderboard, slot 7 = Monthly Pass (non-invasive, works with existing configs!)
        if (plugin != null && plugin.getLeaderboardService() != null) {
            ItemStack topBtn = new ItemStack(org.bukkit.Material.SUNFLOWER);
            org.bukkit.inventory.meta.ItemMeta tm = topBtn.getItemMeta();
            if (tm != null) {
                tm.displayName(MessageUtil.getComponentParsed("<#F59E0B><bold>🏆 Bảng Xếp Hạng Top", player));
                tm.lore(List.of(
                        MessageUtil.getComponentParsed("<#94A3B8>Xem Top 10 đại gia & hạng của bạn", player),
                        MessageUtil.getComponentParsed("<#FBBF24>▶ Bấm để mở /bank top", player)
                ));
                topBtn.setItemMeta(tm);
            }
            render.slot(1, topBtn).onClick(click -> {
                click.closeForPlayer();
                BankingCommand.openLeaderboardGui(click.getPlayer(), org.simpmc.simppay.service.LeaderboardService.Period.MONTHLY, org.simpmc.simppay.data.GuiType.MENU);
            });
        }
        if (plugin != null && plugin.getMonthlyPassService() != null && plugin.getMonthlyPassService().isEnabled()) {
            var passSt = plugin.getMonthlyPassService().getCachedStatus(player.getUniqueId(), System.currentTimeMillis());
            ItemStack passBtn = new ItemStack(passSt.active() && passSt.canClaimToday()
                    ? org.bukkit.Material.ENCHANTED_BOOK
                    : org.bukkit.Material.BOOK);
            org.bukkit.inventory.meta.ItemMeta pm = passBtn.getItemMeta();
            if (pm != null) {
                String pTitle = passSt.active()
                        ? (passSt.canClaimToday() ? "<#34D399><bold>🌟 Thẻ Tháng [Nhận Quà!]" : "<#F472B6><bold>🌟 Thẻ Tháng (" + passSt.daysRemaining() + " ngày)")
                        : "<#F472B6><bold>🌟 Thẻ Tháng 30 Ngày";
                pm.displayName(MessageUtil.getComponentParsed(pTitle, player));
                pm.lore(List.of(
                        MessageUtil.getComponentParsed("<#94A3B8>Mua 1 lần, nhận quà mỗi ngày trong 30 ngày!", player),
                        MessageUtil.getComponentParsed("<#FBBF24>▶ Bấm để mở /bank pass", player)
                ));
                passBtn.setItemMeta(pm);
            }
            render.slot(7, passBtn).onClick(click -> {
                click.closeForPlayer();
                BankingCommand.openMonthlyPassGui(click.getPlayer(), org.simpmc.simppay.data.GuiType.MENU);
            });
        }

        if (menuConfig.bundleItem != null && hasLayoutChar(menuConfig.layout, 'B')) {
            render.layoutSlot('B', menuConfig.bundleItem.getItemStack(player)).onClick(click -> {
                click.closeForPlayer();
                BankingCommand.openBundlesGui(click.getPlayer(), org.simpmc.simppay.data.GuiType.MENU);
            });
        }

        if (menuConfig.couponItem != null && hasLayoutChar(menuConfig.layout, 'M')) {
            ItemStack couponStack = menuConfig.couponItem.clone()
                    .replaceInLores("{code}", codeLabel)
                    .getItemStack(player);
            render.layoutSlot('M', couponStack).onClick(click -> {
                click.closeForPlayer();
                BankCouponInput.open(click.getPlayer());
            });
        }

        if (menuConfig.customAmountItem != null && hasLayoutChar(menuConfig.layout, 'C')) {
            ItemStack customStack = menuConfig.customAmountItem.clone()
                    .replaceInLores("{min}", String.format("%,d", minBanking))
                    .getItemStack(player);
            render.layoutSlot('C', customStack).onClick(click -> {
                click.closeForPlayer();
                BankCustomAmountInput.open(click.getPlayer());
            });
        }

        if (menuConfig.historyItem != null && hasLayoutChar(menuConfig.layout, 'H')) {
            render.layoutSlot('H', menuConfig.historyItem.getItemStack(player)).onClick(click -> {
                click.closeForPlayer();
                SPPlugin.getInstance().getViewFrame().open(PaymentHistoryView.class, click.getPlayer());
            });
        }

        if (menuConfig.cancelItem != null && hasLayoutChar(menuConfig.layout, 'X')) {
            render.layoutSlot('X', menuConfig.cancelItem.getItemStack(player)).onClick(click -> {
                click.closeForPlayer();
                CancelCommand.execute(click.getPlayer());
            });
        }

        // Pending rewards claim shortcut (shows automatically when player has unclaimed rewards)
        long pendingCount = 0L;
        if (plugin != null && plugin.getCacheDataService() != null) {
            java.util.concurrent.atomic.AtomicLong cached =
                    plugin.getCacheDataService().getPlayerPendingRewards().get(player.getUniqueId());
            if (cached != null) {
                pendingCount = cached.get();
            }
        }
        if (menuConfig.claimItem != null) {
            boolean hasG = hasLayoutChar(menuConfig.layout, 'G');
            if (pendingCount > 0) {
                ItemStack claimStack = menuConfig.claimItem.clone()
                        .replaceStringInName("{count}", String.valueOf(pendingCount))
                        .replaceInLores("{count}", String.valueOf(pendingCount))
                        .getItemStack(player);
                if (hasG) {
                    render.layoutSlot('G', claimStack).onClick(click -> {
                        click.closeForPlayer();
                        if (plugin != null && plugin.getPendingRewardService() != null) {
                            plugin.getPendingRewardService().tryDeliverForPlayer(click.getPlayer(), true);
                        }
                    });
                } else {
                    render.slot(4, claimStack).onClick(click -> {
                        click.closeForPlayer();
                        if (plugin != null && plugin.getPendingRewardService() != null) {
                            plugin.getPendingRewardService().tryDeliverForPlayer(click.getPlayer(), true);
                        }
                    });
                }
            } else if (hasG && menuConfig.displayItems != null) {
                DisplayItem filler = menuConfig.displayItems.getOrDefault('=', menuConfig.displayItems.get('#'));
                if (filler != null) {
                    render.layoutSlot('G', filler.getItemStack(player));
                }
            }
        }
    }

    private static boolean hasLayoutChar(List<String> layout, char ch) {
        if (layout == null) {
            return false;
        }
        for (String row : layout) {
            if (row != null && row.indexOf(ch) >= 0) {
                return true;
            }
        }
        return false;
    }
}
