package org.simpmc.simppay.listener.internal.player;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.ConfigManager;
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
import org.simpmc.simppay.util.MessageUtil;
import org.simpmc.simppay.util.SoundUtil;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;


// Handle all success event targeted to players

public class SuccessHandlingListener implements Listener {
    private final Set<UUID> creditedPayments = ConcurrentHashMap.newKeySet();
    private final Set<UUID> commandExecutedPayments = ConcurrentHashMap.newKeySet();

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
            Player player = Bukkit.getPlayer(event.getPlayerUUID());
            if (player != null) {
                plugin.getFoliaLib().getScheduler().runAtEntity(player, task -> player.updateInventory()); // update the fake qr map to normal item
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

    // Dev: odd logic, success notification is sent regardless of the coin given is success or not :D
    @EventHandler
    public void notifyPlayer(PaymentSuccessEvent event) {
        // notify player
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

    @EventHandler
    public void giveCoins(PaymentSuccessEvent event) {
        UUID paymentID = event.getPaymentID();
        if (paymentID == null || !creditedPayments.add(paymentID)) {
            return;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        UUID playerUUID = event.getPlayerUUID();
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);
        if (coinsConfig == null || event.getPaymentDetail() == null) {
            return;
        }
        long givenCoins = 0;
        if (event.getPaymentType() == PaymentType.CARD && event.getPaymentDetail() instanceof CardDetail cardDetail) {
            givenCoins = coinsConfig.calculateCardCoins(cardDetail.getPrice());
        } else if (event.getPaymentType() == PaymentType.BANKING && event.getPaymentDetail() instanceof BankingDetail bankDetail) {
            givenCoins = coinsConfig.calculateBankCoins(bankDetail.getAmount());
        }
        if (givenCoins <= 0) {
            return;
        }
        if (givenCoins > Integer.MAX_VALUE) {
            plugin.getLogger().warning("[SimpPay-Audit] Computed coins (" + givenCoins + ") exceeds Integer.MAX_VALUE for payment="
                    + paymentID + ", player=" + playerUUID + "; clamping to " + Integer.MAX_VALUE);
        }
        int coinsToGive = (int) Math.min(givenCoins, Integer.MAX_VALUE);
        String refID = event.getPaymentDetail().getRefID();
        plugin.getLogger().info("[SimpPay-Audit] Crediting payment=" + paymentID
                + ", player=" + playerUUID
                + ", type=" + event.getPaymentType()
                + ", amount=" + event.getAmount()
                + ", coins=" + coinsToGive
                + ", refID=" + refID);
        if (plugin.getDiscordWebhookService() != null) {
            OfflinePlayer p = Bukkit.getPlayer(playerUUID);
            if (p == null) {
                p = Bukkit.getOfflinePlayer(playerUUID);
            }
            String provider = event.getPaymentType() == PaymentType.BANKING
                    ? String.valueOf(org.simpmc.simppay.service.PaymentService.getBankAPI())
                    : String.valueOf(org.simpmc.simppay.service.PaymentService.getCardAPI());
            plugin.getDiscordWebhookService().sendPaymentSuccess(
                    p.getName(),
                    playerUUID.toString(),
                    event.getPaymentType(),
                    provider,
                    event.getAmount(),
                    coinsToGive,
                    refID,
                    event.isWrongPrice()
            );
        }
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            try {
                // TODO: Might need change to sync because some plugin will not support running async, for example: CoinsEngine
                plugin.getPaymentService().getHandlerRegistry().getCoinHandler().give(playerUUID, coinsToGive);
            } catch (Exception e) {
                plugin.getLogger().severe("[SimpPay-Audit] FAILED to grant coins for payment=" + paymentID
                        + ", player=" + playerUUID
                        + ", coins=" + coinsToGive
                        + ", refID=" + refID + ": " + e.getMessage());
                if (plugin.getDiscordWebhookService() != null) {
                    plugin.getDiscordWebhookService().sendAuditError(
                            "Lỗi cộng xu PlayerPoints",
                            "Payment: `" + paymentID + "`\nPlayer: `" + playerUUID + "`\nXu cần cộng: **"
                                    + coinsToGive + "**\nRefID: `" + refID + "`\nLỗi: `" + e.getMessage() + "`"
                    );
                }
                e.printStackTrace();
            }
        });
    }

    @EventHandler
    public void runCommand(PaymentSuccessEvent event) {
        UUID paymentID = event.getPaymentID();
        if (paymentID == null || !commandExecutedPayments.add(paymentID)) {
            return;
        }
        // handle success
        SPPlugin plugin = SPPlugin.getInstance();
        OfflinePlayer target = Bukkit.getPlayer(event.getPlayerUUID());
        if (target == null) {
            target = Bukkit.getOfflinePlayer(event.getPlayerUUID());
        }

        if (event.getPaymentType() == PaymentType.CARD) {
            if (event.getPaymentDetail() instanceof CardDetail cardDetail) {
                CardPrice price = cardDetail.getPrice();
                CoinsConfig coinsConfig = plugin.getConfigManager().getConfig(CoinsConfig.class);
                List<String> commands = price != null && coinsConfig != null && coinsConfig.cardToCommands != null
                        ? coinsConfig.cardToCommands.get(price)
                        : null;
                if (commands == null || commands.isEmpty()) {
                    return;
                }
                OfflinePlayer finalTarget = target;
                plugin.getFoliaLib().getScheduler().runLater(task -> {
                    commands.forEach(command -> { // TODO: Add support for player commands ? not sure if needed tbh
                        String parsed = PlaceholderAPI.setPlaceholders(finalTarget, command);
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
                    });
                }, 1);
            }
        }
        if (event.getPaymentType() == PaymentType.BANKING && event.getPaymentDetail() instanceof BankingDetail bankDetail) {
            CoinsConfig coinsConfig = plugin.getConfigManager().getConfig(CoinsConfig.class);
            if (coinsConfig == null) {
                return;
            }
            List<String> commands = coinsConfig.resolveBankCommands(bankDetail.getAmount());
            if (commands.isEmpty()) {
                return;
            }
            long amountLong = Math.round(bankDetail.getAmount());
            String amountFormatted = String.format("%,d", amountLong);
            long coins = coinsConfig.calculateBankCoins(bankDetail.getAmount());
            OfflinePlayer finalTarget = target;
            String playerName = finalTarget.getName() != null ? finalTarget.getName() : event.getPlayerUUID().toString();
            plugin.getFoliaLib().getScheduler().runLater(task -> {
                commands.forEach(command -> {
                    String expanded = command
                            .replace("{player}", playerName)
                            .replace("{amount}", String.valueOf(amountLong))
                            .replace("{amount_formatted}", amountFormatted)
                            .replace("{coins}", String.valueOf(coins));
                    String parsed = PlaceholderAPI.setPlaceholders(finalTarget, expanded);
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), parsed);
                });
            }, 1);
        }
    }

    @EventHandler
    public void notifyQueueSuccessPlayer(PaymentQueueSuccessEvent event) {

        MessageConfig config = ConfigManager.getInstance().getConfig(MessageConfig.class);
        // notify player
        if (event.getPaymentType() == PaymentType.CARD) {
            MessageUtil.sendMessage(event.getPlayerUUID(), config.pendingCard);
            playConfiguredSound(event.getPlayerUUID(), config, PaymentStatus.PENDING);
        }
        if (event.getPaymentType() == PaymentType.BANKING) {
            // called when player receive the qr code and the task for checking api is running
            MessageUtil.sendMessage(event.getPlayerUUID(), config.pendingBank);
            playConfiguredSound(event.getPlayerUUID(), config, PaymentStatus.PENDING);
        }

    }

    private void playConfiguredSound(UUID playerUUID, MessageConfig config, PaymentStatus status) {
        if (config == null || config.soundEffect == null) {
            return;
        }
        SoundConfig soundConfig = config.soundEffect.get(status);
        if (soundConfig != null) {
            SoundUtil.sendSound(playerUUID, soundConfig.toSound());
        }
    }
}
