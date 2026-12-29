package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Configuration
public class VipTierConfig {
    @Comment({
            "Bật/tắt hệ thống Hạng VIP Tự Động theo tổng tiền đã nạp tích lũy",
            "Người chơi càng nạp nhiều càng tự lên hạng VIP, mở khóa thưởng % xu vĩnh viễn cho các lần nạp sau",
            "và thanh tiến độ kích nạp ngay trong giao diện /bank!"
    })
    public boolean enabled = true;

    @Comment("Thông báo vinh danh toàn server khi người chơi thăng hạng VIP mới")
    public boolean broadcastRankUp = true;

    @Comment({
            "Danh sách các bậc VIP (tự động sắp xếp theo required-vnd tăng dần).",
            "Các biến hỗ trợ trong commands: {player}, {tier_id}, {tier_name}, {required}, {bonus_percent}"
    })
    public List<VipTierEntry> tiers = defaultTiers();

    public List<VipTierEntry> getSortedValidTiers() {
        if (tiers == null || tiers.isEmpty()) {
            return List.of();
        }
        return tiers.stream()
                .filter(t -> t != null && t.getId() != null && !t.getId().isBlank() && t.getRequiredVnd() > 0L)
                .sorted(Comparator.comparingLong(VipTierEntry::getRequiredVnd))
                .toList();
    }

    private static List<VipTierEntry> defaultTiers() {
        List<VipTierEntry> list = new ArrayList<>();
        list.add(new VipTierEntry(
                "vip1",
                "<#34D399><bold>VIP I</bold>",
                100_000L,
                5.0,
                List.of("tell {player} Chuc mung ban dat hang VIP I (+5% xu vinh vien)!")
        ));
        list.add(new VipTierEntry(
                "vip2",
                "<#38BDF8><bold>VIP II</bold>",
                300_000L,
                10.0,
                List.of("tell {player} Chuc mung ban dat hang VIP II (+10% xu vinh vien)!")
        ));
        list.add(new VipTierEntry(
                "vip3",
                "<#FBBF24><bold>VIP III</bold>",
                1_000_000L,
                15.0,
                List.of("tell {player} Chuc mung ban dat hang VIP III (+15% xu vinh vien)!")
        ));
        list.add(new VipTierEntry(
                "svip",
                "<#F472B6><bold>SVIP</bold>",
                3_000_000L,
                20.0,
                List.of("tell {player} Chuc mung ban dat hang SVIP (+20% xu vinh vien)!")
        ));
        return list;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Configuration
    public static class VipTierEntry {
        @Comment("Mã bậc VIP duy nhất (chữ thường không dấu, VD: vip1, vip2, svip)")
        private String id = "vip1";

        @Comment("Tên hiển thị MiniMessage trong GUI /bank và PlaceholderAPI")
        private String displayName = "<#34D399><bold>VIP I</bold>";

        @Comment("Tổng tiền nạp tích lũy tối thiểu (VND) để đạt bậc VIP này")
        private long requiredVnd = 100_000L;

        @Comment("Phần trăm thưởng thêm xu vĩnh viễn cho các giao dịch nạp sau (VD: 5.0 = +5% xu)")
        private double bonusPercent = 5.0;

        @Comment("Danh sách lệnh console chạy MỘT LẦN duy nhất khi đạt bậc VIP (VD: lp user {player} parent add vip1)")
        private List<String> commands = new ArrayList<>();
    }
}
