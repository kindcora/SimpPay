package org.simpmc.simppay.config.types.menu;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import org.bukkit.Material;
import org.simpmc.simppay.config.annotations.Folder;
import org.simpmc.simppay.config.types.data.menu.DisplayItem;
import org.simpmc.simppay.config.types.data.menu.RoleType;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@Configuration
@Folder("menus")
public class PaymentHistoryMenuConfig {
    @Comment("Title có hỗ trợ PlaceholderAPI")
    public String title = "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Lịch Sử Nạp";

    public List<String> layout = Arrays.asList(
            "#########",
            "#OOOOOOO#",
            "#OOOOOOO#",
            "#OOOOOOO#",
            "#WWWWWWW#",
            "###L#R###"
    );

    @Comment({"Map ký tự -> item hiển thị", "'O' là vị trí hiển thị giao dịch"})
    public Map<Character, DisplayItem> displayItems = Map.of(
            '#', DisplayItem.builder()
                    .material(Material.BLACK_STAINED_GLASS_PANE)
                    .role(RoleType.NONE)
                    .name(" ")
                    .amount(1)
                    .build(),

            'L', DisplayItem.builder()
                    .amount(1)
                    .material(Material.ARROW)
                    .role(RoleType.PREV_PAGE)
                    .name("<#FBBF24><bold>‹ Trang trước")
                    .lores(List.of("<#94A3B8>Xem các giao dịch mới hơn"))
                    .build(),
            'W', DisplayItem.builder()
                    .material(Material.GRAY_STAINED_GLASS_PANE)
                    .amount(1)
                    .role(RoleType.NONE)
                    .name(" ")
                    .build(),
            'R', DisplayItem.builder()
                    .material(Material.ARROW)
                    .amount(1)
                    .role(RoleType.NEXT_PAGE)
                    .name("<#FBBF24><bold>Trang sau ›")
                    .lores(List.of("<#94A3B8>Xem các giao dịch cũ hơn"))
                    .build()
    );

    public DisplayItem cardItem = DisplayItem.builder()
            .material(Material.EMERALD)
            .amount(1)
            .name("<#FBBF24><bold>✦ Thẻ {card_type}</bold> <#475569>┃ <#34D399><bold>{amount}")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>▸ Thời gian: <#38BDF8>{time}",
                    "<#94A3B8>▸ Số serial: <white>{serial}",
                    "<#94A3B8>▸ Mã thẻ: <white>{pin}",
                    "<#94A3B8>▸ Cổng nạp: <#FBBF24>{api}",
                    "<#94A3B8>▸ Mã GD: <#64748B>{transaction_id}",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━━"
            ))
            .build();

    public DisplayItem bankItem = DisplayItem.builder()
            .material(Material.DIAMOND)
            .amount(1)
            .name("<#38BDF8><bold>✦ VietQR Banking</bold> <#475569>┃ <#34D399><bold>{amount}")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>▸ Thời gian: <#38BDF8>{time}",
                    "<#94A3B8>▸ Cổng nạp: <#FBBF24>{api}",
                    "<#94A3B8>▸ Mã GD: <#64748B>{transaction_id}",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━━"
            ))
            .build();
}
