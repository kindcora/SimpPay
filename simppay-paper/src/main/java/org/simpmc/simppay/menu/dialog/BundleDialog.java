package org.simpmc.simppay.menu.dialog;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.DialogButtonSpec;
import org.simpmc.simppay.service.BundleService;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Modern Minecraft Native Dialog GUI for direct VietQR Deposit Bundles (Paper/Folia 1.21.7+ / 26.x).
 */
public final class BundleDialog {
    private BundleDialog() {
    }

    public static boolean openBundleList(Player player) {
        if (player == null || !org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return false;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        BundleService bundleService = plugin != null ? plugin.getBundleService() : null;
        BundlesConfig cfg = ConfigManager.getInstance().getConfig(BundlesConfig.class);
        if (bundleService == null || cfg == null || !cfg.enabled) {
            MessageUtil.sendMessage(player, "<color:#ff5555>Cửa hàng Gói Nạp hiện đang tạm tắt!");
            return false;
        }
        Map<String, BundlesConfig.BundleEntry> bundles = bundleService.getEnabledBundles();
        if (bundles.isEmpty()) {
            MessageUtil.sendMessage(player, "<color:#ff5555>Hiện chưa có gói nạp nào được mở bán!");
            return false;
        }

        Component title = MessageUtil.getComponentParsed(
                cfg.menuTitle != null && !cfg.menuTitle.isBlank()
                        ? cfg.menuTitle
                        : "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Gói Nạp Đặc Biệt",
                player);

        List<Component> body = List.of(
                MessageUtil.getComponentParsed(
                        "<#94A3B8>Chọn gói nạp bên dưới để xem chi tiết quyền lợi và tạo mã <#38BDF8>VietQR <#94A3B8>ngay lập tức!",
                        player)
        );

        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);
        List<DialogButtonSpec> buttons = new ArrayList<>();
        for (Map.Entry<String, BundlesConfig.BundleEntry> entry : bundles.entrySet()) {
            String bundleId = entry.getKey();
            BundlesConfig.BundleEntry bundle = entry.getValue();
            String priceText = String.format("%,dđ", bundle.getPriceVnd());
            String displayName = bundle.getDisplayName() != null ? bundle.getDisplayName() : bundleId;

            long totalCoins = Math.max(0L, bundle.getBonusCoins())
                    + (bundle.isGiveBaseCoins() && coinsConfig != null ? coinsConfig.calculateBankCoins(bundle.getPriceVnd()) : 0L);

            Component label = MessageUtil.getComponentParsed(
                    displayName + " <#64748B>(<#34D399>" + priceText + "<#64748B>)", player);

            StringBuilder tip = new StringBuilder();
            tip.append("<#94A3B8>▸ Giá gói: <#34D399><bold>").append(priceText);
            if (totalCoins > 0L) {
                tip.append("\n<#94A3B8>▸ Xu đi kèm: <#FBBF24><bold>+").append(String.format("%,d xu", totalCoins));
            }
            if (bundle.getDescription() != null) {
                for (String line : bundle.getDescription()) {
                    tip.append("\n").append(line);
                }
            }
            Component tooltip = MessageUtil.getComponentParsed(tip.toString(), player);

            buttons.add(new DialogButtonSpec(label, tooltip, 200, (view, p) ->
                    openBundleConfirm(p, bundleId, bundle)
            ));
        }

        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#94A3B8>← Quay lại Nạp Xu", player),
                MessageUtil.getComponentParsed("<#94A3B8>Quay về giao diện chọn mệnh giá nạp xu", player),
                160,
                (view, p) -> BankDialog.openMainDialog(p)
        ));

        DialogButtonSpec exit = DialogButtonSpec.closeButton(
                MessageUtil.getComponentParsed("<#94A3B8>Đóng", player), 120);

        return PaperDialogSupport.showMultiAction(player, title, body, buttons, exit, 2);
    }

    public static boolean openBundleConfirm(Player player, String bundleId, BundlesConfig.BundleEntry bundle) {
        if (player == null || bundle == null || !org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return false;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);
        long totalCoins = Math.max(0L, bundle.getBonusCoins())
                + (bundle.isGiveBaseCoins() && coinsConfig != null ? coinsConfig.calculateBankCoins(bundle.getPriceVnd()) : 0L);

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#FF5F6D:#FFC371><bold>✦ Xác Nhận Gói:</bold></gradient> " + (bundle.getDisplayName() != null ? bundle.getDisplayName() : bundleId),
                player);

        List<Component> body = new ArrayList<>();
        body.add(MessageUtil.getComponentParsed(
                "<gray>Giá thanh toán VietQR: <green><bold>" + String.format("%,dđ", bundle.getPriceVnd()), player));
        if (totalCoins > 0L) {
            body.add(MessageUtil.getComponentParsed(
                    "<gray>Xu nhận thêm: <yellow><bold>+" + String.format("%,d xu", totalCoins), player));
        }
        if (bundle.getDescription() != null) {
            for (String line : bundle.getDescription()) {
                body.add(MessageUtil.getComponentParsed(line, player));
            }
        }
        if (bundle.getMaxPurchasesPerPlayer() > 0 && plugin != null && plugin.getBundleService() != null) {
            long used = plugin.getBundleService().getCachedPlayerPurchaseCount(
                    player.getUniqueId(), bundleId, bundle.getCooldownDays(), System.currentTimeMillis());
            long rem = Math.max(0L, bundle.getMaxPurchasesPerPlayer() - used);
            body.add(MessageUtil.getComponentParsed(
                    "<gray>Lượt mua còn lại của bạn: <aqua>" + rem + "/" + bundle.getMaxPurchasesPerPlayer(), player));
        }

        DialogButtonSpec confirm = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<green><bold>✔ Tạo mã VietQR (" + String.format("%,dđ", bundle.getPriceVnd()) + ")", player),
                MessageUtil.getComponentParsed("<gray>Xác nhận mua gói và nhận mã QR trên tay", player),
                180,
                (view, p) -> BankingCommand.initiateBundlePurchase(p, bundleId)
        );
        DialogButtonSpec back = new DialogButtonSpec(
                MessageUtil.getComponentParsed("<gray>← Quay lại danh sách", player),
                MessageUtil.getComponentParsed("<gray>Chọn gói nạp khác", player),
                140,
                (view, p) -> openBundleList(p)
        );

        return PaperDialogSupport.showConfirmationWithInputs(player, title, body, List.of(), confirm, back);
    }
}
