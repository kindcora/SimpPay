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
public class BankMenuConfig {
    @Comment("Tiêu đề menu nạp ngân hàng VietQR (hỗ trợ MiniMessage & PlaceholderAPI)")
    public String title = "<gradient:#E34949:#D8DB5C><bold>SimpPay</bold> <white>Nạp VietQR";

    @Comment({
            "Bố cục menu (4 hàng x 9 cột):",
            "- 'O': danh sách mệnh giá gợi ý (lấy từ banking-config.yml -> suggested-amounts)",
            "- 'B': nút mở Cửa hàng Gói Nạp Đặc Biệt",
            "- 'C': nút nhập số tiền tùy chỉnh",
            "- 'H': nút xem lịch sử nạp",
            "- 'M': nút nhập mã khuyến mãi / mã Creator",
            "- 'X': nút hủy phiên nạp đang chờ",
            "- '#': ô trang trí viền"
    })
    public List<String> layout = Arrays.asList(
            "#########",
            "#OOOOOOO#",
            "#B#CHM#X#",
            "#########"
    );

    public Map<Character, DisplayItem> displayItems = Map.of(
            '#', DisplayItem.builder()
                    .name(" ")
                    .material(Material.GRAY_STAINED_GLASS_PANE)
                    .role(RoleType.NONE)
                    .amount(1)
                    .build()
    );

    @Comment("Item mệnh giá gợi ý. Placeholder: {amount}, {coins}, {rate}, {provider}")
    public DisplayItem amountItem = DisplayItem.builder()
            .material(Material.EMERALD)
            .amount(1)
            .name("<green><bold>Nạp {amount}đ")
            .lores(List.of(
                    "<gray>Nhận ngay: <yellow><bold>{coins} xu",
                    "<gray>Tỷ lệ hiện tại: <aqua>1.000đ = {rate} xu",
                    "<gray>Cổng thanh toán: <white>{provider}",
                    "",
                    "<dark_green>➜ <green>Click để tạo mã VietQR ngay!"
            ))
            .build();

    public DisplayItem bundleItem = DisplayItem.builder()
            .material(Material.CHEST)
            .amount(1)
            .name("<gold><bold>🎁 Gói Nạp Đặc Biệt")
            .lores(List.of(
                    "<gray>Mua trực tiếp gói Tân Thủ, VIP, Combo Key...",
                    "<gray>Quét VietQR xong nhận thẳng quà & lệnh thưởng!",
                    "",
                    "<gold>➜ Click để xem các Gói Nạp!"
            ))
            .build();

    public DisplayItem couponItem = DisplayItem.builder()
            .material(Material.NAME_TAG)
            .amount(1)
            .name("<light_purple><bold>🏷 Mã Khuyến Mãi / Creator")
            .lores(List.of(
                    "<gray>Mã đang áp dụng: <yellow>{code}",
                    "<gray>Nhập mã khuyến mãi hoặc mã ủng hộ YouTuber/TikToker",
                    "",
                    "<light_purple>➜ Click để nhập mã!"
            ))
            .build();

    public DisplayItem customAmountItem = DisplayItem.builder()
            .material(Material.ANVIL)
            .amount(1)
            .name("<yellow><bold>Nhập số tiền khác")
            .lores(List.of(
                    "<gray>Tự nhập số tiền tùy ý (chia hết cho 1.000đ)",
                    "<gray>Tối thiểu: <white>{min}đ",
                    "",
                    "<yellow>➜ Click để mở khung nhập!"
            ))
            .build();

    public DisplayItem historyItem = DisplayItem.builder()
            .material(Material.BOOK)
            .amount(1)
            .name("<aqua><bold>Lịch sử nạp tiền")
            .lores(List.of(
                    "<gray>Xem lại các giao dịch nạp của bạn",
                    "",
                    "<aqua>➜ Click để mở lịch sử!"
            ))
            .build();

    public DisplayItem cancelItem = DisplayItem.builder()
            .material(Material.BARRIER)
            .amount(1)
            .name("<red><bold>Hủy phiên nạp đang chờ")
            .lores(List.of(
                    "<gray>Hủy mã VietQR hiện tại để tạo mã mới",
                    "",
                    "<red>➜ Click để hủy phiên nạp!"
            ))
            .build();
}
