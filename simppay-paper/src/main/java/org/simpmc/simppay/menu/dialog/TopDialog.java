package org.simpmc.simppay.menu.dialog;

import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.data.GuiType;
import org.simpmc.simppay.menu.dialog.PaperDialogSupport.DialogButtonSpec;
import org.simpmc.simppay.service.LeaderboardService;
import org.simpmc.simppay.service.LeaderboardService.LeaderboardEntry;
import org.simpmc.simppay.service.LeaderboardService.LeaderboardSnapshot;
import org.simpmc.simppay.service.LeaderboardService.PlayerRankInfo;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Paper Native Dialog UI for the Live Recharge Leaderboard ({@code /bank top}).
 */
public final class TopDialog {
    private TopDialog() {
    }

    public static boolean open(Player player, LeaderboardSnapshot snapshot) {
        if (player == null || snapshot == null) {
            return false;
        }
        SPPlugin plugin = SPPlugin.getInstance();
        Component title = MessageUtil.getComponentParsed(
                "<gradient:#F59E0B:#F43F5E><bold>🏆 Top Nạp</bold></gradient> <#64748B>┃ <white>" + snapshot.period().getDisplayName(),
                player);

        List<Component> body = new ArrayList<>();
        List<LeaderboardEntry> entries = snapshot.entries();
        if (entries.isEmpty()) {
            body.add(MessageUtil.getComponentParsed("<#94A3B8>Chưa có giao dịch nạp nào trong chu kỳ này — hãy là người mở hàng #1!", player));
        } else {
            int limit = Math.min(10, entries.size());
            for (int i = 0; i < limit; i++) {
                LeaderboardEntry e = entries.get(i);
                String medal = switch (e.rank()) {
                    case 1 -> "<#FBBF24><bold>👑 #1</bold>";
                    case 2 -> "<#38BDF8><bold>🥈 #2</bold>";
                    case 3 -> "<#34D399><bold>🥉 #3</bold>";
                    default -> "<#94A3B8>#" + e.rank();
                };
                String safeName = MessageUtil.escapeUserInput(e.playerName());
                body.add(MessageUtil.getComponentParsed(
                        medal + " <white><bold>" + safeName + "</bold> <#475569>— <#34D399><bold>" + String.format("%,dđ", e.totalVnd()),
                        player));
            }
        }

        long fallbackSpent = 0L;
        if (plugin != null && plugin.getCacheDataService() != null) {
            AtomicLong cached = switch (snapshot.period()) {
                case ALL -> plugin.getCacheDataService().getPlayerTotalValue().get(player.getUniqueId());
                case MONTHLY -> plugin.getCacheDataService().getPlayerMonthlyTotalValue().get(player.getUniqueId());
                case WEEKLY -> plugin.getCacheDataService().getPlayerWeeklyTotalValue().get(player.getUniqueId());
                case DAILY -> plugin.getCacheDataService().getPlayerDailyTotalValue().get(player.getUniqueId());
            };
            if (cached != null) {
                fallbackSpent = cached.get();
            }
        }
        PlayerRankInfo myRank = snapshot.findPlayerRank(player.getUniqueId(), fallbackSpent);
        if (myRank.rank() == 1) {
            body.add(MessageUtil.getComponentParsed(
                    "<#FBBF24><bold>👑 Bạn đang giữ TOP #1</bold> <gray>(<#34D399>" + String.format("%,dđ", myRank.totalVnd()) + "<gray>)!", player));
        } else if (myRank.targetAbove() != null) {
            String targetName = MessageUtil.escapeUserInput(myRank.targetAbove().playerName());
            String rankLabel = myRank.isRanked() ? ("#" + myRank.rank()) : "ngoài Top";
            body.add(MessageUtil.getComponentParsed(
                    "<#F59E0B>⚡ Bạn đang <white><bold>" + rankLabel + "</bold> <#F59E0B>— Nạp thêm <#FBBF24><bold>"
                            + String.format("%,dđ", myRank.gapToAboveVnd()) + "</bold> <#F59E0B>để vượt <white>"
                            + targetName + " <#94A3B8>(#" + myRank.targetAbove().rank() + ")", player));
        }

        List<DialogButtonSpec> buttons = new ArrayList<>();
        for (LeaderboardService.Period p : LeaderboardService.Period.values()) {
            boolean active = p == snapshot.period();
            buttons.add(new DialogButtonSpec(
                    MessageUtil.getComponentParsed((active ? "<#34D399><bold>✔ " : "<#94A3B8>") + p.getDisplayName(), player),
                    MessageUtil.getComponentParsed("<#94A3B8>Xem bảng xếp hạng " + p.getDisplayName(), player),
                    140,
                    (v, pl) -> BankingCommand.openLeaderboardGui(pl, p, GuiType.DIALOG)
            ));
        }
        buttons.add(new DialogButtonSpec(
                MessageUtil.getComponentParsed("<#FBBF24><bold>⚡ Nạp Ngay Để Leo Top", player),
                MessageUtil.getComponentParsed("<#94A3B8>Mở giao diện nạp VietQR ngay", player),
                170,
                (v, pl) -> BankingCommand.openBankGui(pl, "bank", GuiType.DIALOG)
        ));

        DialogButtonSpec closeBtn = DialogButtonSpec.closeButton(
                MessageUtil.getComponentParsed("<#94A3B8>Đóng", player), 120);
        return PaperDialogSupport.showMultiAction(player, title, body, buttons, closeBtn, 2);
    }
}
