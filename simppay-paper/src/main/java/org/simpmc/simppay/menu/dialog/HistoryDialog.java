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
                "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Lịch Sử Nạp (" + (page + 1) + "/" + totalPages + ")", player);

        List<Component> body = new ArrayList<>();
        body.add(MessageUtil.getComponentParsed(
                "<#94A3B8>▸ Tổng nạp: <#34D399><bold>" + String.format("%,.0fđ", totalAmount)
                        + "</bold> <#475569>┃ <#94A3B8>Số giao dịch: <white><bold>" + records.size(), player));

        if (records.isEmpty()) {
            body.add(MessageUtil.getComponentParsed("<#FBBF24>Bạn chưa có giao dịch nạp nào. Hãy bấm <white>Nạp VietQR <#FBBF24>để bắt đầu!", player));
            List<DialogButtonSpec> emptyBtns = List.of(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#34D399><bold>✦ Mở Nạp VietQR", player),
                    MessageUtil.getComponentParsed("<#94A3B8>Mở giao diện nạp xu & gói nạp", player),
                    160,
                    (view, p) -> BankDialog.openMainDialog(p)
            ));
            return PaperDialogSupport.showMultiAction(
                    player,
                    title,
                    body,
                    emptyBtns,
                    DialogButtonSpec.closeButton(MessageUtil.getComponentParsed("<#94A3B8>Đóng", player), 120),
                    1
            );
        }

        int start = page * PAGE_SIZE;
        int end = Math.min(records.size(), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            PaymentRecord r = records.get(i);
            String typeLabel = r.getPaymentType() == PaymentType.BANKING ? "<#38BDF8><bold>[BANK]</bold>" : "<#FBBF24><bold>[CARD]</bold>";
            String time = r.getTimestamp() != null
                    ? CalendarUtil.getFormattedTimestamp(r.getTimestamp().getTime())
                    : "?";
            String line = typeLabel + " <#34D399><bold>" + String.format("%,.0fđ", r.getAmount())
                    + "</bold> <#475569>┃ <white>" + (r.getProvider() != null ? r.getProvider() : "?")
                    + " <#475569>┃ <#94A3B8>" + time;
            body.add(MessageUtil.getComponentParsed(line, player));
        }

        List<DialogButtonSpec> navButtons = new ArrayList<>();
        if (page > 0) {
            int prevPage = page - 1;
            navButtons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#FBBF24>‹ Trang trước", player),
                    null,
                    130,
                    (view, p) -> showPage(p, records, totalAmount, prevPage)
            ));
        }
        if (page < totalPages - 1) {
            int nextPage = page + 1;
            navButtons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed("<#FBBF24>Trang sau ›", player),
                    null,
                    130,
                    (view, p) -> showPage(p, records, totalAmount, nextPage)
            ));
        }
        navButtons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#34D399>← Quay lại Nạp VietQR", player),
                MessageUtil.getComponentParsed("<#94A3B8>Mở giao diện nạp xu & gói nạp", player),
                160,
                (view, p) -> BankDialog.openMainDialog(p)
        ));

        return PaperDialogSupport.showMultiAction(
                player,
                title,
                body,
                navButtons,
                DialogButtonSpec.closeButton(MessageUtil.getComponentParsed("<#94A3B8>Đóng", player), 120),
                2
        );
    }
}
