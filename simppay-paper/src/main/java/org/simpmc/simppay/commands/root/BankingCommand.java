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
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);
        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;
        double rate = coinsConfig != null ? coinsConfig.getEffectiveBankRatePer1000() : 1.0;
        String rateStr = BigDecimal.valueOf(rate).stripTrailingZeros().toPlainString();
        String template = messageConfig != null && messageConfig.bankUsageInfo != null && !messageConfig.bankUsageInfo.isBlank()
                ? messageConfig.bankUsageInfo
                : "<color:#E7EE88>Cách nạp VietQR: <white>/<label> <số tiền|menu|dialog|goi|code|claim|cancel> <gray>(Tối thiểu <white><min>đ<gray>, tỷ lệ: <green>1.000đ = <rate> xu<gray>)";
        String usage = template
                .replace("<label>", label != null ? label : "bank")
                .replace("<min>", String.format("%,d", minBanking))
                .replace("<rate>", rateStr);
        MessageUtil.sendMessage(player, usage);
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
        dispatchDepositOrder(player, amount, null);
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
        dispatchDepositOrder(player, 0L, bundleId.trim());
    }

    private static void dispatchDepositOrder(Player player, long rawAmount, String requestedBundleId) {
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        UUID playerUUID = player.getUniqueId();
        String playerName = player.getName();
        String playerIpHash = org.simpmc.simppay.util.IpSecurityUtil.resolveTrackedIpHash(player);
        UUID paymentUUID = UUID.randomUUID();

        UUID existingSession = plugin.getPaymentService().getPlayerBankingSessionPayment().putIfAbsent(playerUUID, paymentUUID);
        if (existingSession != null) {
            MessageUtil.sendMessage(player, messageConfig.existBankingSession);
            byte[] qrMap = plugin.getPaymentService().getPlayerBankQRCode().get(playerUUID);
            if (qrMap != null) {
                MapQR.sendPacketQRMap(qrMap, player);
            }
            return;
        }

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            long finalAmount = rawAmount;
            String resolvedBundleId = null;

            // 1. Validate bundle eligibility off main thread (checks DB per-player & per-IP limits)
            if (requestedBundleId != null && !requestedBundleId.isBlank()) {
                BundleService bundleService = plugin.getBundleService();
                if (bundleService == null) {
                    releaseLocalOnly(plugin, playerUUID, paymentUUID);
                    MessageUtil.sendMessage(playerUUID, "<color:#ff5555>Cửa hàng Gói Nạp chưa sẵn sàng!");
                    return;
                }
                BundleService.BundleCheckResult check = bundleService.checkPurchaseAllowed(
                        playerUUID, playerIpHash, requestedBundleId, System.currentTimeMillis());
                if (!check.allowed()) {
                    releaseLocalOnly(plugin, playerUUID, paymentUUID);
                    MessageUtil.sendMessage(playerUUID, check.errorMessage());
                    playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
                    return;
                }
                resolvedBundleId = check.bundleId();
                finalAmount = check.bundle().getPriceVnd();
            }

            // 2. Acquire cross-server distributed session lock (if multi-server sync is enabled)
            NetworkSyncService syncService = plugin.getNetworkSyncService();
            if (syncService != null && syncService.isEnabled()) {
                NetworkSyncService.LockResult lockRes = syncService.tryAcquireBankingLock(playerUUID, paymentUUID);
                if (!lockRes.acquired()) {
                    releaseLocalOnly(plugin, playerUUID, paymentUUID);
                    NetworkSyncConfig syncCfg = ConfigManager.getInstance().getConfig(NetworkSyncConfig.class);
                    String lockMsg = (syncCfg != null && syncCfg.lockedOnOtherServerMessage != null && !syncCfg.lockedOnOtherServerMessage.isBlank())
                            ? syncCfg.lockedOnOtherServerMessage.replace("{server}", lockRes.ownerServerId())
                            : "<color:#ff5555>Bạn đang có phiên nạp VietQR chờ thanh toán tại cụm <yellow>" + lockRes.ownerServerId() + "<color:#ff5555>!";
                    MessageUtil.sendMessage(playerUUID, lockMsg);
                    playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
                    return;
                }
            }

            // 3. Snapshot validated active coupon/creator code onto BankingDetail (if eligible for finalAmount & IP)
            String attachedCoupon = null;
            if (plugin.getCouponService() != null) {
                String candidateCode = plugin.getCouponService().getActiveCode(playerUUID);
                if (candidateCode != null && !candidateCode.isBlank()) {
                    CouponService.ValidationResult vr = plugin.getCouponService().validate(
                            playerUUID, playerName, playerIpHash, candidateCode, finalAmount, java.time.ZonedDateTime.now());
                    if (vr.valid()) {
                        attachedCoupon = vr.normalizedCode();
                    } else {
                        MessageUtil.sendMessage(playerUUID, "<yellow>Lưu ý: Mã <white>" + candidateCode
                                + " <yellow>chưa đủ điều kiện cho đơn này (" + vr.errorMessage() + "<yellow>) — tiếp tục nạp không dùng mã.");
                    }
                }
            }

            BankingDetail detail = BankingDetail.builder()
                    .amount(finalAmount)
                    .couponCode(attachedCoupon)
                    .bundleId(resolvedBundleId)
                    .build();

            Payment payment = new Payment(paymentUUID, playerUUID, detail);
            PaymentStatus status = plugin.getPaymentService().sendBank(payment);

            if (status == PaymentStatus.CANCELLED) {
                releaseAllLocks(plugin, playerUUID, paymentUUID);
                plugin.getPaymentService().getPlayerBankQRCode().remove(playerUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.cancelBanking);
                return;
            }
            if (status == PaymentStatus.EXIST) {
                plugin.getPaymentService().consumePendingCancel(paymentUUID);
                releaseAllLocks(plugin, playerUUID, paymentUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.unknownErrror);
                playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
                return;
            }
            if (status != PaymentStatus.PENDING) {
                plugin.getPaymentService().consumePendingCancel(paymentUUID);
                releaseAllLocks(plugin, playerUUID, paymentUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.unknownErrror);
                playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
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
            if ("code".equals(sub) || "coupon".equals(sub) || "ma".equals(sub)) {
                return List.of("clear").stream().filter(s -> s.startsWith(prefix)).toList();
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
            List<String> candidates = new ArrayList<>(amounts.size() + 6);
            candidates.add("menu");
            candidates.add("dialog");
            candidates.add("goi");
            candidates.add("code");
            candidates.add("claim");
            candidates.add("cancel");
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
