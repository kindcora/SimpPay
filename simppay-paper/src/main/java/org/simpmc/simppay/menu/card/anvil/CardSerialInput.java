package org.simpmc.simppay.menu.card.anvil;

import lombok.Getter;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.config.types.MessageConfig;
import org.simpmc.simppay.config.types.menu.card.anvil.CardSerialMenuConfig;
import org.simpmc.simppay.model.detail.CardDetail;
import org.simpmc.simppay.util.MessageUtil;

@Getter
public class CardSerialInput {
    private final Object initialData;
    private final Player player;

    public CardSerialInput(Player p, Object initialData) {
        this.initialData = initialData;
        this.player = p;
        openAnvil();
    }

    public void openAnvil() {
        CardSerialMenuConfig menuConfig = SPPlugin.getInstance().getConfigManager().getConfig(CardSerialMenuConfig.class);
        Component title = MessageUtil.getComponentParsed(menuConfig.title, player);
        AnvilInputHelper.open(
                player,
                title,
                menuConfig.item.getItemStack(player),
                serial -> {
                    if (serial.isEmpty() || !serial.matches("\\d+")) {
                        MessageConfig config = SPPlugin.getInstance().getConfigManager().getConfig(MessageConfig.class);
                        MessageUtil.sendMessage(player, config.invalidParam);
                        return false;
                    }
                    return true;
                },
                serial -> {
                    if (!(this.getInitialData() instanceof CardDetail detail)) {
                        return;
                    }
                    detail.setSerial(serial);
                    new CardPINInput(player, detail);
                }
        );
    }
}
