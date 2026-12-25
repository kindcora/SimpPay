package org.simpmc.simppay.forms;

import com.google.common.base.Preconditions;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.database.dto.PaymentRecord;
import org.simpmc.simppay.database.entities.SPPlayer;

import java.util.List;


public class ViewHistoryForm {
    public static SimpleForm getHistoryForm(Player player) {
        List<PaymentRecord> paymentRecords = fetchPaymentRecords(player);
        SimpleForm.Builder simpleForm = SimpleForm.builder()
                .title("SimpPay - Lịch sử nạp");
        if (paymentRecords.isEmpty()) {
            simpleForm.content("Bạn chưa có giao dịch nạp nào.");
        }
        for (PaymentRecord paymentRecord : paymentRecords) {
            String message = String.format(ChatColor.DARK_GREEN + "Số tiền: %s",
                    String.format("%,.0f", paymentRecord.getAmount()) + "đ");
            simpleForm.button(message); // TODO: make form configurable
        }
        return simpleForm.build();
    }

    private static List<PaymentRecord> fetchPaymentRecords(Player player) {
        if (player == null) {
            return List.of();
        }
        SPPlayer spPlayer = SPPlugin.getInstance().getDatabaseService().getPlayerService().findByUuid(player.getUniqueId());
        if (spPlayer == null) {
            return List.of();
        }
        return SPPlugin.getInstance().getDatabaseService().getPaymentLogService().getPaymentsByPlayer(spPlayer);
    }
}

