package org.simpmc.simppay.menu.dialog;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.data.PaymentType;
import org.simpmc.simppay.database.dto.PaymentRecord;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.menu.PaymentHistoryView;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.DialogButtonSpec;
import org.simpmc.simppay.util.CalendarUtil;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * Native Minecraft Dialog UI for viewing personal payment history (/lichsunapthe) with pagination.
 */
public final class HistoryDialog {
    private static final int PAGE_SIZE = 8;

    private HistoryDialog() {
    }

    public static void openAsync(Player player, int page) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin == null || player == null) {
            return;
        }
        plugin.getFoliaLib().getScheduler().runAsync(task -> {
            SPPlayer spPlayer = plugin.getDatabaseService().getPlayerService().findByUuid(player.getUniqueId());
            List<PaymentRecord> records = spPlayer != null
                    ? plugin.getDatabaseService().getPaymentLogService().getPaymentsByPlayer(spPlayer)
                    : List.of();
            double total = spPlayer != null
                    ? plugin.getDatabaseService().getPaymentLogService().getPlayerTotalAmount(spPlayer)
                    : 0.0;

            plugin.getFoliaLib().getScheduler().runAtEntity(player, entityTask -> {
                if (!player.isOnline()) {
                    return;
                }
                if (!showPage(player, records, total, page)) {
                    plugin.getViewFrame().open(PaymentHistoryView.class, player);
                }
            });
        });
    }

    private static boolean showPage(Player player, List<PaymentRecord> records, double totalAmount, int requestedPage) {
        int totalPages = Math.max(1, (records.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, totalPages - 1));

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#E34949:#D8DB5C><bold>SimpPay</bold> <white>— Lịch Sử Nạp (" + (page + 1) + "/" + totalPages + ")", player);

        List<Component> body = new ArrayList<>();
        body.add(MessageUtil.getComponentParsed(
                "<gray>Tổng nạp: <green><bold>" + String.format("%,.0fđ", totalAmount)
                        + "</bold></green> <gray>| Tổng số giao dịch: <white>" + records.size(), player));

        if (records.isEmpty()) {
            body.add(MessageUtil.getComponentParsed("<yellow>Bạn chưa có giao dịch nạp nào.", player));
            return PaperDialogSupport.showNotice(
                    player,
                    title,
                    body,
                    DialogButtonSpec.closeButton(MessageUtil.getComponentParsed("<gray>Đóng", player), 120)
            );
        }

        int start = page * PAGE_SIZE;
        int end = Math.min(records.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            PaymentRecord r = records.get(i);
            String typeLabel = r.getPaymentType() == PaymentType.BANKING ? "<aqua>[BANK]" : "<gold>[CARD]";
            String time = r.getTimestamp() != null
                    ? CalendarUtil.getFormattedTimestamp(r.getTimestamp().getTime())
                    : "?";
            String line = typeLabel + " <green>" + String.format("%,.0fđ", r.getAmount())
                    + " <gray>| <white>" + (r.getProvider() != null ? r.getProvider() : "?")
                    + " <gray>| " + time;
            body.add(MessageUtil.getComponentParsed(line, player));
        }

        List<DialogButtonSpec> navButtons = new ArrayList<>();
        if (page > 0) {
            int prevPage = page - 1;
            navButtons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<yellow>← Trang trước", player),
                    null,
                    120,
                    (view, p) -> showPage(p, records, totalAmount, prevPage)
            ));
        }
        if (page < totalPages - 1) {
            int nextPage = page + 1;
            navButtons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<yellow>Trang sau →", player),
                    null,
                    120,
                    (view, p) -> showPage(p, records, totalAmount, nextPage)
            ));
        }

        if (navButtons.isEmpty()) {
            return PaperDialogSupport.showNotice(
                    player,
                    title,
                    body,
                    DialogButtonSpec.closeButton(MessageUtil.getComponentParsed("<gray>Đóng", player), 120)
            );
        }

        return PaperDialogSupport.showMultiAction(
                player,
                title,
                body,
                navButtons,
                DialogButtonSpec.closeButton(MessageUtil.getComponentParsed("<gray>Đóng", player), 120),
                2
        );
    }
}
