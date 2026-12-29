package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class CelebrationConfig {
    @Comment({
            "Bật/tắt hiệu ứng Vinh Danh Đại Gia (pháo hoa an toàn không gây sát thương, Title, nút [👏 Cảm ơn])",
            "Giúp tạo không khí sôi động, tôn vinh người nạp lớn và kích thích cả server nạp theo!"
    })
    public boolean enabled = true;

    @Comment("Mốc nạp tối thiểu (VND) để kích hoạt Vinh Danh Đại Gia (mặc định: 100.000đ)")
    public long minCelebrateAmountVnd = 100_000L;

    @Comment("Bắn pháo hoa trang trí quanh người nạp (đã chặn 100% sát thương lên người chơi & thú nuôi)")
    public boolean spawnFireworks = true;

    @Comment("Hiển thị Title ăn mừng trên màn hình người nạp")
    public boolean showTitleToDonor = true;

    @Comment("Gửi thông báo vinh danh kèm nút bấm [👏 Cảm ơn] tới toàn server online")
    public boolean broadcastBigDeposit = true;

    @Comment("Bật nút bấm [👏 Cảm ơn <tên>] trong chat để mọi người gửi lời chúc và nhận quà nhỏ")
    public boolean thankButtonEnabled = true;

    @Comment("Thời gian mở nút [👏 Cảm ơn] sau mỗi giao dịch lớn (giây)")
    public int thankWindowSeconds = 60;

    @Comment("Giới hạn tối đa số lượt bấm Cảm Ơn được nhận thưởng cho mỗi giao dịch (chống farm)")
    public int maxThankRewardsPerDeposit = 25;

    @Comment("Số xu thưởng nhỏ cho người chơi bấm Cảm Ơn (0 = không cộng xu, chỉ chạy thanker-commands hoặc chúc mừng)")
    public long thankerBonusCoins = 0L;

    @Comment("Lệnh chạy cho người chơi bấm [👏 Cảm ơn] (hỗ trợ {player}, {donor}, {amount_formatted}; VD: give {player} emerald 1)")
    public List<String> thankerCommands = new ArrayList<>();

    @Comment("Số xu thưởng nhỏ tặng thêm cho Đại Gia với mỗi người chơi bấm Cảm Ơn (0 = tắt)")
    public long donorBonusCoinsPerThank = 0L;

    @Comment({
            "=== MỤC TIÊU NẠP CỘNG ĐỒNG (COMMUNITY DONATION GOAL) ===",
            "Mọi giao dịch nạp thật trên server sẽ cộng dồn vào thanh tiến độ chung.",
            "Khi chạm mốc, server tự động nổ sự kiện (Key All / Drop Party / Booster) và tự đặt lại chu kỳ mới!"
    })
    public boolean communityGoalEnabled = true;

    @Comment("Mục tiêu tổng nạp toàn server mỗi chu kỳ (VND, mặc định: 2.000.000đ)")
    public long communityGoalTargetVnd = 2_000_000L;

    @Comment("Hiển thị BossBar tiến độ Mục Tiêu Cộng Đồng trên màn hình (tắt mặc định để giao diện gọn, vẫn hiện trong /bank & PAPI)")
    public boolean communityGoalShowBossBar = false;

    @Comment("Tiêu đề BossBar Mục Tiêu Cộng Đồng (hỗ trợ {current}, {target}, {remaining}, {percent})")
    public String communityGoalTitle = "<gradient:#F59E0B:#F43F5E><bold>★ MỤC TIÊU CỘNG ĐỒNG:</bold></gradient> <white>{current}đ <gray>/ <#34D399>{target}đ <gray>({percent}%)";

    @Comment("Lệnh chạy toàn server mỗi khi chạm Mục Tiêu Cộng Đồng (VD: crate key all vote 1)")
    public List<String> communityGoalCommands = new ArrayList<>(List.of(
            "say ★ MUC TIEU CONG DONG SIMPPAY DA DAT MOC! Cam on toan the nguoi choi!"
    ));
}
