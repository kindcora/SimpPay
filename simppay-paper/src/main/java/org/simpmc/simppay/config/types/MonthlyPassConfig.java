package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class MonthlyPassConfig {
    @Comment({
            "Bật/tắt hệ thống Thẻ Tháng 30 Ngày (kiểu Welkin Moon — /bank pass)",
            "Người chơi mua 1 lần qua VietQR, nhận ngay quà kích hoạt và vào game bấm nhận thưởng mỗi ngày!"
    })
    public boolean enabled = true;

    @Comment("Tên hiển thị của Thẻ Tháng trong GUI Menu, Native Dialog và Bedrock Form")
    public String displayName = "<gradient:#FBBF24:#F472B6><bold>✦ Thẻ Tháng VIP 30 Ngày</bold></gradient>";

    @Comment("Giá bán Thẻ Tháng (VND, chia hết cho 1.000đ)")
    public long priceVnd = 50_000L;

    @Comment("Số ngày hiệu lực cho mỗi lần mua/gia hạn Thẻ Tháng")
    public int durationDays = 30;

    @Comment("Tổng số ngày cộng dồn tối đa khi gia hạn sớm (chống mua dư quá mức)")
    public int maxStackDays = 180;

    @Comment("Số xu tặng NGAY lập tức khi kích hoạt hoặc gia hạn Thẻ Tháng")
    public long instantCoins = 30L;

    @Comment("Lệnh chạy NGAY khi mua/gia hạn Thẻ Tháng (hỗ trợ {player}, {days}, {expires_days})")
    public List<String> instantCommands = new ArrayList<>(List.of(
            "tell {player} Cam on ban da kich hoat The Thang VIP ({days} ngay)!"
    ));

    @Comment("Số xu nhận được MỖI NGÀY khi bấm /bank pass claim (VD: 30 + 30x5 = 180 xu, lời gấp ~2.4 lần!)")
    public long dailyCoins = 5L;

    @Comment("Lệnh chạy MỖI NGÀY khi nhận quà Thẻ Tháng (VD: crate give {player} daily 1)")
    public List<String> dailyCommands = new ArrayList<>();

    @Comment("Giới hạn số tài khoản cùng IP đang sở hữu Thẻ Tháng (0 = không giới hạn, khuyên dùng 1-2 trên server crack)")
    public int maxActivePerIp = 0;

    @Comment("Nhắc gia hạn khi vào game nếu Thẻ Tháng còn <= số ngày này (0 = tắt nhắc)")
    public int renewalReminderDays = 3;

    @Comment("Múi giờ reset ngày nhận quà Thẻ Tháng (mặc định giờ Việt Nam GMT+7)")
    public String timezone = "Asia/Ho_Chi_Minh";
}
