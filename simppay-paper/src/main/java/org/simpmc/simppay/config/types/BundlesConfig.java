package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Configuration
public class BundlesConfig {
    @Comment("Bật/tắt cửa hàng Gói Nạp trực tiếp (/bank goi, /bank bundle)")
    public boolean enabled = true;

    @Comment("Tiêu đề giao diện Gói Nạp (Menu rương & Dialog)")
    public String menuTitle = "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#64748B>┃ <white>Gói Nạp Đặc Biệt";

    @Comment({
            "Danh sách các gói nạp trực tiếp bằng VietQR:",
            "- price-vnd: giá gói bằng VND (chia hết cho 1.000đ)",
            "- give-base-coins: có cộng thêm xu quy đổi chuẩn theo price-vnd hay chỉ trao thưởng của gói",
            "- bonus-coins: số xu tặng cố định đi kèm gói",
            "- max-purchases-per-player: số lần mua tối đa mỗi tài khoản (0 = không giới hạn)",
            "- max-purchases-per-ip: số lần mua tối đa mỗi địa chỉ IP (chống tạo nick crack clone; 0 = không giới hạn)",
            "- cooldown-days: chu kỳ làm mới giới hạn mua (0 = vĩnh viễn/trọn đời, 7 = theo tuần, 30 = theo tháng)",
            "- commands: lệnh console chạy khi thanh toán thành công ({player}, {bundle_id}, {bundle_name}, {amount}, {amount_formatted}, {coins} + PAPI)"
    })
    public Map<String, BundleEntry> bundles = defaultBundles();

    private static Map<String, BundleEntry> defaultBundles() {
        Map<String, BundleEntry> map = new LinkedHashMap<>();
        map.put("tan-thu", new BundleEntry(
                true,
                "<gold><bold>Gói Tân Thủ",
                Material.CHEST,
                20_000L,
                false,
                25L,
                1,
                0,
                0,
                new ArrayList<>(List.of(
                        "<gray>Ưu đãi đặc biệt dành cho người chơi mới!",
                        "<yellow>• <white>+25 xu ngay lập tức",
                        "<yellow>• <white>1x Bộ trang bị khởi đầu",
                        "<gray>Giới hạn: <white>1 lần / tài khoản"
                )),
                new ArrayList<>(List.of(
                        "tell %player_name% Cảm ơn bạn đã mua Gói Tân Thủ!"
                ))
        ));
        map.put("combo-key", new BundleEntry(
                true,
                "<aqua><bold>Gói Chìa Khóa Siêu Hời",
                Material.TRIPWIRE_HOOK,
                50_000L,
                false,
                60L,
                3,
                0,
                7,
                new ArrayList<>(List.of(
                        "<gray>Combo tiết kiệm dành cho dân cày!",
                        "<yellow>• <white>+60 xu",
                        "<yellow>• <white>Quà tặng chìa khóa đặc biệt",
                        "<gray>Giới hạn: <white>3 lần / 7 ngày"
                )),
                new ArrayList<>(List.of(
                        "tell %player_name% Cảm ơn bạn đã mua Gói Chìa Khóa Siêu Hời!"
                ))
        ));
        map.put("vip-thang", new BundleEntry(
                true,
                "<light_purple><bold>Gói VIP Tháng",
                Material.NETHER_STAR,
                100_000L,
                true,
                50L,
                1,
                0,
                30,
                new ArrayList<>(List.of(
                        "<gray>Đặc quyền VIP 30 ngày + nhận đủ xu quy đổi!",
                        "<yellow>• <white>Giữ nguyên 100% xu quy đổi + tặng thêm 50 xu",
                        "<yellow>• <white>Kích hoạt quyền lợi VIP 30 ngày",
                        "<gray>Giới hạn: <white>1 lần / 30 ngày"
                )),
                new ArrayList<>(List.of(
                        "tell %player_name% Chúc mừng bạn đã kích hoạt Gói VIP Tháng!"
                ))
        ));
        return map;
    }

    public Map.Entry<String, BundleEntry> findBundle(String rawId) {
        if (rawId == null || rawId.isBlank() || bundles == null || bundles.isEmpty()) {
            return null;
        }
        String needle = rawId.trim().toLowerCase(Locale.ROOT);
        for (Map.Entry<String, BundleEntry> entry : bundles.entrySet()) {
            if (entry.getKey() != null && entry.getKey().trim().toLowerCase(Locale.ROOT).equals(needle)) {
                return Map.entry(entry.getKey().trim(), entry.getValue());
            }
        }
        return null;
    }

    @Configuration
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class BundleEntry {
        public boolean enabled = true;
        public String displayName = "<gold><bold>Gói Nạp";
        public Material material = Material.CHEST;
        public long priceVnd = 20_000L;
        public boolean giveBaseCoins = false;
        public long bonusCoins = 0L;
        public int maxPurchasesPerPlayer = 0;
        public int maxPurchasesPerIp = 0;
        public int cooldownDays = 0;
        public List<String> description = new ArrayList<>();
        public List<String> commands = new ArrayList<>();

        public BundleEntry(
                boolean enabled,
                String displayName,
                Material material,
                long priceVnd,
                boolean giveBaseCoins,
                long bonusCoins,
                int maxPurchasesPerPlayer,
                int cooldownDays,
                List<String> description,
                List<String> commands
        ) {
            this(enabled, displayName, material, priceVnd, giveBaseCoins, bonusCoins,
                    maxPurchasesPerPlayer, 0, cooldownDays, description, commands);
        }
    }
}
