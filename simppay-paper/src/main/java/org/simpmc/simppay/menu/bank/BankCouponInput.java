package org.simpmc.simppay.menu.bank;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.config.types.data.menu.DisplayItem;
import org.simpmc.simppay.menu.card.anvil.AnvilInputHelper;
import org.simpmc.simppay.util.MessageUtil;

import java.util.List;

/**
 * Zero-NMS Anvil text input for entering a coupon or creator referral code from the Chest Menu GUI.
 */
public final class BankCouponInput {
    private BankCouponInput() {
    }

    public static void open(Player player) {
        if (player == null) {
            return;
        }
        ItemStack leftItem = DisplayItem.builder()
                .material(Material.NAME_TAG)
                .amount(1)
                .name("WELCOME10")
                .lores(List.of(
                        "<gray>Nhập mã khuyến mãi hoặc mã Creator",
                        "<gray>Gõ <white>clear <gray>để gỡ mã hiện tại"
                ))
                .build()
                .getItemStack(player);

        Component title = MessageUtil.getComponentParsed(
                "<gradient:#A855F7:#EC4899><bold>SimpPay</bold> <white>Nhập Mã", player);
        AnvilInputHelper.open(
                player,
                title,
                leftItem,
                text -> text != null && !text.trim().isEmpty(),
                text -> BankingCommand.applyCouponCode(player, text.trim())
        );
    }
}
