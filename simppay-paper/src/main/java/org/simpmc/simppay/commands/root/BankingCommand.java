package org.simpmc.simppay.commands.root;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.sub.banking.CancelCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.config.types.MainConfig;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.NetworkSyncConfig;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.menu.bank.BankMenuView;
import org.simpmc.simppay.menu.bank.BundleMenuView;
import org.simpmc.simppay.menu.dialog.BankDialog;
import org.simpmc.simppay.menu.dialog.BundleDialog;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.service.BundleService;
import org.simpmc.simppay.service.CouponService;
import org.simpmc.simppay.service.NetworkSyncService;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.SoundUtil;
import org.simpmc.simppay.util.qrcode.MapQR;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public class BankingCommand implements CommandExecutor, TabCompleter {
    private static final List<Long> DEFAULT_SUGGESTED_AMOUNTS = List.of(10000L, 20000L, 50000L, 100000L, 200000L, 500000L);

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            MessageUtil.sendMessage(sender, "<color:#ff0000>Lệnh này chỉ dành cho người chơi!");
            return true;
        }
        if (!player.hasPermission("simppay.banking")) {
            MessageUtil.sendMessage(player, "<color:#ff0000>Bạn không có quyền sử dụng lệnh này!");
            return true;
        }
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return true;
        }

        if (args.length == 0) {
            openBankGui(player, label, null);
            return true;
        }

        String arg0 = args[0].toLowerCase(Locale.ROOT);
        switch (arg0) {
            case "help", "?", "huongdan" -> {
                org.simpmc.simppay.util.HelpFormatter.sendPlayerHelp(player, label);
                return true;
            }
            case "cancel" -> {
                CancelCommand.execute(player);
                return true;
            }
            case "claim", "nhanqua", "pending" -> {
                SPPlugin plugin = SPPlugin.getInstance();
                if (plugin == null || plugin.getPendingRewardService() == null) {
                    MessageUtil.sendMessage(player, "<color:#ff5555>Hệ thống nhận thưởng chưa sẵn sàng!");
                    return true;
                }
                long waitMs = org.simpmc.simppay.util.CommandRateLimiter.tryAcquire(player.getUniqueId(), "bank:claim", 3_000L);
                if (waitMs > 0L) {
                    long sec = Math.max(1L, (waitMs + 999L) / 1000L);
                    MessageUtil.sendMessage(player, "<yellow>Vui lòng đợi <white>" + sec + " giây <yellow>trước khi bấm nhận quà lại!");
                    return true;
                }
                plugin.getPendingRewardService().tryDeliverForPlayer(player, true);
                return true;
            }
            case "gui" -> {
                MainConfig mainConfig = ConfigManager.getInstance().getConfig(MainConfig.class);
                GuiType target = (mainConfig != null && mainConfig.guiType != null && mainConfig.guiType != GuiType.CHAT)
                        ? mainConfig.guiType
                        : GuiType.AUTO;
                openBankGui(player, label, target);
                return true;
            }
            case "menu" -> {
                openBankGui(player, label, GuiType.MENU);
                return true;
            }
            case "dialog" -> {
                openBankGui(player, label, GuiType.DIALOG);
                return true;
            }
            case "bundle", "goi", "shop" -> {
                if (args.length >= 2) {
                    String sub = args[1].toLowerCase(Locale.ROOT);
                    if ("menu".equals(sub)) {
                        openBundlesGui(player, GuiType.MENU);
                    } else if ("dialog".equals(sub)) {
                        openBundlesGui(player, GuiType.DIALOG);
                    } else {
                        initiateBundlePurchase(player, args[1]);
                    }
                } else {
                    openBundlesGui(player, null);
                }
                return true;
            }
            case "code", "coupon", "ma" -> {
                if (args.length < 2) {
                    SPPlugin plugin = SPPlugin.getInstance();
                    String active = plugin != null && plugin.getCouponService() != null
                            ? plugin.getCouponService().getActiveCode(player.getUniqueId())
                            : null;
                    if (active != null && !active.isBlank()) {
                        MessageUtil.sendMessage(player, "<light_purple>Mã đang áp dụng: <yellow><bold>" + active
                                + "</bold> <gray>(Dùng <white>/" + label + " code clear <gray>để gỡ mã)");
                    } else {
                        MessageUtil.sendMessage(player, "<gray>Cách dùng: <white>/" + label + " code <mã|clear>");
                    }
                    return true;
                }
                applyCouponCode(player, args[1]);
                return true;
            }
            case "gift", "tang" -> {
                if (args.length < 3) {
                    MessageUtil.sendMessage(player, "<gray>Cách dùng: <white>/" + label + " gift <tên_người_nhận> <số_tiền|id_gói>");
                    return true;
                }
                boolean confirmed = args.length >= 4 && "confirm".equalsIgnoreCase(args[3]);
                initiateGiftCommand(player, label, args[1], args[2], confirmed);
                return true;
            }
            case "top", "bxh", "leaderboard" -> {
                org.simpmc.simppay.service.LeaderboardService.Period period = org.simpmc.simppay.service.LeaderboardService.Period.MONTHLY;
                GuiType mode = null;
                for (int i = 1; i < args.length; i++) {
                    String token = args[i].toLowerCase(Locale.ROOT);
                    if ("menu".equals(token)) {
                        mode = GuiType.MENU;
                    } else if ("dialog".equals(token)) {
                        mode = GuiType.DIALOG;
                    } else {
                        period = org.simpmc.simppay.service.LeaderboardService.Period.parse(token);
                    }
                }
                openLeaderboardGui(player, period, mode);
                return true;
            }
            case "pass", "thethang" -> {
                if (args.length >= 2) {
                    String sub = args[1].toLowerCase(Locale.ROOT);
                    if ("claim".equals(sub) || "nhan".equals(sub) || "nhanqua".equals(sub)) {
                        SPPlugin plugin = SPPlugin.getInstance();
                        if (plugin == null || plugin.getMonthlyPassService() == null) {
                            MessageUtil.sendMessage(player, "<color:#ff5555>Hệ thống Thẻ Tháng chưa sẵn sàng!");
                            return true;
                        }
                        long waitMs = org.simpmc.simppay.util.CommandRateLimiter.tryAcquire(player.getUniqueId(), "bank:pass_claim", 3_000L);
                        if (waitMs > 0L) {
                            long sec = Math.max(1L, (waitMs + 999L) / 1000L);
                            MessageUtil.sendMessage(player, "<yellow>Vui lòng đợi <white>" + sec + " giây <yellow>trước khi bấm nhận lại!");
                            return true;
                        }
                        plugin.getMonthlyPassService().handlePlayerClaimCommand(player);
                        return true;
                    } else if ("buy".equals(sub) || "mua".equals(sub) || "giahan".equals(sub)) {
                        initiateMonthlyPassPurchase(player);
                        return true;
                    } else if ("menu".equals(sub)) {
                        openMonthlyPassGui(player, GuiType.MENU);
                        return true;
                    } else if ("dialog".equals(sub)) {
                        openMonthlyPassGui(player, GuiType.DIALOG);
                        return true;
                    }
                }
                openMonthlyPassGui(player, null);
                return true;
            }
            case "thank", "camon" -> {
                if (args.length < 2) {
                    MessageUtil.sendMessage(player, "<gray>Hãy bấm vào nút <yellow>[👏 Cảm ơn] <gray>trong khung chat khi có người nạp lớn!");
                    return true;
                }
                long waitMs = org.simpmc.simppay.util.CommandRateLimiter.tryAcquire(player.getUniqueId(), "bank:thank", 2_000L);
                if (waitMs > 0L) {
                    return true;
                }
                SPPlugin plugin = SPPlugin.getInstance();
                if (plugin != null && plugin.getCelebrationService() != null) {
                    plugin.getCelebrationService().handlePlayerThankCommand(player, args[1]);
                }
                return true;
            }
            default -> {
                initiateDepositFromInput(player, args[0]);
                return true;
            }
        }
    }

    public static void openBankGui(Player player, String label, GuiType explicitMode) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        MainConfig mainConfig = ConfigManager.getInstance().getConfig(MainConfig.class);
        GuiType configured = explicitMode != null
                ? explicitMode
                : (mainConfig != null && mainConfig.guiType != null ? mainConfig.guiType : GuiType.AUTO);

        boolean allowChat = explicitMode == null;
        PaperDialogSupport.ResolvedGuiMode resolved = PaperDialogSupport.resolveForPlayer(player, configured, allowChat);
        switch (resolved) {
            case CHAT -> sendBankUsage(player, label);
            case BEDROCK_FORM -> {
                if (!openBedrockForm(player, "getBankForm")) {
                    plugin.getViewFrame().open(BankMenuView.class, player);
                }
            }
            case DIALOG -> {
                if (!BankDialog.openMainDialog(player)) {
                    plugin.getViewFrame().open(BankMenuView.class, player);
                }
            }
            case MENU -> plugin.getViewFrame().open(BankMenuView.class, player);
        }
    }

    public static void openBundlesGui(Player player, GuiType explicitMode) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getBundleService() == null || !plugin.getBundleService().isEnabled()) {
            MessageUtil.sendMessage(player, "<color:#ff5555>Cửa hàng Gói Nạp hiện đang tạm tắt!");
            return;
        }
        MainConfig mainConfig = ConfigManager.getInstance().getConfig(MainConfig.class);
        GuiType configured = explicitMode != null
                ? explicitMode
                : (mainConfig != null && mainConfig.guiType != null && mainConfig.guiType != GuiType.CHAT
                ? mainConfig.guiType
                : GuiType.AUTO);

        PaperDialogSupport.ResolvedGuiMode resolved = PaperDialogSupport.resolveForPlayer(player, configured, false);
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            plugin.getBundleService().preloadPlayerHistory(player.getUniqueId());
            if (!player.isOnline()) {
                return;
            }
            plugin.getFoliaLib().getScheduler().runAtEntity(player, t -> {
                switch (resolved) {
                    case BEDROCK_FORM -> {
                        if (!openBedrockForm(player, "getBundlesForm")) {
                            plugin.getViewFrame().open(BundleMenuView.class, player);
                        }
                    }
                    case DIALOG -> {
                        if (!BundleDialog.openBundleList(player)) {
                            plugin.getViewFrame().open(BundleMenuView.class, player);
                        }
                    }
                    default -> plugin.getViewFrame().open(BundleMenuView.class, player);
                }
            });
        });
    }

    public static void openLeaderboardGui(
            Player player,
            org.simpmc.simppay.service.LeaderboardService.Period period,
            GuiType explicitMode
    ) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getLeaderboardService() == null) {
            MessageUtil.sendMessage(player, "<color:#ff5555>Bảng xếp hạng nạp tiền chưa sẵn sàng!");
            return;
        }
        MainConfig mainConfig = ConfigManager.getInstance().getConfig(MainConfig.class);
        GuiType configured = explicitMode != null
                ? explicitMode
                : (mainConfig != null && mainConfig.guiType != null && mainConfig.guiType != GuiType.CHAT
                ? mainConfig.guiType
                : GuiType.AUTO);
        PaperDialogSupport.ResolvedGuiMode resolved = PaperDialogSupport.resolveForPlayer(player, configured, false);

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            var snap = plugin.getLeaderboardService().getSnapshot(period);
            if (!player.isOnline()) {
                return;
            }
            plugin.getFoliaLib().getScheduler().runAtEntity(player, t -> {
                switch (resolved) {
                    case BEDROCK_FORM -> {
                        if (!openBedrockTopForm(player, snap)) {
                            org.simpmc.simppay.menu.bank.TopMenuView.openWithSnapshot(player, snap);
                        }
                    }
                    case DIALOG -> {
                        if (!org.simpmc.simppay.menu.dialog.TopDialog.open(player, snap)) {
                            org.simpmc.simppay.menu.bank.TopMenuView.openWithSnapshot(player, snap);
                        }
                    }
                    default -> org.simpmc.simppay.menu.bank.TopMenuView.openWithSnapshot(player, snap);
                }
            });
        });
    }

    public static void openMonthlyPassGui(Player player, GuiType explicitMode) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getMonthlyPassService() == null || !plugin.getMonthlyPassService().isEnabled()) {
            MessageUtil.sendMessage(player, "<color:#ff5555>Hệ thống Thẻ Tháng hiện đang tạm tắt!");
            return;
        }
        MainConfig mainConfig = ConfigManager.getInstance().getConfig(MainConfig.class);
        GuiType configured = explicitMode != null
                ? explicitMode
                : (mainConfig != null && mainConfig.guiType != null && mainConfig.guiType != GuiType.CHAT
                ? mainConfig.guiType
                : GuiType.AUTO);
        PaperDialogSupport.ResolvedGuiMode resolved = PaperDialogSupport.resolveForPlayer(player, configured, false);

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            var status = plugin.getMonthlyPassService().getStatus(player.getUniqueId(), System.currentTimeMillis());
            if (!player.isOnline()) {
                return;
            }
            plugin.getFoliaLib().getScheduler().runAtEntity(player, t -> {
                switch (resolved) {
                    case BEDROCK_FORM -> {
                        if (!openBedrockPassForm(player, status)) {
                            org.simpmc.simppay.menu.bank.PassMenuView.openWithStatus(player, status);
                        }
                    }
                    case DIALOG -> {
                        if (!org.simpmc.simppay.menu.dialog.PassDialog.open(player, status)) {
                            org.simpmc.simppay.menu.bank.PassMenuView.openWithStatus(player, status);
                        }
                    }
                    default -> org.simpmc.simppay.menu.bank.PassMenuView.openWithStatus(player, status);
                }
            });
        });
    }

    public static void initiateMonthlyPassPurchase(Player player) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getMonthlyPassService() == null || !plugin.getMonthlyPassService().isEnabled()) {
            MessageUtil.sendMessage(player, "<color:#ff5555>Hệ thống Thẻ Tháng hiện đang tạm tắt!");
            return;
        }
        dispatchDepositOrder(player, null, null, 0L, null, org.simpmc.simppay.service.MonthlyPassService.DEFAULT_PASS_ID);
    }

    private static boolean openBedrockTopForm(Player player, org.simpmc.simppay.service.LeaderboardService.LeaderboardSnapshot snap) {
        try {
            Class<?> bankFormClass = Class.forName("org.simpmc.simppay.forms.BankForm");
            Object form = bankFormClass.getMethod("getTopForm", Player.class, org.simpmc.simppay.service.LeaderboardService.LeaderboardSnapshot.class)
                    .invoke(null, player, snap);
            Class<?> floodgateUtilClass = Class.forName("org.simpmc.simppay.util.FloodgateUtil");
            floodgateUtilClass.getMethod("sendForm", UUID.class, Object.class).invoke(null, player.getUniqueId(), form);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean openBedrockPassForm(Player player, org.simpmc.simppay.service.MonthlyPassService.PassStatus status) {
        try {
            Class<?> bankFormClass = Class.forName("org.simpmc.simppay.forms.BankForm");
            Object form = bankFormClass.getMethod("getMonthlyPassForm", Player.class, org.simpmc.simppay.service.MonthlyPassService.PassStatus.class)
                    .invoke(null, player, status);
            Class<?> floodgateUtilClass = Class.forName("org.simpmc.simppay.util.FloodgateUtil");
            floodgateUtilClass.getMethod("sendForm", UUID.class, Object.class).invoke(null, player.getUniqueId(), form);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void applyCouponCode(Player player, String rawCode) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (player == null || plugin == null || plugin.getCouponService() == null) {
            return;
        }
        String cleaned = rawCode != null ? rawCode.trim() : "";
        if (cleaned.isEmpty() || "clear".equalsIgnoreCase(cleaned) || "none".equalsIgnoreCase(cleaned) || "off".equalsIgnoreCase(cleaned)) {
            plugin.getCouponService().clearActiveCode(player.getUniqueId());
            MessageUtil.sendMessage(player, "<yellow>Đã gỡ mã khuyến mãi/Creator đang áp dụng.");
            return;
        }

        UUID playerUUID = player.getUniqueId();
        long waitMs = org.simpmc.simppay.util.CommandRateLimiter.tryAcquire(playerUUID, "bank:code", 3_000L);
        if (waitMs > 0L) {
            long sec = Math.max(1L, (waitMs + 999L) / 1000L);
            MessageUtil.sendMessage(player, "<yellow>Vui lòng đợi <white>" + sec + " giây <yellow>trước khi thử nhập mã lại!");
            return;
        }
        String playerName = player.getName();
        String playerIpHash = org.simpmc.simppay.util.IpSecurityUtil.resolveTrackedIpHash(player);
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            CouponService.ValidationResult res = plugin.getCouponService().selectCodeForPlayer(
                    playerUUID, playerName, playerIpHash, cleaned, 0.0, java.time.ZonedDateTime.now());
            if (!res.valid()) {
                MessageUtil.sendMessage(playerUUID, res.errorMessage());
                return;
            }
            StringBuilder msg = new StringBuilder("<green><bold>✔ Đã áp dụng mã <yellow>")
                    .append(res.normalizedCode()).append("<green>!");
            if (res.entry().getBonusPercent() > 0.0) {
                msg.append(" <gray>(Thưởng <yellow>+")
                        .append(BigDecimal.valueOf(res.entry().getBonusPercent()).stripTrailingZeros().toPlainString())
                        .append("% xu<gray>)");
            }
            if (res.entry().getBonusCoins() > 0L) {
                msg.append(" <gray>(+<yellow>").append(res.entry().getBonusCoins()).append(" xu<gray>)");
            }
            if (res.entry().isCreatorCode()) {
                msg.append(" <gray>| Ủng hộ Creator: <aqua>").append(res.entry().getCreatorName());
            }
            if (res.entry().getMinAmount() > 0L) {
                msg.append(" <gray>| Áp dụng đơn từ <white>").append(String.format("%,dđ", res.entry().getMinAmount()));
            }
            MessageUtil.sendMessage(playerUUID, msg.toString());
        });
    }

    private static boolean openBedrockForm(Player player, String methodName) {
        try {
            Class<?> bankFormClass = Class.forName("org.simpmc.simppay.forms.BankForm");
            Object form = bankFormClass.getMethod(methodName, Player.class).invoke(null, player);
            Class<?> floodgateUtilClass = Class.forName("org.simpmc.simppay.util.FloodgateUtil");
            floodgateUtilClass.getMethod("sendForm", UUID.class, Object.class)
                    .invoke(null, player.getUniqueId(), form);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void sendBankUsage(Player player, String label) {
        org.simpmc.simppay.util.HelpFormatter.sendPlayerHelp(player, label);
    }

    public static void initiateDepositFromInput(Player player, String rawAmount) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;

        long amount;
        try {
            amount = Long.parseLong(rawAmount != null ? rawAmount.trim() : "");
        } catch (NumberFormatException e) {
            MessageUtil.sendMessage(player, messageConfig.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
            playSound(player, messageConfig, PaymentStatus.FAILED);
            return;
        }
        initiateDeposit(player, amount);
    }

    public static void initiateDeposit(Player player, long amount) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;
        long configuredMax = bankingConfig != null && bankingConfig.maxBanking > 0L ? bankingConfig.maxBanking : 500_000_000L;
        long maxBanking = Math.max(minBanking, Math.min(500_000_000L, configuredMax));

        if (amount < minBanking || amount > maxBanking) {
            MessageUtil.sendMessage(player, messageConfig.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
            playSound(player, messageConfig, PaymentStatus.FAILED);
            return;
        }
        if (amount % 1000 != 0) {
            MessageUtil.sendMessage(player, messageConfig.mustDivisibleBy1000);
            playSound(player, messageConfig, PaymentStatus.FAILED);
            return;
        }
        dispatchDepositOrder(player, null, null, amount, null);
    }

    public static void initiateBundlePurchase(Player player, String bundleId) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(player)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        if (player == null || plugin == null || plugin.getBundleService() == null) {
            return;
        }
        if (bundleId == null || bundleId.isBlank()) {
            openBundlesGui(player, null);
            return;
        }
        dispatchDepositOrder(player, null, null, 0L, bundleId.trim());
    }

    /**
     * Cracked-server safe friend gifting: validates exact recipient (rejects typos & case collisions),
     * validates amount or bundle, and requires explicit confirmation (Bedrock ModalForm / Native Dialog / clickable chat)
     * before generating a real-money VietQR code.
     */
    public static void initiateGiftCommand(Player sender, String label, String rawRecipient, String amountOrBundle, boolean confirmed) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(sender)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        if (plugin == null || plugin.getDatabaseService() == null) {
            return;
        }
        if (!confirmed) {
            long waitMs = org.simpmc.simppay.util.CommandRateLimiter.tryAcquire(sender.getUniqueId(), "bank:gift", 3_000L);
            if (waitMs > 0L) {
                long sec = Math.max(1L, (waitMs + 999L) / 1000L);
                MessageUtil.sendMessage(sender, "<yellow>Vui lòng đợi <white>" + sec + " giây <yellow>trước khi thực hiện lệnh tặng quà tiếp!");
                return;
            }
        }

        // Determine whether amountOrBundle is a numeric VND deposit or a Bundle ID
        long parsedAmount = 0L;
        String parsedBundleId = null;
        String summaryLabel;
        String cleanTarget = amountOrBundle != null ? amountOrBundle.trim() : "";

        boolean numeric = cleanTarget.matches("\\d+");
        if (numeric) {
            long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;
            long configuredMax = bankingConfig != null && bankingConfig.maxBanking > 0L ? bankingConfig.maxBanking : 500_000_000L;
            long maxBanking = Math.max(minBanking, Math.min(500_000_000L, configuredMax));
            try {
                parsedAmount = Long.parseLong(cleanTarget);
            } catch (NumberFormatException e) {
                MessageUtil.sendMessage(sender, messageConfig.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
                playSound(sender, messageConfig, PaymentStatus.FAILED);
                return;
            }
            if (parsedAmount < minBanking || parsedAmount > maxBanking) {
                MessageUtil.sendMessage(sender, messageConfig.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
                playSound(sender, messageConfig, PaymentStatus.FAILED);
                return;
            }
            if (parsedAmount % 1000 != 0) {
                MessageUtil.sendMessage(sender, messageConfig.mustDivisibleBy1000);
                playSound(sender, messageConfig, PaymentStatus.FAILED);
                return;
            }
            CoinsConfig cc = ConfigManager.getInstance().getConfig(CoinsConfig.class);
            long coins = cc != null ? cc.calculateBankCoins(parsedAmount) : parsedAmount / 1000L;
            summaryLabel = String.format("%,dđ (+%,d xu)", parsedAmount, coins);
        } else {
            if (plugin.getBundleService() == null || !plugin.getBundleService().isEnabled()) {
                MessageUtil.sendMessage(sender, "<color:#ff5555>Số tiền không hợp lệ và Cửa hàng Gói Nạp đang tắt!");
                return;
            }
            org.simpmc.simppay.config.types.BundlesConfig.BundleEntry bundle = plugin.getBundleService().findEnabledBundle(cleanTarget);
            if (bundle == null) {
                MessageUtil.sendMessage(sender, "<color:#ff5555>Không tìm thấy gói nạp <white>" + MessageUtil.escapeUserInput(cleanTarget)
                        + " <color:#ff5555>(hoặc nhập số tiền VND chia hết cho 1.000đ)!");
                playSound(sender, messageConfig, PaymentStatus.FAILED);
                return;
            }
            parsedBundleId = cleanTarget;
            parsedAmount = bundle.getPriceVnd();
            String cleanName = bundle.getDisplayName() != null ? bundle.getDisplayName().replaceAll("<[^>]+>", "") : cleanTarget;
            summaryLabel = cleanName + " (" + String.format("%,dđ", bundle.getPriceVnd()) + ")";
        }

        final long finalGiftAmount = parsedAmount;
        final String finalGiftBundleId = parsedBundleId;
        final String finalSummaryLabel = summaryLabel;
        final String finalLabel = label != null ? label : "bank";
        final String safeRawRecipient = MessageUtil.escapeUserInput(rawRecipient);

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            UUID recipientUuid = null;
            String recipientName = null;

            Player online = org.bukkit.Bukkit.getPlayerExact(rawRecipient);
            if (online != null && online.getName().equals(rawRecipient)) {
                recipientUuid = online.getUniqueId();
                recipientName = online.getName();
            } else {
                org.simpmc.simppay.service.database.PlayerService.PlayerLookupResult lookup =
                        plugin.getDatabaseService().getPlayerService().findByNameOrUuid(rawRecipient);
                if (lookup.ambiguous()) {
                    MessageUtil.sendMessage(sender.getUniqueId(), "<color:#ff5555>CẢNH BÁO TRÙNG TÊN KHÁC HOA/THƯỜNG: Có "
                            + lookup.candidates().size() + " tài khoản trùng với <white>" + safeRawRecipient
                            + "<color:#ff5555>. Hãy gõ ĐÚNG hoa/thường để tránh tặng nhầm nick:");
                    for (org.simpmc.simppay.database.entities.SPPlayer c : lookup.candidates()) {
                        MessageUtil.sendMessage(sender.getUniqueId(), "<gray> - <yellow>" + MessageUtil.escapeUserInput(c.getName()) + " <dark_gray>(" + c.getUuid() + ")");
                    }
                    return;
                }
                if (lookup.player() != null) {
                    recipientUuid = lookup.player().getUuid();
                    recipientName = lookup.player().getName();
                } else if (online != null) {
                    recipientUuid = online.getUniqueId();
                    recipientName = online.getName();
                }
            }

            if (recipientUuid == null || recipientName == null) {
                MessageUtil.sendMessage(sender.getUniqueId(), "<color:#ff5555>Không tìm thấy người chơi <white>" + safeRawRecipient
                        + " <color:#ff5555>trên server! Kiểm tra lại chính tả tên trước khi tặng quà.");
                playSound(sender.getUniqueId(), messageConfig, PaymentStatus.FAILED);
                return;
            }
            if (recipientUuid.equals(sender.getUniqueId())) {
                MessageUtil.sendMessage(sender.getUniqueId(), "<yellow>Bạn không cần tự tặng cho chính mình — hãy dùng <white>/"
                        + finalLabel + " " + MessageUtil.escapeUserInput(cleanTarget) + " <yellow>trực tiếp!");
                return;
            }

            if (confirmed) {
                executeConfirmedGift(sender, recipientUuid, recipientName, finalGiftAmount, finalGiftBundleId);
                return;
            }

            final UUID finalRecipientUuid = recipientUuid;
            final String finalRecipientName = recipientName;
            plugin.getFoliaLib().getScheduler().runAtEntity(sender, entityTask -> {
                if (!sender.isOnline()) {
                    return;
                }
                MainConfig mainConfig = ConfigManager.getInstance().getConfig(MainConfig.class);
                GuiType configured = mainConfig != null && mainConfig.guiType != null ? mainConfig.guiType : GuiType.AUTO;
                PaperDialogSupport.ResolvedGuiMode mode = PaperDialogSupport.resolveForPlayer(sender, configured, false);

                if (mode == PaperDialogSupport.ResolvedGuiMode.BEDROCK_FORM) {
                    try {
                        Class<?> bankFormClass = Class.forName("org.simpmc.simppay.forms.BankForm");
                        Object modal = bankFormClass.getMethod(
                                "getGiftConfirmForm", Player.class, UUID.class, String.class, long.class, String.class, String.class)
                                .invoke(null, sender, finalRecipientUuid, finalRecipientName, finalGiftAmount, finalGiftBundleId, finalSummaryLabel);
                        Class<?> floodgateUtilClass = Class.forName("org.simpmc.simppay.util.FloodgateUtil");
                        floodgateUtilClass.getMethod("sendForm", UUID.class, Object.class)
                                .invoke(null, sender.getUniqueId(), modal);
                        return;
                    } catch (Throwable ignored) {
                    }
                }
                if (mode == PaperDialogSupport.ResolvedGuiMode.DIALOG
                        && BankDialog.openGiftConfirmDialog(sender, finalRecipientUuid, finalRecipientName, finalGiftAmount, finalGiftBundleId, finalSummaryLabel)) {
                    return;
                }
                String safeRecipient = MessageUtil.escapeUserInput(finalRecipientName);
                String safeTarget = MessageUtil.escapeUserInput(cleanTarget);
                String confirmCmd = "/" + finalLabel + " gift " + finalRecipientName + " " + cleanTarget + " confirm";
                MessageUtil.sendMessage(sender, "<gold><bold>🎁 XÁC NHẬN TẶNG QUÀ NẠP TIỀN:</bold>");
                MessageUtil.sendMessage(sender, "<gray> • Người nhận: <yellow><bold>" + safeRecipient + "</bold> <dark_gray>(" + finalRecipientUuid + ")");
                MessageUtil.sendMessage(sender, "<gray> • Nội dung tặng: <green><bold>" + finalSummaryLabel);
                MessageUtil.sendMessage(sender, "<green><bold><click:run_command:'" + confirmCmd
                        + "'><hover:show_text:'<green>Bấm để xác nhận tạo mã VietQR tặng " + safeRecipient
                        + "'>[✔ BẤM ĐÂY ĐỂ XÁC NHẬN TẠO MÃ VIETQR]</hover></click></bold> <gray>(hoặc gõ <white>/" + finalLabel + " gift " + safeRecipient + " " + safeTarget + " confirm<gray>)");
            });
        });
    }

    public static void executeConfirmedGift(Player buyer, UUID recipientUuid, String recipientName, long amountVnd, String bundleId) {
        if (!org.simpmc.simppay.hook.AuthGuardHook.ensureAuthenticated(buyer)) {
            return;
        }
        if (buyer == null || recipientUuid == null || recipientUuid.equals(buyer.getUniqueId())) {
            return;
        }
        dispatchDepositOrder(buyer, recipientUuid, recipientName, bundleId != null ? 0L : amountVnd, bundleId);
    }

    private static void dispatchDepositOrder(
            Player buyer,
            UUID giftRecipientUUID,
            String giftRecipientName,
            long rawAmount,
            String requestedBundleId
    ) {
        dispatchDepositOrder(buyer, giftRecipientUUID, giftRecipientName, rawAmount, requestedBundleId, null);
    }

    private static void dispatchDepositOrder(
            Player buyer,
            UUID giftRecipientUUID,
            String giftRecipientName,
            long rawAmount,
            String requestedBundleId,
            String requestedPassId
    ) {
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        UUID buyerUUID = buyer.getUniqueId();
        String buyerName = buyer.getName();
        String buyerIpHash = org.simpmc.simppay.util.IpSecurityUtil.resolveTrackedIpHash(buyer);
        boolean isGift = giftRecipientUUID != null && !giftRecipientUUID.equals(buyerUUID);
        UUID beneficiaryUUID = isGift ? giftRecipientUUID : buyerUUID;

        // If player already has an active session, re-show their QR/Bedrock form immediately without rate-limiting
        if (plugin.getPaymentService().getPlayerBankingSessionPayment().containsKey(buyerUUID)) {
            MessageUtil.sendMessage(buyer, messageConfig.existBankingSession);
            byte[] qrMap = plugin.getPaymentService().getPlayerBankQRCode().get(buyerUUID);
            if (qrMap != null) {
                MapQR.sendPacketQRMap(qrMap, buyer);
            }
            org.simpmc.simppay.handler.banking.data.BankingData activeData =
                    plugin.getPaymentService().getPlayerActiveBankingData().get(buyerUUID);
            if (activeData != null && plugin.isFloodgateEnabled()) {
                org.simpmc.simppay.listener.internal.player.BankPromptListener
                        .openBedrockTransferFormIfApplicable(plugin, buyer, activeData);
            }
            return;
        }

        // Anti-spam / Gateway API protection: 5s cooldown between NEW VietQR order creations per player
        long waitMs = org.simpmc.simppay.util.CommandRateLimiter.tryAcquire(buyerUUID, "bank:create", 5_000L);
        if (waitMs > 0L) {
            long sec = Math.max(1L, (waitMs + 999L) / 1000L);
            MessageUtil.sendMessage(buyer, "<yellow>Vui lòng đợi <white>" + sec + " giây <yellow>trước khi tạo mã VietQR mới!");
            return;
        }

        UUID paymentUUID = UUID.randomUUID();
        UUID existingSession = plugin.getPaymentService().getPlayerBankingSessionPayment().putIfAbsent(buyerUUID, paymentUUID);
        if (existingSession != null) {
            MessageUtil.sendMessage(buyer, messageConfig.existBankingSession);
            byte[] qrMap = plugin.getPaymentService().getPlayerBankQRCode().get(buyerUUID);
            if (qrMap != null) {
                MapQR.sendPacketQRMap(qrMap, buyer);
            }
            org.simpmc.simppay.handler.banking.data.BankingData activeData =
                    plugin.getPaymentService().getPlayerActiveBankingData().get(buyerUUID);
            if (activeData != null && plugin.isFloodgateEnabled()) {
                org.simpmc.simppay.listener.internal.player.BankPromptListener
                        .openBedrockTransferFormIfApplicable(plugin, buyer, activeData);
            }
            return;
        }

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            long finalAmount = rawAmount;
            String resolvedBundleId = null;
            String resolvedPassId = null;

            // 1a. Validate Monthly Pass eligibility off main thread
            if (requestedPassId != null && !requestedPassId.isBlank()) {
                org.simpmc.simppay.service.MonthlyPassService passService = plugin.getMonthlyPassService();
                if (passService == null || !passService.isEnabled() || passService.getConfig() == null) {
                    releaseLocalOnly(plugin, buyerUUID, paymentUUID);
                    MessageUtil.sendMessage(buyerUUID, "<color:#ff5555>Hệ thống Thẻ Tháng hiện đang tạm tắt!");
                    return;
                }
                var check = passService.checkPurchaseAllowed(beneficiaryUUID, buyerIpHash, System.currentTimeMillis());
                if (!check.allowed()) {
                    releaseLocalOnly(plugin, buyerUUID, paymentUUID);
                    MessageUtil.sendMessage(buyerUUID, check.errorMessage());
                    playSound(buyerUUID, messageConfig, PaymentStatus.FAILED);
                    return;
                }
                resolvedPassId = requestedPassId.trim();
                finalAmount = passService.getConfig().priceVnd;
            }
            // 1b. Validate bundle eligibility off main thread (checks recipient per-player limit & buyer per-IP limit)
            else if (requestedBundleId != null && !requestedBundleId.isBlank()) {
                BundleService bundleService = plugin.getBundleService();
                if (bundleService == null) {
                    releaseLocalOnly(plugin, buyerUUID, paymentUUID);
                    MessageUtil.sendMessage(buyerUUID, "<color:#ff5555>Cửa hàng Gói Nạp chưa sẵn sàng!");
                    return;
                }
                BundleService.BundleCheckResult check = bundleService.checkPurchaseAllowed(
                        beneficiaryUUID, buyerIpHash, requestedBundleId, System.currentTimeMillis());
                if (!check.allowed()) {
                    releaseLocalOnly(plugin, buyerUUID, paymentUUID);
                    MessageUtil.sendMessage(buyerUUID, check.errorMessage());
                    playSound(buyerUUID, messageConfig, PaymentStatus.FAILED);
                    return;
                }
                resolvedBundleId = check.bundleId();
                finalAmount = check.bundle().getPriceVnd();
            }

            // 2. Acquire cross-server distributed session lock on BUYER (if multi-server sync is enabled)
            NetworkSyncService syncService = plugin.getNetworkSyncService();
            if (syncService != null && syncService.isEnabled()) {
                NetworkSyncService.LockResult lockRes = syncService.tryAcquireBankingLock(buyerUUID, paymentUUID);
                if (!lockRes.acquired()) {
                    releaseLocalOnly(plugin, buyerUUID, paymentUUID);
                    NetworkSyncConfig syncCfg = ConfigManager.getInstance().getConfig(NetworkSyncConfig.class);
                    String lockMsg = (syncCfg != null && syncCfg.lockedOnOtherServerMessage != null && !syncCfg.lockedOnOtherServerMessage.isBlank())
                            ? syncCfg.lockedOnOtherServerMessage.replace("{server}", lockRes.ownerServerId())
                            : "<color:#ff5555>Bạn đang có phiên nạp VietQR chờ thanh toán tại cụm <yellow>" + lockRes.ownerServerId() + "<color:#ff5555>!";
                    MessageUtil.sendMessage(buyerUUID, lockMsg);
                    playSound(buyerUUID, messageConfig, PaymentStatus.FAILED);
                    return;
                }
            }

            // 3. Snapshot validated active coupon/creator code onto BankingDetail (if eligible for finalAmount & IP)
            String attachedCoupon = null;
            if (plugin.getCouponService() != null) {
                String candidateCode = plugin.getCouponService().getActiveCode(buyerUUID);
                if (candidateCode != null && !candidateCode.isBlank()) {
                    CouponService.ValidationResult vr = plugin.getCouponService().validate(
                            beneficiaryUUID, buyerName, buyerIpHash, candidateCode, finalAmount, java.time.ZonedDateTime.now());
                    if (vr.valid()) {
                        attachedCoupon = vr.normalizedCode();
                    } else {
                        MessageUtil.sendMessage(buyerUUID, "<yellow>Lưu ý: Mã <white>" + candidateCode
                                + " <yellow>chưa đủ điều kiện cho đơn này (" + vr.errorMessage() + "<yellow>) — tiếp tục nạp không dùng mã.");
                    }
                }
            }

            BankingDetail detail = BankingDetail.builder()
                    .amount(finalAmount)
                    .couponCode(attachedCoupon)
                    .bundleId(resolvedBundleId)
                    .passId(resolvedPassId)
                    .giftSenderUUID(isGift ? buyerUUID : null)
                    .giftSenderName(isGift ? buyerName : null)
                    .build();

            Payment payment = new Payment(paymentUUID, beneficiaryUUID, detail);
            PaymentStatus status = plugin.getPaymentService().sendBank(payment);

            if (status == PaymentStatus.CANCELLED) {
                releaseAllLocks(plugin, buyerUUID, paymentUUID);
                plugin.getPaymentService().getPlayerBankQRCode().remove(buyerUUID);
                plugin.getPaymentService().getPlayerActiveBankingData().remove(buyerUUID);
                MessageUtil.sendMessage(buyerUUID, messageConfig.cancelBanking);
                return;
            }
            if (status == PaymentStatus.EXIST) {
                plugin.getPaymentService().consumePendingCancel(paymentUUID);
                releaseAllLocks(plugin, buyerUUID, paymentUUID);
                MessageUtil.sendMessage(buyerUUID, messageConfig.unknownErrror);
                playSound(buyerUUID, messageConfig, PaymentStatus.FAILED);
                return;
            }
            if (status != PaymentStatus.PENDING) {
                plugin.getPaymentService().consumePendingCancel(paymentUUID);
                releaseAllLocks(plugin, buyerUUID, paymentUUID);
                MessageUtil.sendMessage(buyerUUID, messageConfig.unknownErrror);
                playSound(buyerUUID, messageConfig, PaymentStatus.FAILED);
                return;
            }

            if (isGift) {
                MessageUtil.sendMessage(buyerUUID, "<gold><bold>🎁 Đang tạo mã VietQR tặng cho <yellow>"
                        + (giftRecipientName != null ? giftRecipientName : beneficiaryUUID)
                        + " <gray>(<green>" + String.format("%,dđ", finalAmount) + "<gray>)!");
            } else if (resolvedPassId != null) {
                MessageUtil.sendMessage(buyerUUID, "<#FBBF24><bold>🌟 Đang tạo mã VietQR mua/gia hạn Thẻ Tháng VIP</bold> <gray>(<#34D399>"
                        + String.format("%,dđ", finalAmount) + "<gray>)!");
            }
        });
    }

    private static void releaseLocalOnly(SPPlugin plugin, UUID playerUUID, UUID paymentUUID) {
        plugin.getPaymentService().getPlayerBankingSessionPayment().remove(playerUUID, paymentUUID);
    }

    private static void releaseAllLocks(SPPlugin plugin, UUID playerUUID, UUID paymentUUID) {
        plugin.getPaymentService().getPlayerBankingSessionPayment().remove(playerUUID, paymentUUID);
        if (plugin.getNetworkSyncService() != null) {
            plugin.getNetworkSyncService().releaseBankingLock(playerUUID, paymentUUID);
        }
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        BankingConfig bankingConfig = ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(BankingConfig.class)
                : null;
        if (args.length == 2) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            String prefix = args[1].toLowerCase(Locale.ROOT);
            if ("bundle".equals(sub) || "goi".equals(sub) || "shop".equals(sub)) {
                List<String> out = new ArrayList<>();
                out.add("menu");
                out.add("dialog");
                SPPlugin plugin = SPPlugin.getInstance();
                if (plugin != null && plugin.getBundleService() != null) {
                    out.addAll(plugin.getBundleService().getEnabledBundles().keySet());
                }
                return out.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
            }
            if ("top".equals(sub) || "bxh".equals(sub) || "leaderboard".equals(sub)) {
                return List.of("month", "week", "day", "all", "menu", "dialog").stream()
                        .filter(s -> s.startsWith(prefix)).toList();
            }
            if ("pass".equals(sub) || "thethang".equals(sub)) {
                return List.of("claim", "buy", "menu", "dialog").stream()
                        .filter(s -> s.startsWith(prefix)).toList();
            }
            if ("code".equals(sub) || "coupon".equals(sub) || "ma".equals(sub)) {
                return List.of("clear").stream().filter(s -> s.startsWith(prefix)).toList();
            }
            if ("gift".equals(sub) || "tang".equals(sub)) {
                List<String> names = new ArrayList<>();
                for (Player online : org.bukkit.Bukkit.getOnlinePlayers()) {
                    if (!(sender instanceof Player p) || !p.getUniqueId().equals(online.getUniqueId())) {
                        names.add(online.getName());
                    }
                }
                return names.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
            }
        }
        if (args.length == 3) {
            String sub = args[0].toLowerCase(Locale.ROOT);
            if ("gift".equals(sub) || "tang".equals(sub)) {
                String prefix = args[2].toLowerCase(Locale.ROOT);
                List<String> opts = new ArrayList<>();
                SPPlugin plugin = SPPlugin.getInstance();
                if (plugin != null && plugin.getBundleService() != null && plugin.getBundleService().isEnabled()) {
                    opts.addAll(plugin.getBundleService().getEnabledBundles().keySet());
                }
                List<Long> amounts = (bankingConfig != null && bankingConfig.suggestedAmounts != null && !bankingConfig.suggestedAmounts.isEmpty())
                        ? bankingConfig.suggestedAmounts
                        : DEFAULT_SUGGESTED_AMOUNTS;
                for (Long amt : amounts) {
                    if (amt != null && amt >= 1000L) {
                        opts.add(String.valueOf(amt));
                    }
                }
                return opts.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
            }
        }
        return suggest(args, bankingConfig != null ? bankingConfig.suggestedAmounts : null);
    }

    public static List<String> suggest(String[] args) {
        return suggest(args, DEFAULT_SUGGESTED_AMOUNTS);
    }

    public static List<String> suggest(String[] args, List<Long> suggestedAmounts) {
        if (args.length == 1) {
            String lower = args[0] == null ? "" : args[0].toLowerCase(Locale.ROOT);
            List<Long> amounts = (suggestedAmounts != null && !suggestedAmounts.isEmpty())
                    ? suggestedAmounts
                    : DEFAULT_SUGGESTED_AMOUNTS;
            List<String> candidates = new ArrayList<>(amounts.size() + 10);
            candidates.add("menu");
            candidates.add("dialog");
            candidates.add("goi");
            candidates.add("pass");
            candidates.add("top");
            candidates.add("code");
            candidates.add("gift");
            candidates.add("claim");
            candidates.add("cancel");
            candidates.add("help");
            for (Long amt : amounts) {
                if (amt != null && amt >= 1000L) {
                    candidates.add(String.valueOf(amt));
                }
            }
            return candidates.stream()
                    .filter(s -> s.toLowerCase(Locale.ROOT).startsWith(lower))
                    .toList();
        }
        return Collections.emptyList();
    }

    private static void playSound(Player player, MessageConfig config, PaymentStatus status) {
        if (player == null) {
            return;
        }
        playSound(player.getUniqueId(), config, status);
    }

    private static void playSound(UUID playerUUID, MessageConfig config, PaymentStatus status) {
        if (config == null || config.soundEffect == null) {
            return;
        }
        SoundConfig sound = config.soundEffect.get(status);
        if (sound != null && sound.toSound() != null) {
            SoundUtil.sendSound(playerUUID, sound.toSound());
        }
    }
}
