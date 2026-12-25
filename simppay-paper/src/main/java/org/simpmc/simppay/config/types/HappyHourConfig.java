package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import net.kyori.adventure.bossbar.BossBar;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

@Configuration
public class HappyHourConfig {
    @Comment("Bật/tắt tự động kích hoạt Khung Giờ Vàng (Happy Hour) theo lịch cố định")
    public boolean enabled = false;

    @Comment("Múi giờ kiểm tra lịch (mặc định giờ Việt Nam Asia/Ho_Chi_Minh)")
    public String timezone = "Asia/Ho_Chi_Minh";

    @Comment({
            "Cộng dồn với promo-rate trong coins-config.yml hay lấy mức cao hơn?",
            "- false (khuyên dùng): Lấy max(promo-rate, happy-hour bonus) tránh cộng dồn quá tay",
            "- true: Cộng dồn cả hai"
    })
    public boolean stackWithManualPromo = false;

    @Comment("Hiển thị BossBar đếm ngược Khung Giờ Vàng cho toàn bộ người chơi online")
    public boolean showBossBar = true;

    @Comment("Tiêu đề BossBar. Placeholder: {name}, {percent}, {remaining}")
    public String bossBarTitle = "<gold><bold>★ GIỜ VÀNG {name} (+{percent}% XU) <gray>| <yellow>Còn {remaining}";

    public BossBar.Color bossBarColor = BossBar.Color.YELLOW;

    public BossBar.Overlay bossBarOverlay = BossBar.Overlay.PROGRESS;

    @Comment("Gửi thông báo toàn server khi Khung Giờ Vàng bắt đầu / kết thúc")
    public boolean broadcastAnnouncements = true;

    public String startMessage = "<gold><bold>★ KHUNG GIỜ VÀNG {name} ĐÃ BẮT ĐẦU!</bold> <yellow>Nạp ngay tại <white>/bank <yellow>để nhận thêm <green><bold>+{percent}% xu</bold><yellow> (còn {remaining})!";

    public String endMessage = "<gray>[SimpPay] Khung Giờ Vàng <white>{name} <gray>đã kết thúc. Hẹn gặp lại bạn ở khung giờ kế tiếp!";

    @Comment({
            "Danh sách lịch Khung Giờ Vàng:",
            "- days: ALL hoặc danh sách thứ (MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY)",
            "- start-time / end-time: định dạng HH:mm (hỗ trợ cả khung qua đêm VD 22:00 -> 01:00)",
            "- bonus-rate: tỷ lệ cộng thêm (0.2 = +20%, 0.5 = +50%, 1.0 = +100%)"
    })
    public List<HappyHourWindow> schedules = defaultSchedules();

    private static List<HappyHourWindow> defaultSchedules() {
        List<HappyHourWindow> list = new ArrayList<>();
        list.add(new HappyHourWindow(
                "Buổi Tối",
                new ArrayList<>(List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY")),
                "20:00",
                "22:00",
                0.2
        ));
        list.add(new HappyHourWindow(
                "Cuối Tuần Siêu Ưu Đãi",
                new ArrayList<>(List.of("SATURDAY", "SUNDAY")),
                "09:00",
                "23:00",
                0.35
        ));
        return list;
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

    @Configuration
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class HappyHourWindow {
        public String name = "Giờ Vàng";
        public List<String> days = new ArrayList<>(List.of("ALL"));
        public String startTime = "20:00";
        public String endTime = "22:00";
        public double bonusRate = 0.2;
    }
}
