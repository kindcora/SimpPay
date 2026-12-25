package org.simpmc.simppay.listener.internal.player;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.data.PaymentType;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.event.PaymentFailedEvent;
import org.simpmc.simppay.event.PaymentQueueSuccessEvent;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.service.BundleService;
import org.simpmc.simppay.service.CouponService;
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.SoundUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// Handles all payment success/failure player effects, coin granting, bundle fulfillment,
// coupon/creator redemption, Discord receipts, and cross-server sync.
public class SuccessHandlingListener implements Listener {
    private final Set<UUID> settledPayments = ConcurrentHashMap.newKeySet();

    public SuccessHandlingListener(SPPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @EventHandler
    public void removeCaching(PaymentSuccessEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();

        plugin.getPaymentService().getPayments().remove(event.getPayment().getPaymentID());

        if (event.getPaymentType() == PaymentType.CARD) {
            plugin.getPaymentService().releaseCardSession(event.getPayment());
        } else if (event.getPaymentType() == PaymentType.BANKING) {
            plugin.getPaymentService().clearPlayerBankCache(event.getPlayerUUID(), event.getPaymentID());
            if (plugin.getNetworkSyncService() != null) {
                plugin.getFoliaLib().getScheduler().runAsync(task ->
                        plugin.getNetworkSyncService().releaseBankingLock(event.getPlayerUUID(), event.getPaymentID()));
            }
            Player player = Bukkit.getPlayer(event.getPlayerUUID());
            if (player != null) {
                plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> player.updateInventory());
            }
        }
    }

    @EventHandler
    public void handlePaymentFailed(PaymentFailedEvent event) {
        SPPlugin plugin = SPPlugin.getInstance();
        MessageConfig config = ConfigManager.getInstance().getConfig(MessageConfig.class);

        plugin.getPaymentService().getPayments().remove(event.getPaymentID());

        if (event.getPaymentType() == PaymentType.BANKING) {
            plugin.getPaymentService().clearPlayerBankCache(event.getPlayerUUID(), event.getPaymentID());
            if (plugin.getNetworkSyncService() != null) {
                plugin.getFoliaLib().getScheduler().runAsync(task ->
                        plugin.getNetworkSyncService().releaseBankingLock(event.getPlayerUUID(), event.getPaymentID()));
            }
            Player player = Bukkit.getPlayer(event.getPlayerUUID());
            if (player != null) {
                plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> player.updateInventory());
            }
            if (config != null) {
                MessageUtil.sendMessage(event.getPlayerUUID(), config.cancelBanking);
                playConfiguredSound(event.getPlayerUUID(), config, PaymentStatus.FAILED);
            }
        } else if (event.getPaymentType() == PaymentType.CARD) {
            plugin.getPaymentService().releaseCardSession(event.getPayment());
            if (config != null) {
                MessageUtil.sendMessage(event.getPlayerUUID(), config.failedCard);
                playConfiguredSound(event.getPlayerUUID(), config, PaymentStatus.FAILED);
            }
        }
    }

    @EventHandler
    public void notifyPlayer(PaymentSuccessEvent event) {
        MessageConfig config = ConfigManager.getInstance().getConfig(MessageConfig.class);
        if (config == null) {
            return;
        }
        String formattedAmount = String.format("%,.0f", event.getAmount());
        if (event.getPaymentType() == PaymentType.CARD) {
            if (event.isWrongPrice()) {
                MessageUtil.sendMessage(event.getPlayerUUID(), config.wrongPriceCard.replace("<amount>", formattedAmount));
            } else {
                MessageUtil.sendMessage(event.getPlayerUUID(), config.successPayment.replace("<amount>", formattedAmount));
            }
            playConfiguredSound(event.getPlayerUUID(), config, PaymentStatus.SUCCESS);
        }
        if (event.getPaymentType() == PaymentType.BANKING) {
            MessageUtil.sendMessage(event.getPlayerUUID(), config.successPayment.replace("<amount>", formattedAmount));
            playConfiguredSound(event.getPlayerUUID(), config, PaymentStatus.SUCCESS);
        }
    }

    /**
     * Unified, single-pass, idempotent async settlement pipeline per paymentID:
     * resolves coins + bundle fulfillment + coupon/creator redemption (off main thread for DB safety),
     * credits coins, dispatches console commands on global scheduler, sends Discord receipt,
     * and publishes multi-server Redis sync event.
     */
    @EventHandler
    public void settlePayment(PaymentSuccessEvent event) {
        UUID paymentID = event.getPaymentID();
        if (paymentID == null || !settledPayments.add(paymentID)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        UUID playerUUID = event.getPlayerUUID();
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);
        if (coinsConfig == null || event.getPaymentDetail() == null) {
            return;
        }

        OfflinePlayer targetPlayer = Bukkit.getPlayer(playerUUID);
        if (targetPlayer == null) {
            targetPlayer = Bukkit.getOfflinePlayer(playerUUID);
        }
        OfflinePlayer finalTarget = targetPlayer;
        String playerName = finalTarget.getName() != null ? finalTarget.getName() : playerUUID.toString();
        String refID = event.getPaymentDetail().getRefID();

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            long baseCoins = 0L;
            long couponBonusCoins = 0L;
            List<String> commandsToRun = new ArrayList<>();
            String appliedBundleId = null;
            String appliedBundleName = "";
            String appliedCouponCode = null;
            String appliedCreator = null;

            String playerIpHash = null;
            if (finalTarget instanceof Player onlinePlayer) {
                playerIpHash = org.simpmc.simppay.util.IpSecurityUtil.resolveTrackedIpHash(onlinePlayer);
            }
            if (playerIpHash == null && plugin.getDatabaseService() != null && plugin.getDatabaseService().getPlayerService() != null) {
                org.simpmc.simppay.database.entities.SPPlayer dbPlayer =
                        plugin.getDatabaseService().getPlayerService().findByUuid(playerUUID);
                if (dbPlayer != null) {
                    playerIpHash = dbPlayer.getLastIpHash();
                }
            }

            if (event.getPaymentType() == PaymentType.CARD && event.getPaymentDetail() instanceof CardDetail cardDetail) {
                CardPrice price = cardDetail.getPrice();
                baseCoins = coinsConfig.calculateCardCoins(price);
                if (price != null && coinsConfig.cardToCommands != null) {
                    List<String> cardCmds = coinsConfig.cardToCommands.get(price);
                    if (cardCmds != null) {
                        for (String cmd : cardCmds) {
                            if (cmd != null && !cmd.isBlank()) {
                                commandsToRun.add(cmd);
                            }
                        }
                    }
                }
            } else if (event.getPaymentType() == PaymentType.BANKING && event.getPaymentDetail() instanceof BankingDetail bankDetail) {
                double paidAmount = bankDetail.getAmount();
                String requestedBundleId = bankDetail.getBundleId();
                boolean fulfilledBundle = false;

                if (requestedBundleId != null && !requestedBundleId.isBlank() && plugin.getBundleService() != null) {
                    BundleService bundleService = plugin.getBundleService();
                    BundleService.BundleCheckResult eligibility = bundleService.checkPurchaseAllowed(
                            playerUUID, playerIpHash, requestedBundleId, System.currentTimeMillis());
                    BundlesConfig.BundleEntry bundle = eligibility.allowed() ? eligibility.bundle() : null;
                    long paidLong = Math.round(paidAmount);
                    if (bundle != null && paidLong >= bundle.getPriceVnd()) {
                        fulfilledBundle = true;
                        appliedBundleId = eligibility.bundleId();
                        appliedBundleName = bundle.getDisplayName() != null ? bundle.getDisplayName() : appliedBundleId;
                        bundleService.recordPurchase(
                                paymentID, playerUUID, playerName, appliedBundleId, paidAmount, playerIpHash, System.currentTimeMillis());

                        if (bundle.isGiveBaseCoins()) {
                            baseCoins += coinsConfig.calculateBankCoins(bundle.getPriceVnd());
                        }
                        baseCoins += Math.max(0L, bundle.getBonusCoins());

                        // Real-money protection: if customer overpaid a bundle, convert the excess VND into standard coins!
                        long excessVnd = paidLong - bundle.getPriceVnd();
                        if (excessVnd > 0L) {
                            long excessCoins = coinsConfig.calculateBankCoins(excessVnd);
                            baseCoins += excessCoins;
                            String overpayMsg = "Customer overpaid bundle '" + appliedBundleId + "' by " + excessVnd
                                    + "đ (paid=" + paidLong + "đ, price=" + bundle.getPriceVnd()
                                    + "đ) for payment=" + paymentID + "; auto-converted excess into +" + excessCoins + " coins.";
                            plugin.getLogger().info("[SimpPay-Audit] " + overpayMsg);
                            if (plugin.getDiscordWebhookService() != null) {
                                plugin.getDiscordWebhookService().sendAuditWarning("Chuyển dư tiền khi mua Gói Nạp", overpayMsg);
                            }
                            MessageUtil.sendMessage(playerUUID, "<yellow>Bạn đã chuyển dư <white>" + String.format("%,dđ", excessVnd)
                                    + " <yellow>khi mua gói — hệ thống đã tự quy đổi thêm <green><bold>+"
                                    + String.format("%,d xu</bold><yellow>!", excessCoins));
                        }

                        if (bundle.getCommands() != null) {
                            for (String cmd : bundle.getCommands()) {
                                if (cmd != null && !cmd.isBlank()) {
                                    commandsToRun.add(cmd);
                                }
                            }
                        }
                        MessageUtil.sendMessage(playerUUID, "<green><bold>🎁 Mua gói thành công:</bold> "
                                + appliedBundleName + " <gray>(<green>" + String.format("%,dđ", paidLong) + "<gray>)!");
                    } else {
                        String reason = !eligibility.allowed()
                                ? "Bundle '" + requestedBundleId + "' ineligible at settlement (" + eligibility.errorMessage() + ")"
                                : "Paid " + paidLong + "đ < bundle price " + bundle.getPriceVnd() + "đ";
                        String auditMsg = "Bundle fallback for payment=" + paymentID + ", player=" + playerName
                                + " (" + playerUUID + "): " + reason + ". Falling back to standard coin conversion so no money is lost.";
                        plugin.getLogger().warning("[SimpPay-Audit] " + auditMsg);
                        if (plugin.getDiscordWebhookService() != null) {
                            plugin.getDiscordWebhookService().sendAuditWarning("Chuyển đổi dự phòng gói nạp sang xu thường", auditMsg);
                        }
                    }
                }

                if (!fulfilledBundle) {
                    baseCoins = coinsConfig.calculateBankCoins(paidAmount);
                    commandsToRun.addAll(coinsConfig.resolveBankCommands(paidAmount));
                }

                // Apply coupon / creator affiliate code if attached to this deposit
                String couponCode = bankDetail.getCouponCode();
                if (couponCode != null && !couponCode.isBlank() && plugin.getCouponService() != null) {
                    CouponService.RedemptionResult redemption = plugin.getCouponService().redeemOnSuccess(
                            paymentID, playerUUID, playerName, playerIpHash, couponCode, paidAmount, baseCoins, java.time.ZonedDateTime.now());
                    if (redemption.applied()) {
                        appliedCouponCode = redemption.code();
                        appliedCreator = redemption.creatorName();
                        couponBonusCoins = Math.max(0L, redemption.bonusCoins());
                        commandsToRun.addAll(redemption.bonusCommands());
                        StringBuilder couponMsg = new StringBuilder("<green><bold>🏷 Đã áp dụng mã <yellow>")
                                .append(appliedCouponCode).append("<green>!");
                        if (couponBonusCoins > 0L) {
                            couponMsg.append(" <gray>Thưởng thêm: <yellow><bold>+")
                                    .append(String.format("%,d xu", couponBonusCoins));
                        }
                        if (appliedCreator != null && !appliedCreator.isBlank()) {
                            couponMsg.append(" <gray>(Ủng hộ Creator <aqua>").append(appliedCreator).append("<gray>)");
                        }
                        MessageUtil.sendMessage(playerUUID, couponMsg.toString());
                    }
                }
            }

            long totalCoins = Math.max(0L, baseCoins) + Math.max(0L, couponBonusCoins);
            if (totalCoins > Integer.MAX_VALUE) {
                plugin.getLogger().warning("[SimpPay-Audit] Computed coins (" + totalCoins + ") exceeds Integer.MAX_VALUE for payment="
                        + paymentID + ", player=" + playerUUID + "; clamping to " + Integer.MAX_VALUE);
            }
            int coinsToGive = (int) Math.min(totalCoins, Integer.MAX_VALUE);

            plugin.getLogger().info("[SimpPay-Audit] Crediting payment=" + paymentID
                    + ", player=" + playerName + " (" + playerUUID + ")"
                    + ", type=" + event.getPaymentType()
                    + ", amount=" + event.getAmount()
                    + ", baseCoins=" + baseCoins
                    + ", couponBonus=" + couponBonusCoins
                    + ", totalCoins=" + coinsToGive
                    + (appliedBundleId != null ? ", bundle=" + appliedBundleId : "")
                    + (appliedCouponCode != null ? ", code=" + appliedCouponCode : "")
                    + (appliedCreator != null ? ", creator=" + appliedCreator : "")
                    + ", refID=" + refID);

            // 1. Credit coins via configured coin provider
            if (coinsToGive > 0) {
                try {
                    plugin.getPaymentService().getHandlerRegistry().getCoinHandler().give(playerUUID, coinsToGive);
                } catch (Exception e) {
                    plugin.getLogger().severe("[SimpPay-Audit] FAILED to grant coins for payment=" + paymentID
                            + ", player=" + playerUUID
                            + ", coins=" + coinsToGive
                            + ", refID=" + refID + ": " + e.getMessage());
                    if (plugin.getDiscordWebhookService() != null) {
                        plugin.getDiscordWebhookService().sendAuditError(
                                "Lỗi cộng xu PlayerPoints",
                                "Payment: `" + paymentID + "`\nPlayer: `" + playerName + "` (`" + playerUUID + "`)\nXu cần cộng: **"
                                        + coinsToGive + "**\nRefID: `" + refID + "`\nLỗi: `" + e.getMessage() + "`"
                        );
                    }
                    e.printStackTrace();
                }
            }

            // 2. Dispatch resolved console commands safely via PendingRewardService (queues if offline or AuthMe unauthenticated)
            if (!commandsToRun.isEmpty()) {
                long amountLong = Math.round(event.getAmount());
                String amountFormatted = String.format("%,d", amountLong);
                String finalBundleId = appliedBundleId != null ? appliedBundleId : "";
                String finalBundleName = appliedBundleName;
                String finalCode = appliedCouponCode != null ? appliedCouponCode : "";
                List<String> expandedCmds = commandsToRun.stream()
                        .filter(c -> c != null && !c.isBlank())
                        .map(cmd -> cmd
                                .replace("{amount}", String.valueOf(amountLong))
                                .replace("{amount_formatted}", amountFormatted)
                                .replace("{coins}", String.valueOf(coinsToGive))
                                .replace("{bundle_id}", finalBundleId)
                                .replace("{bundle_name}", finalBundleName)
                                .replace("{code}", finalCode))
                        .toList();
                String sourceType = appliedBundleId != null
                        ? "BUNDLE"
                        : (event.getPaymentType() == PaymentType.CARD ? "CARD" : "BANK");
                if (plugin.getPendingRewardService() != null) {
                    plugin.getPendingRewardService().dispatchOrQueue(
                            paymentID, playerUUID, playerName, sourceType, expandedCmds);
                } else {
                    plugin.getFoliaLib().getScheduler().runLater(t -> {
                        for (String expanded : expandedCmds) {
                            String parsed = PlaceholderAPI.setPlaceholders(finalTarget, expanded.replace("{player}", playerName));
                            try {
                                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
                            } catch (Exception ex) {
                                plugin.getLogger().severe("[SimpPay-Audit] Command failed for payment=" + paymentID
                                        + ", player=" + playerName + ", cmd=\"" + parsed + "\": " + ex.getMessage());
                                if (plugin.getDiscordWebhookService() != null) {
                                    plugin.getDiscordWebhookService().sendAuditError(
                                            "Lỗi chạy lệnh thưởng sau nạp",
                                            "Payment: `" + paymentID + "`\nPlayer: `" + playerName + "`\nCommand: `" + parsed + "`\nLỗi: `" + ex.getMessage() + "`"
                                    );
                                }
                            }
                        }
                    }, 1L);
                }
            }

            // 3. Send Discord receipt
            if (plugin.getDiscordWebhookService() != null) {
                String provider = event.getPaymentType() == PaymentType.BANKING
                        ? String.valueOf(org.simpmc.simppay.service.PaymentService.getBankAPI())
                        : String.valueOf(org.simpmc.simppay.service.PaymentService.getCardAPI());
                plugin.getDiscordWebhookService().sendPaymentSuccess(
                        playerName,
                        playerUUID.toString(),
                        event.getPaymentType(),
                        provider,
                        event.getAmount(),
                        coinsToGive,
                        refID,
                        event.isWrongPrice()
                );
            }

            // 4. Broadcast cross-server sync event (Redis Pub/Sub when enabled)
            if (plugin.getNetworkSyncService() != null) {
                plugin.getNetworkSyncService().publishPaymentSuccess(
                        paymentID, playerUUID, playerName, event.getPaymentType(), event.getAmount(), coinsToGive);
            }
        });
    }

    @EventHandler
    public void notifyQueueSuccessPlayer(PaymentQueueSuccessEvent event) {
        MessageConfig config = ConfigManager.getInstance().getConfig(MessageConfig.class);
        if (config == null) {
            return;
        }
        if (event.getPaymentType() == PaymentType.CARD) {
            MessageUtil.sendMessage(event.getPlayerUUID(), config.pendingCard);
            playConfiguredSound(event.getPlayerUUID(), config, PaymentStatus.PENDING);
        }
        if (event.getPaymentType() == PaymentType.BANKING) {
            MessageUtil.sendMessage(event.getPlayerUUID(), config.pendingBank);
            playConfiguredSound(event.getPlayerUUID(), config, PaymentStatus.PENDING);
        }
    }

    private static void playConfiguredSound(UUID playerUUID, MessageConfig config, PaymentStatus status) {
        if (config == null || config.soundEffect == null) {
            return;
        }
        SoundConfig sound = config.soundEffect.get(status);
        if (sound != null && sound.toSound() != null) {
            SoundUtil.sendSound(playerUUID, sound.toSound());
        }
    }
}
