package org.simpmc.simppay.menu.bank;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.data.menu.DisplayItem;
import org.simpmc.simppay.menu.card.anvil.AnvilInputHelper;
import org.simpmc.simppay.util.MessageUtil;

import java.util.List;

/**
 * Opens an Anvil text-input screen (Paper native {@code MenuType.ANVIL} on 1.21.4–26.x+,
 * AnvilGUI fallback on 1.21.0–1.21.3) for players using the Chest Menu banking GUI to enter a custom VND amount.
 */
public final class BankCustomAmountInput {

    private BankCustomAmountInput() {
    }

    public static void open(Player player) {
        if (player == null) {
            return;
        }
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        long minBanking = bankingConfig != null ? Math.max(1000L, bankingConfig.minBanking) : 10_000L;

        ItemStack leftItem = DisplayItem.builder()
                .material(Material.PAPER)
                .amount(1)
                .name(String.valueOf(minBanking))
                .lores(List.of(
                        "<gray>Nhập số tiền muốn nạp (VND)",
                        "<gray>Phải chia hết cho <white>1000",
                        "<gray>Tối thiểu: <white>" + String.format("%,d", minBanking) + "đ"
                ))
                .build()
                .getItemStack(player);

        Component title = MessageUtil.getComponentParsed("<gradient:#E34949:#D8DB5C><bold>SimpPay</bold> <white>Nhập Số Tiền", player);
        AnvilInputHelper.open(
                player,
                title,
                leftItem,
                text -> {
                    String cleaned = text.replaceAll("[,._\\s]", "");
                    if (!cleaned.matches("\\d+")) {
                        MessageConfig msg = ConfigManager.getInstance().getConfig(MessageConfig.class);
                        if (msg != null) {
                            MessageUtil.sendMessage(player, msg.invalidAmount.replace("{amount}", String.valueOf(minBanking)));
                        }
                        return false;
                    }
                    return true;
                },
                text -> {
                    String cleaned = text.replaceAll("[,._\\s]", "");
                    BankingCommand.initiateDepositFromInput(player, cleaned);
                }
        );
    }
}
