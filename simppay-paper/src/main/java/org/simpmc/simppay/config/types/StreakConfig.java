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
import java.util.Map;

@Configuration
public class StreakConfig {
    @Comment("Bật/tắt hệ thống chuỗi nạp liên tiếp theo ngày (Streak)")
    public boolean enabled = true;

    @Comment("Số tiền nạp tối thiểu (VND) trong một giao dịch để được tính giữ/tăng chuỗi ngày hôm đó")
    public long minDailyAmount = 10_000L;

    @Comment("Múi giờ tính mốc qua ngày (mặc định giờ Việt Nam Asia/Ho_Chi_Minh)")
    public String timezone = "Asia/Ho_Chi_Minh";

    @Comment("Thông báo khi người chơi tăng chuỗi nạp thành công ({streak}, {next_milestone})")
    public String streakIncrementMessage = "<gold><bold>🔥 Chuỗi nạp:</bold> <yellow>Bạn đã đạt chuỗi <white>{streak} ngày <yellow>liên tiếp!";

    @Comment("Thông báo khi người chơi nhận thưởng mốc chuỗi ({streak}, {bonus_coins})")
    public String streakRewardMessage = "<green><bold>🎁 Thưởng chuỗi {streak} ngày:</bold> <yellow>Bạn nhận được thêm phần thưởng đặc biệt!";

    @Comment({
            "Danh sách mốc thưởng chuỗi nạp (key = số ngày liên tiếp, VD: 3, 7, 14, 30).",
            "Hỗ trợ placeholder trong commands: {player}, {streak}, {amount}, {bonus_coins} và PlaceholderAPI."
    })
    public Map<Integer, StreakReward> rewards = defaultRewards();

    private static Map<Integer, StreakReward> defaultRewards() {
        Map<Integer, StreakReward> map = new LinkedHashMap<>();
        map.put(3, new StreakReward(
                5L,
                new ArrayList<>(List.of("tell %player_name% Chúc mừng bạn đạt chuỗi nạp 3 ngày liên tiếp!"))
        ));
        map.put(7, new StreakReward(
                15L,
                new ArrayList<>(List.of("tell %player_name% Chúc mừng bạn đạt chuỗi nạp 7 ngày liên tiếp!"))
        ));
        map.put(14, new StreakReward(
                35L,
                new ArrayList<>(List.of("tell %player_name% Chúc mừng bạn đạt chuỗi nạp 14 ngày liên tiếp!"))
        ));
        map.put(30, new StreakReward(
                100L,
                new ArrayList<>(List.of("tell %player_name% Chúc mừng bạn đạt chuỗi nạp 30 ngày liên tiếp!"))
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

    public int findNextMilestone(int currentStreak) {
        if (rewards == null || rewards.isEmpty()) {
            return 0;
        }
        int best = Integer.MAX_VALUE;
        for (Integer day : rewards.keySet()) {
            if (day != null && day > currentStreak && day < best) {
                best = day;
            }
        }
        return best == Integer.MAX_VALUE ? 0 : best;
    }

    @Configuration
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class StreakReward {
        @Comment("Số xu thưởng thêm ngay khi chạm mốc chuỗi này (0 nếu chỉ dùng commands)")
        public long bonusCoins = 0L;

        @Comment("Các lệnh console chạy khi đạt mốc chuỗi")
        public List<String> commands = new ArrayList<>();
    }
}
