package org.simpmc.simppay.util.qrcode;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import com.github.retrooper.packetevents.protocol.nbt.NBTInt;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMapData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import org.bukkit.entity.Player;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.util.qrcode.fastqrcodegen.QrCode;

import java.util.Arrays;

public class MapQR {
    // Vanilla Minecraft MapColor palette indices (constant since 1.8 through 26.x+):
    // 119 = COLOR_BLACK (id 29, shade 3 -> RGB 13,13,13), 34 = SNOW (id 8, shade 2 -> RGB 255,255,255)
    private static final byte BLACK_MAP_COLOR = 119;
    private static final byte WHITE_MAP_COLOR = 34;

    public static byte[] encodeTextToMapBytes(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        // 1) Generate a QR code at low ECC
        QrCode qr = QrCode.encodeText(text, QrCode.Ecc.LOW);
        int mSize = qr.size;

        // 2) Compute scale and border so modules fill 128×128 centered
        final int TARGET = 128;
        int scale = Math.max(1, TARGET / mSize);
        int border = (TARGET - mSize * scale) / 2;

        // 3) Allocate the map-data array
        byte[] mapBytes = new byte[TARGET * TARGET];
        Arrays.fill(mapBytes, WHITE_MAP_COLOR);

        // 4) Walk every map-pixel, sample the QR module, map to palette index
        for (int y = 0; y < TARGET; y++) {
            int my = Math.floorDiv(y - border, scale);
            if (my < 0 || my >= mSize) {
                continue;
            }
            int rowOffset = y * TARGET;
            for (int x = 0; x < TARGET; x++) {
                int mx = Math.floorDiv(x - border, scale);
                if (mx >= 0 && mx < mSize && qr.getModule(mx, my)) {
                    mapBytes[x + rowOffset] = BLACK_MAP_COLOR;
                }
            }
        }

        return mapBytes;
    }

    public static void sendPacketQRMap(byte[] mapBytes, Player player) {
        if (mapBytes == null || player == null || !player.isOnline()) {
            return;
        }
        SPPlugin.getInstance().getFoliaLib().getScheduler().runAtEntity(player, task -> {
            if (!player.isOnline()) {
                return;
            }
            // Create a new map data packet
            WrapperPlayServerMapData mapDataPacket = new WrapperPlayServerMapData(
                    999,
                    (byte) 0,
                    false,
                    true,
                    null,
                    128,
                    128,
                    0,
                    0,
                    mapBytes
            );

            PacketEvents.getAPI().getPlayerManager().sendPacket(player, mapDataPacket);

            // Send the map item with fake data to the player's currently held hotbar slot
            int heldHotbarSlot = 36 + player.getInventory().getHeldItemSlot();
            NBTCompound compound = new NBTCompound();
            compound.setTag("map", new NBTInt(999));
            WrapperPlayServerSetSlot setSlotPacket = new WrapperPlayServerSetSlot(
                    0,
                    0,
                    heldHotbarSlot,
                    ItemStack.builder().type(ItemTypes.FILLED_MAP).nbt(compound).component(ComponentTypes.MAP_ID, 999).build()
            );
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, setSlotPacket);
        });
    }

}
