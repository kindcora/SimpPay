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
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.menu.bank.BankMenuView;
import org.simpmc.simppay.menu.dialog.BankDialog;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.PaymentDetail;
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
            default -> {
                initiateDepositFromInput(player, args[0]);
                return true;
            }
        }
    }

    public static void openBankGui(Player player, String label, GuiType explicitMode) {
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
                if (!openBedrockBankForm(player)) {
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

    private static boolean openBedrockBankForm(Player player) {
        try {
            Class<?> bankFormClass = Class.forName("org.simpmc.simppay.forms.BankForm");
            Object form = bankFormClass.getMethod("getBankForm", Player.class).invoke(null, player);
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
                : "<color:#E7EE88>Cách nạp VietQR: <white>/<label> <số tiền|menu|dialog|cancel> <gray>(Tối thiểu <white><min>đ<gray>, tỷ lệ: <green>1.000đ = <rate> xu<gray>)";
        String usage = template
                .replace("<label>", label != null ? label : "bank")
                .replace("<min>", String.format("%,d", minBanking))
                .replace("<rate>", rateStr);
        MessageUtil.sendMessage(player, usage);
    }

    public static void initiateDepositFromInput(Player player, String rawAmount) {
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
        MessageConfig messageConfig = ConfigManager.getInstance().getConfig(MessageConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;
        long configuredMax = bankingConfig != null && bankingConfig.maxBanking > 0L ? bankingConfig.maxBanking : 500_000_000L;
        long maxBanking = Math.max(minBanking, Math.min(500_000_000L, configuredMax));

        // check valid amount range (Napas247 single-transfer ceiling 500M VND, safe from int overflow)
        if (amount < minBanking || amount > maxBanking) {
            MessageUtil.sendMessage(player, messageConfig.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
            playSound(player, messageConfig, PaymentStatus.FAILED);
            return;
        }
        // amount must be divisible by 1000
        if (amount % 1000 != 0) {
            MessageUtil.sendMessage(player, messageConfig.mustDivisibleBy1000);
            playSound(player, messageConfig, PaymentStatus.FAILED);
            return;
        }

        SPPlugin plugin = SPPlugin.getInstance();
        UUID playerUUID = player.getUniqueId();
        UUID paymentUUID = UUID.randomUUID(); // payment uuid is randomized
        UUID existingSession = plugin.getPaymentService().getPlayerBankingSessionPayment().putIfAbsent(playerUUID, paymentUUID);
        if (existingSession != null) {
            // resend qr map if player is in banking session
            MessageUtil.sendMessage(player, messageConfig.existBankingSession);
            byte[] qrMap = plugin.getPaymentService().getPlayerBankQRCode().get(playerUUID);
            if (qrMap != null) {
                MapQR.sendPacketQRMap(qrMap, player);
            }
            return;
        }

        PaymentDetail detail = BankingDetail.builder()
                .amount(amount)
                .build();

        Payment payment = new Payment(paymentUUID, playerUUID, detail);

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            PaymentStatus status = plugin.getPaymentService().sendBank(payment);
            if (status == PaymentStatus.CANCELLED) {
                plugin.getPaymentService().getPlayerBankingSessionPayment().remove(playerUUID, paymentUUID);
                plugin.getPaymentService().getPlayerBankQRCode().remove(playerUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.cancelBanking);
                return;
            }
            if (status == PaymentStatus.EXIST) {
                plugin.getPaymentService().consumePendingCancel(paymentUUID);
                plugin.getPaymentService().getPlayerBankingSessionPayment().remove(playerUUID, paymentUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.unknownErrror);
                playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
                return;
            }
            if (status != PaymentStatus.PENDING) {
                plugin.getPaymentService().consumePendingCancel(paymentUUID);
                plugin.getPaymentService().getPlayerBankingSessionPayment().remove(playerUUID, paymentUUID);
                MessageUtil.sendMessage(playerUUID, messageConfig.unknownErrror);
                playSound(playerUUID, messageConfig, PaymentStatus.FAILED);
            }
        });
    }

    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String alias, @NotNull String[] args) {
        BankingConfig bankingConfig = ConfigManager.getInstance() != null
                ? ConfigManager.getInstance().getConfig(BankingConfig.class)
                : null;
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
            List<String> candidates = new ArrayList<>(amounts.size() + 3);
            candidates.add("menu");
            candidates.add("dialog");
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
        if (config == null || config.soundEffect == null) {
            return;
        }
        SoundConfig sound = config.soundEffect.get(status);
        if (sound != null) {
            SoundUtil.sendSound(player, sound.toSound());
        }
    }

    private static void playSound(UUID playerUUID, MessageConfig config, PaymentStatus status) {
        if (config == null || config.soundEffect == null) {
            return;
        }
        SoundConfig sound = config.soundEffect.get(status);
        if (sound != null) {
            SoundUtil.sendSound(playerUUID, sound.toSound());
        }
    }
}
