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
    public String title = "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Nạp VietQR";

    @Comment({
            "Bố cục menu (4 hàng x 9 cột):",
            "- 'O': danh sách mệnh giá gợi ý (lấy từ banking-config.yml -> suggested-amounts)",
            "- 'I': ô thông tin tỷ lệ, Giờ Vàng, chuỗi nạp & mở hướng dẫn (/bank help)",
            "- 'B': nút mở Cửa hàng Gói Nạp Đặc Biệt",
            "- 'C': nút nhập số tiền tùy chỉnh",
            "- 'H': nút xem lịch sử nạp",
            "- 'M': nút nhập mã khuyến mãi / mã Creator",
            "- 'G': nút nhận quà nạp đang chờ (/bank claim - tự động hiện khi có quà chờ)",
            "- 'X': nút hủy phiên nạp đang chờ",
            "- '#' / '=': khung viền trang trí 2 tông màu"
    })
    public List<String> layout = Arrays.asList(
            "=#==I==#=",
            "#OOOOOOO#",
            "=B=CHM=X=",
            "=#==G==#="
    );

    public Map<Character, DisplayItem> displayItems = Map.of(
            '#', DisplayItem.builder()
                    .name(" ")
                    .material(Material.BLACK_STAINED_GLASS_PANE)
                    .role(RoleType.NONE)
                    .amount(1)
                    .build(),
            '=', DisplayItem.builder()
                    .name(" ")
                    .material(Material.GRAY_STAINED_GLASS_PANE)
                    .role(RoleType.NONE)
                    .amount(1)
                    .build()
    );

    @Comment("Ô thông tin trạng thái nạp ở giữa hàng trên cùng ('I'). Placeholder: {provider}, {rate}, {streak}, {code}, {happy_hour}")
    public DisplayItem infoItem = DisplayItem.builder()
            .material(Material.NETHER_STAR)
            .amount(1)
            .name("<gradient:#FF5F6D:#FFC371><bold>✦ Thông Tin Nạp VietQR</bold></gradient>")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>▸ Cổng thanh toán: <#38BDF8><bold>{provider}",
                    "<#94A3B8>▸ Tỷ lệ hiện tại: <#34D399><bold>1.000đ = {rate} xu",
                    "<#94A3B8>▸ Giờ Vàng: {happy_hour}",
                    "<#94A3B8>▸ Chuỗi nạp của bạn: <#FBBF24><bold>{streak} ngày",
                    "<#94A3B8>▸ Mã đang áp dụng: <#C084FC><bold>{code}",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━━",
                    "<#64748B>Mẹo: Dùng <white>/bank gift <tên> <tiền> <#64748B>để tặng bạn bè",
                    "<#FBBF24>▸ Click để xem hướng dẫn lệnh (/bank help)"
            ))
            .build();

    @Comment("Item mệnh giá gợi ý. Placeholder: {amount}, {coins}, {rate}, {provider}")
    public DisplayItem amountItem = DisplayItem.builder()
            .material(Material.EMERALD)
            .amount(1)
            .name("<#34D399><bold>✦ Nạp {amount}đ")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>▸ Nhận ngay: <#FBBF24><bold>+{coins} xu",
                    "<#94A3B8>▸ Tỷ lệ: <#38BDF8>1.000đ = {rate} xu",
                    "<#94A3B8>▸ Cổng: <white>{provider}",
                    "<#334155>━━━━━━━━━━━━━━━━━━",
                    "<#34D399>▸ Click để tạo mã VietQR ngay!"
            ))
            .build();

    public DisplayItem bundleItem = DisplayItem.builder()
            .material(Material.CHEST)
            .amount(1)
            .name("<#FBBF24><bold>🎁 Gói Nạp Đặc Biệt")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>Mua thẳng gói Tân Thủ, VIP,",
                    "<#94A3B8>Combo Key siêu hời qua VietQR!",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#FBBF24>▸ Click để mở Cửa hàng Gói Nạp"
            ))
            .build();

    public DisplayItem couponItem = DisplayItem.builder()
            .material(Material.NAME_TAG)
            .amount(1)
            .name("<#C084FC><bold>🏷 Mã Khuyến Mãi / Creator")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>▸ Mã đang dùng: <#FBBF24><bold>{code}",
                    "<#94A3B8>Nhập mã giảm giá hoặc mã ủng hộ",
                    "<#94A3B8>YouTuber / TikToker để nhận thêm xu!",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#C084FC>▸ Click để nhập / đổi mã"
            ))
            .build();

    public DisplayItem customAmountItem = DisplayItem.builder()
            .material(Material.ANVIL)
            .amount(1)
            .name("<#FACC15><bold>✎ Nhập Số Tiền Khác")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>Tự nhập số tiền VND tùy ý",
                    "<#94A3B8>▸ Chia hết cho: <white>1.000đ",
                    "<#94A3B8>▸ Tối thiểu: <white>{min}đ",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#FACC15>▸ Click để mở khung nhập"
            ))
            .build();

    public DisplayItem historyItem = DisplayItem.builder()
            .material(Material.BOOK)
            .amount(1)
            .name("<#38BDF8><bold>📜 Lịch Sử Nạp Tiền")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>Tra cứu toàn bộ các giao dịch",
                    "<#94A3B8>chuyển khoản & thẻ cào của bạn.",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#38BDF8>▸ Click để xem lịch sử"
            ))
            .build();

    public DisplayItem claimItem = DisplayItem.builder()
            .material(Material.ENDER_CHEST)
            .amount(1)
            .name("<#FBBF24><bold>🎁 Nhận Quà Đang Chờ ({count})")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>Bạn có <#FBBF24><bold>{count} <#94A3B8>phần thưởng chưa nhận",
                    "<#94A3B8>(khi offline, chưa login hoặc đầy túi).",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━━━",
                    "<#34D399>▸ Click để nhận ngay (/bank claim)!"
            ))
            .build();

    public DisplayItem cancelItem = DisplayItem.builder()
            .material(Material.BARRIER)
            .amount(1)
            .name("<#F87171><bold>✖ Hủy Phiên Đang Chờ")
            .lores(List.of(
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#94A3B8>Hủy mã VietQR hiện tại nếu bạn",
                    "<#94A3B8>muốn đổi mệnh giá hoặc gói khác.",
                    "<#334155>━━━━━━━━━━━━━━━━━━━━",
                    "<#F87171>▸ Click để hủy phiên nạp"
            ))
            .build();
}
