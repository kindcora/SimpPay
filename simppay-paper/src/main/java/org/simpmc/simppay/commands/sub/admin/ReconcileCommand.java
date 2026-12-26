package org.simpmc.simppay.commands.sub.admin;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.data.PaymentStatus;
import org.simpmc.simppay.event.PaymentSuccessEvent;
import org.simpmc.simppay.handler.PaymentHandler;
import org.simpmc.simppay.handler.banking.sepay.SepayHandler;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.model.PaymentResult;
import org.simpmc.simppay.model.detail.BankingDetail;
import org.simpmc.simppay.util.MessageUtil;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Authoritative gateway reconciliation command for admins:
 * {@code /simppayadmin reconcile <refId|orderCode> <playerName> [expectedAmountVnd]}
 * Always queries the LIVE configured payment gateway (PayOS / SePay) and checks persistent DB
 * {@code ref_id} deduplication before crediting — never blindly trusts manual admin input.
 */
public final class ReconcileCommand {
    private static final Set<String> inFlightRefs = ConcurrentHashMap.newKeySet();

    private ReconcileCommand() {
    }

    public static void execute(CommandSender sender, String refIdRaw, String playerName, long expectedAmountVnd) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || plugin.getPaymentService() == null || plugin.getDatabaseService() == null) {
            MessageUtil.sendMessage(sender, "<color:#ff5555>Plugin chưa sẵn sàng!");
            return;
        }
        if (refIdRaw == null || refIdRaw.isBlank()) {
            MessageUtil.sendMessage(sender, "<color:#ff5555>Mã đơn (refId / orderCode) không được để trống!");
            return;
        }
        String refId = refIdRaw.trim();
        if (!inFlightRefs.add(refId)) {
            MessageUtil.sendMessage(sender, "<color:#ff5555>Mã đơn <white>" + refId + " <color:#ff5555>đang được đối soát bởi luồng khác!");
            return;
        }

        MessageUtil.sendMessage(sender, "<yellow>Đang truy vấn cổng thanh toán để đối soát mã <white>" + refId
                + " <yellow>cho <white>" + playerName + "<yellow>...");

        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            try {
                // Step 0: Resolve real player safely (supports direct UUID, exact-case online/DB match, rejects ambiguous cracked-server case collisions)
                UUID playerUUID = null;
                String resolvedName = playerName;
                org.bukkit.entity.Player online = Bukkit.getPlayerExact(playerName);
                if (online != null && online.getName().equals(playerName)) {
                    playerUUID = online.getUniqueId();
                    resolvedName = online.getName();
                } else {
                    org.simpmc.simppay.service.database.PlayerService.PlayerLookupResult lookup =
                            plugin.getDatabaseService().getPlayerService().findByNameOrUuid(playerName);
                    if (lookup.ambiguous()) {
                        MessageUtil.sendMessage(sender, "<color:#ff5555>TỪ CHỐI (TRÙNG TÊN KHÁC HOA/THƯỜNG): Có "
                                + lookup.candidates().size() + " tài khoản trùng với <white>" + MessageUtil.escapeUserInput(playerName)
                                + "<color:#ff5555>. Hãy nhập ĐÚNG hoa/thường hoặc truyền thẳng UUID:");
                        for (org.simpmc.simppay.database.entities.SPPlayer c : lookup.candidates()) {
                            MessageUtil.sendMessage(sender, "<gray> - <yellow>" + c.getName() + " <dark_gray>(" + c.getUuid() + ")");
                        }
                        return;
                    }
                    if (lookup.player() != null && lookup.player().getUuid() != null) {
                        playerUUID = lookup.player().getUuid();
                        resolvedName = lookup.player().getName() != null ? lookup.player().getName() : playerName;
                    } else if (online != null) {
                        playerUUID = online.getUniqueId();
                        resolvedName = online.getName();
                    } else {
                        OfflinePlayer offline = Bukkit.getOfflinePlayer(playerName);
                        if (offline != null && offline.hasPlayedBefore() && offline.getUniqueId() != null) {
                            playerUUID = offline.getUniqueId();
                            resolvedName = offline.getName() != null ? offline.getName() : playerName;
                        }
                    }
                }
                if (playerUUID == null) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>TỪ CHỐI: Không tìm thấy người chơi <white>" + MessageUtil.escapeUserInput(playerName)
                            + " <color:#ff5555>trên server (chưa từng tham gia). Kiểm tra lại chính tả tên hoặc truyền thẳng UUID!");
                    return;
                }

                // Step 1: JVM-wide atomic settlement guard + persistent DB dedup check
                if (plugin.getPaymentService().isSettledRefIdClaimed(refId)
                        || plugin.getDatabaseService().getPaymentLogService().existsBankingRefIdOrOrderPrefix(refId)) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>TỪ CHỐI: Mã giao dịch <white>" + MessageUtil.escapeUserInput(refId)
                            + " <color:#ff5555>ĐÃ được quyết toán/tồn tại trong database! Không cộng trùng.");
                    return;
                }

                // Ensure player exists in DB before saving payment
                plugin.getDatabaseService().getPlayerService().findOrCreateByUuid(playerUUID);

                PaymentHandler bankHandler = plugin.getPaymentService().getHandlerRegistry().getBankHandler();
                BankingDetail detail = BankingDetail.builder()
                        .amount(Math.max(0L, expectedAmountVnd))
                        .refID(refId)
                        .description("ADMIN_RECONCILE:" + refId)
                        .build();

                PaymentResult result;
                if (bankHandler instanceof SepayHandler sepayHandler) {
                    result = sepayHandler.reconcileOrder(refId, Math.max(0L, expectedAmountVnd), detail);
                } else {
                    result = bankHandler.getTransactionResult(detail);
                }

                if (result == null) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>Không nhận được phản hồi từ cổng thanh toán cho mã <white>" + MessageUtil.escapeUserInput(refId));
                    return;
                }

                if (result.getStatus() == PaymentStatus.EXIST) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>TỪ CHỐI: Mã <white>" + MessageUtil.escapeUserInput(refId) + " <color:#ff5555>đã được quyết toán trước đó!");
                    return;
                }

                if (result.getStatus() != PaymentStatus.SUCCESS) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>Cổng thanh toán báo trạng thái <yellow>"
                            + result.getStatus() + " <color:#ff5555>(chưa thanh toán thành công) cho mã <white>" + MessageUtil.escapeUserInput(refId)
                            + "<color:#ff5555>. Không cộng xu.");
                    return;
                }

                // Resolve verified amount from gateway response
                double verifiedAmount = detail.getAmount();
                if (verifiedAmount <= 0.0 && result.getAmount() > 0) {
                    verifiedAmount = result.getAmount();
                    detail.setAmount(verifiedAmount);
                } else if (result.getAmount() > 0 && expectedAmountVnd <= 0L) {
                    verifiedAmount = result.getAmount();
                    detail.setAmount(verifiedAmount);
                }

                if (verifiedAmount <= 0.0) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>Không xác định được số tiền hợp lệ từ cổng thanh toán!");
                    return;
                }

                // Re-check canonical audit refID against DB AND atomically claim it across the entire JVM
                String finalRefId = detail.getRefID();
                if (plugin.getDatabaseService().getPaymentLogService().existsBankingRefIdOrOrderPrefix(finalRefId)) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>TỪ CHỐI: Giao dịch <white>" + MessageUtil.escapeUserInput(finalRefId)
                            + " <color:#ff5555>đã được ghi nhận trong database!");
                    return;
                }
                if (!plugin.getPaymentService().tryClaimSettledRefId(finalRefId)) {
                    MessageUtil.sendMessage(sender, "<color:#ff5555>TỪ CHỐI: Giao dịch <white>" + MessageUtil.escapeUserInput(finalRefId)
                            + " <color:#ff5555>vừa được quyết toán bởi luồng khác! Không cộng trùng.");
                    return;
                }
                // Also claim the raw input refId (e.g., PayOS numeric orderCode or bare SePay orderCode)
                plugin.getPaymentService().tryClaimSettledRefId(refId);
                if (plugin.getPendingOrderRecoveryService() != null) {
                    plugin.getPendingOrderRecoveryService().markTerminalByRefId(
                            refId, org.simpmc.simppay.database.entities.ActivePendingOrder.STATUS_COMPLETED);
                    if (!finalRefId.equals(refId)) {
                        plugin.getPendingOrderRecoveryService().markTerminalByRefId(
                                finalRefId, org.simpmc.simppay.database.entities.ActivePendingOrder.STATUS_COMPLETED);
                    }
                }

                UUID paymentID = UUID.randomUUID();
                Payment payment = new Payment(paymentID, playerUUID, detail);
                if (!plugin.getPaymentService().tryClaimTerminalState(paymentID)) {
                    return;
                }

                String auditMsg = "Admin=" + sender.getName()
                        + " reconciled refID=" + finalRefId
                        + " for player=" + resolvedName + " (" + playerUUID + ")"
                        + ", verifiedAmount=" + Math.round(verifiedAmount) + "đ";
                plugin.getLogger().info("[SimpPay-Audit] " + auditMsg);
                if (plugin.getDiscordWebhookService() != null) {
                    plugin.getDiscordWebhookService().sendAuditWarning("Admin đối soát & bù giao dịch thành công", auditMsg);
                }

                plugin.getFoliaLib().getScheduler().runNextTick(t ->
                        Bukkit.getPluginManager().callEvent(new PaymentSuccessEvent(payment)));

                MessageUtil.sendMessage(sender, "<green><bold>✔ Đối soát thành công!</bold> <gray>Đã xác nhận thanh toán <green>"
                        + String.format("%,dđ", Math.round(verifiedAmount)) + " <gray>(ref: <white>" + MessageUtil.escapeUserInput(finalRefId)
                        + "<gray>) và cộng xu cho <yellow>" + resolvedName + "<gray>.");
            } finally {
                inFlightRefs.remove(refId);
            }
        });
    }
}
