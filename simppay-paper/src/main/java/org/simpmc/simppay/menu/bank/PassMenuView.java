package org.simpmc.simppay.menu.bank;

import me.devnatan.inventoryframework.View;
import me.devnatan.inventoryframework.ViewConfigBuilder;
import me.devnatan.inventoryframework.context.OpenContext;
import me.devnatan.inventoryframework.context.RenderContext;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.config.types.MonthlyPassConfig;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.service.MonthlyPassService;
import org.simpmc.simppay.service.MonthlyPassService.PassStatus;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sleek 3-row Chest GUI for the 30-day Monthly Pass ({@code /bank pass}).
 */
public class PassMenuView extends View {
    private static final ConcurrentHashMap<UUID, PassStatus> pendingStatus = new ConcurrentHashMap<>();

    public static void openWithStatus(Player player, PassStatus status) {
        if (player == null || !player.isOnline()) {
            return;
        }
        pendingStatus.put(player.getUniqueId(), status != null ? status : PassStatus.INACTIVE);
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && plugin.getViewFrame() != null) {
            plugin.getViewFrame().open(PassMenuView.class, player);
        }
    }

    @Override
    public void onInit(ViewConfigBuilder config) {
        config.cancelInteractions();
        config.size(3);
    }

    @Override
    public void onOpen(@NotNull OpenContext open) {
        open.modifyConfig().title(MessageUtil.getComponentParsed(
                "<gradient:#FBBF24:#F472B6><bold>🌟 Thẻ Tháng VIP</bold></gradient> <#64748B>┃ <white>Nhận Quà Mỗi Ngày",
                open.getPlayer()));
    }

    @Override
    public void onFirstRender(@NotNull RenderContext render) {
        Player player = render.getPlayer();
        SPPlugin plugin = SPPlugin.getInstance();
        MonthlyPassService svc = plugin != null ? plugin.getMonthlyPassService() : null;
        MonthlyPassConfig cfg = svc != null ? svc.getConfig() : new MonthlyPassConfig();
        PassStatus status = pendingStatus.remove(player.getUniqueId());
        if (status == null) {
            status = svc != null ? svc.getCachedStatus(player.getUniqueId(), System.currentTimeMillis()) : PassStatus.INACTIVE;
        }

        ItemStack border = makeItem(Material.BLACK_STAINED_GLASS_PANE, " ", List.of(), player);
        ItemStack fill = makeItem(Material.GRAY_STAINED_GLASS_PANE, " ", List.of(), player);
        for (int i = 0; i < 27; i++) {
            int row = i / 9;
            render.slot(i, (row == 0 || row == 2) ? border : fill);
        }

        long totalValueCoins = Math.max(0L, cfg.instantCoins) + (Math.max(0L, cfg.dailyCoins) * Math.max(1L, cfg.durationDays));

        // Slot 11: Status & Benefits Info
        List<String> infoLore = new ArrayList<>();
        infoLore.add("<#334155>━━━━━━━━━━━━━━━━━━━━━━━━━");
        infoLore.add("<#94A3B8>▸ Trạng thái: " + (status.active()
                ? "<#34D399><bold>ĐANG KÍCH HOẠT</bold> <gray>(còn <#38BDF8>" + status.daysRemaining() + " ngày<gray>)"
                : "<#F87171>Chưa kích hoạt"));
        infoLore.add("<#94A3B8>▸ Giá thẻ: <#FBBF24><bold>" + String.format("%,dđ", cfg.priceVnd)
                + "</bold> <gray>/ " + cfg.durationDays + " ngày");
        infoLore.add("<#94A3B8>▸ Nhận ngay: <#34D399>+" + String.format("%,d xu", cfg.instantCoins));
        infoLore.add("<#94A3B8>▸ Mỗi ngày: <#FBBF24>+" + String.format("%,d xu", cfg.dailyCoins) + " <gray>(/bank pass claim)");
        infoLore.add("<#94A3B8>▸ Tổng giá trị: <#F472B6><bold>" + String.format("%,d xu", totalValueCoins) + "</bold> <gray>(cực lời!)");
        if (status.totalDaysClaimed() > 0) {
            infoLore.add("<#94A3B8>▸ Đã điểm danh: <white>" + status.totalDaysClaimed() + " ngày");
        }
        infoLore.add("<#334155>━━━━━━━━━━━━━━━━━━━━━━━━━");
        render.slot(11, makeItem(Material.NETHER_STAR, cfg.displayName, infoLore, player));

        // Slot 13: Daily Claim button
        if (status.active() && status.canClaimToday()) {
            render.slot(13, makeItem(Material.EMERALD_BLOCK,
                    "<#34D399><bold>🎁 Nhận Quà Hôm Nay",
                    List.of(
                            "<#334155>━━━━━━━━━━━━━━━━━━━━━",
                            "<#94A3B8>▸ Phần thưởng: <#FBBF24><bold>+" + String.format("%,d xu", cfg.dailyCoins),
                            "<#94A3B8>▸ Còn hiệu lực: <#38BDF8>" + status.daysRemaining() + " ngày",
                            "<#334155>━━━━━━━━━━━━━━━━━━━━━",
                            "<#34D399>▶ Bấm để nhận ngay!"
                    ), player)).onClick(click -> {
                click.closeForPlayer();
                if (svc != null) {
                    svc.handlePlayerClaimCommand(click.getPlayer());
                }
            });
        } else if (status.active()) {
            render.slot(13, makeItem(Material.CLOCK,
                    "<#FBBF24><bold>✔ Đã Nhận Quà Hôm Nay",
                    List.of(
                            "<#94A3B8>Bạn đã nhận quà Thẻ Tháng hôm nay rồi!",
                            "<#94A3B8>Quay lại sau <#FBBF24>00:00 (GMT+7) <#94A3B8>để nhận tiếp.",
                            "<#94A3B8>Còn lại: <#38BDF8>" + status.daysRemaining() + " ngày"
                    ), player));
        } else {
            render.slot(13, makeItem(Material.BARRIER,
                    "<#F87171><bold>🔒 Chưa Kích Hoạt Thẻ Tháng",
                    List.of(
                            "<#94A3B8>Mua Thẻ Tháng bên phải để nhận quà mỗi ngày!",
                            "<#94A3B8>Tổng nhận <#FBBF24>" + String.format("%,d xu", totalValueCoins) + " <#94A3B8>chỉ với <#34D399>" + String.format("%,dđ", cfg.priceVnd)
                    ), player));
        }

        // Slot 15: Buy / Renew VietQR button
        String buyTitle = status.active()
                ? "<#FBBF24><bold>✦ Gia Hạn Thêm " + cfg.durationDays + " Ngày"
                : "<#34D399><bold>✦ Mua Thẻ Tháng (" + String.format("%,dđ", cfg.priceVnd) + ")";
        render.slot(15, makeItem(Material.GOLD_INGOT, buyTitle, List.of(
                "<#334155>━━━━━━━━━━━━━━━━━━━━━",
                "<#94A3B8>▸ Giá thanh toán: <#34D399><bold>" + String.format("%,dđ", cfg.priceVnd),
                "<#94A3B8>▸ Cộng dồn thêm: <#38BDF8>+" + cfg.durationDays + " ngày",
                "<#94A3B8>▸ Quà kích hoạt ngay: <#FBBF24>+" + String.format("%,d xu", cfg.instantCoins),
                "<#334155>━━━━━━━━━━━━━━━━━━━━━",
                "<#FBBF24>▶ Bấm để tạo mã VietQR ngay!"
        ), player)).onClick(click -> {
            click.closeForPlayer();
            BankingCommand.initiateMonthlyPassPurchase(click.getPlayer());
        });

        // Slot 22: Back button
        render.slot(22, makeItem(Material.ARROW, "<#F87171><bold>← Quay Lại Nạp VietQR",
                List.of("<#94A3B8>Trở về menu nạp chính"), player)).onClick(click -> {
            click.closeForPlayer();
            BankingCommand.openBankGui(click.getPlayer(), "bank", GuiType.MENU);
        });
    }

    private static ItemStack makeItem(Material mat, String name, List<String> loreLines, Player player) {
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
