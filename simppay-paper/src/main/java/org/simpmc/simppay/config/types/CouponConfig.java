package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Configuration
public class CouponConfig {
    @Comment("Bật/tắt hệ thống Mã khuyến mãi (Coupon) và Mã Creator/Affiliate (/bank code <mã>)")
    public boolean enabled = true;

    @Comment("Múi giờ kiểm tra hạn sử dụng mã (mặc định Asia/Ho_Chi_Minh)")
    public String timezone = "Asia/Ho_Chi_Minh";

    @Comment({
            "Danh sách mã khuyến mãi & mã Creator (tự chuẩn hóa chữ HOA khi người chơi nhập).",
            "- bonus-percent: % xu thưởng thêm trên số xu cơ bản (VD: 10.0 = +10% xu)",
            "- bonus-coins: số xu cộng thẳng thêm (VD: 20 = +20 xu)",
            "- min-amount: số tiền nạp tối thiểu (VND) để áp dụng mã",
            "- max-total-uses: giới hạn tổng lượt dùng toàn server (0 = không giới hạn)",
            "- max-uses-per-player: giới hạn lượt dùng/tài khoản (0 = không giới hạn, phù hợp mã Creator)",
            "- max-uses-per-ip: giới hạn lượt dùng/địa chỉ IP (chống tạo nick crack clone; 0 = không giới hạn)",
            "- expires-at: hạn dùng định dạng dd/MM/yyyy HH:mm (để trống = vĩnh viễn)",
            "- creator-name: tên YouTuber/TikToker (để trống nếu là mã giảm giá thường)",
            "- creator-commission-percent: % hoa hồng doanh thu ghi nhận cho Creator (VD: 5.0 = 5%)"
    })
    public Map<String, CouponEntry> coupons = defaultCoupons();

    private static Map<String, CouponEntry> defaultCoupons() {
        Map<String, CouponEntry> map = new LinkedHashMap<>();
        map.put("WELCOME10", new CouponEntry(
                true,
                10.0,
                0L,
                20_000L,
                0,
                1,
                0,
                "",
                "",
                0.0,
                new ArrayList<>()
        ));
        map.put("CREATOR_DEMO", new CouponEntry(
                false,
                5.0,
                0L,
                10_000L,
                0,
                0,
                0,
                "",
                "DemoCreator",
                5.0,
                new ArrayList<>()
        ));
        return map;
    }

    public ZoneId resolveZoneId() {
        if (timezone == null || timezone.isBlank()) {
            return ZoneId.of("Asia/Ho_Chi_Minh");
        }
        try {
            return ZoneId.of(timezone.trim());
        } catch (Exception ignored) {
            return ZoneId.of("Asia/Ho_Chi_Minh");
        }
    }

    public Map.Entry<String, CouponEntry> findCode(String rawCode) {
        if (rawCode == null || rawCode.isBlank() || coupons == null || coupons.isEmpty()) {
            return null;
        }
        String normalized = rawCode.trim().toUpperCase(Locale.ROOT);
        for (Map.Entry<String, CouponEntry> entry : coupons.entrySet()) {
            if (entry.getKey() != null && entry.getKey().trim().toUpperCase(Locale.ROOT).equals(normalized)) {
                return Map.entry(normalized, entry.getValue());
            }
        }
        return null;
    }

    @Configuration
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class CouponEntry {
        public boolean enabled = true;
        public double bonusPercent = 10.0;
        public long bonusCoins = 0L;
        public long minAmount = 10_000L;
        public int maxTotalUses = 0;
        public int maxUsesPerPlayer = 1;
        public int maxUsesPerIp = 0;
        public String expiresAt = "";
        public String creatorName = "";
        public double creatorCommissionPercent = 0.0;
        public List<String> bonusCommands = new ArrayList<>();

        public CouponEntry(
                boolean enabled,
                double bonusPercent,
                long bonusCoins,
                long minAmount,
                int maxTotalUses,
                int maxUsesPerPlayer,
                String expiresAt,
                String creatorName,
                double creatorCommissionPercent,
                List<String> bonusCommands
        ) {
            this(enabled, bonusPercent, bonusCoins, minAmount, maxTotalUses, maxUsesPerPlayer,
                    0, expiresAt, creatorName, creatorCommissionPercent, bonusCommands);
        }

        public boolean isCreatorCode() {
            return creatorName != null && !creatorName.isBlank();
        }
    }
}
