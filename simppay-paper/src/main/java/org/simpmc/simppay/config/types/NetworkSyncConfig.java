package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;

@Configuration
public class NetworkSyncConfig {
    @Comment({
            "Bật/tắt đồng bộ đa cụm server (Velocity / BungeeCord Network).",
            "Khi bật: chặn tạo 2 phiên VietQR trùng nhau khi người chơi đổi cụm, đồng thời đồng bộ cache/mốc nạp và thông báo nạp toàn network."
    })
    public boolean enabled = false;

    @Comment("Tên định danh duy nhất của cụm server này (VD: lobby-1, skyblock-1, survival-1)")
    public String serverId = "survival-1";

    @Comment({
            "Chế độ đồng bộ:",
            "- MYSQL: Dùng chung database MySQL (bảng active_payment_locks) để khóa phiên xuyên cụm — không cần cài Redis",
            "- REDIS: Dùng Redis Pub/Sub + khóa phân tán SET NX EX (đồng bộ thông báo & mốc nạp tức thì toàn network, tự lùi về MySQL nếu Redis gián đoạn)"
    })
    public String mode = "MYSQL";

    @Comment("Cấu hình máy chủ Redis (chỉ dùng khi mode: REDIS)")
    public String redisHost = "127.0.0.1";
    public int redisPort = 6379;
    public String redisUsername = "";
    public String redisPassword = "";
    public int redisDatabase = 0;
    public String redisChannel = "simppay:events";
    public int redisTimeoutMs = 3000;

    @Comment("Thời gian giữ khóa phiên nạp xuyên cụm (giây, khuyên dùng >= banking-timeout)")
    public int sessionLockTtlSeconds = 600;

    @Comment("Thông báo chặn khi người chơi đang có phiên nạp mở ở cụm server khác ({server})")
    public String lockedOnOtherServerMessage = "<color:#ff5555>Bạn đang có một phiên nạp VietQR chờ thanh toán tại cụm <yellow>{server}<color:#ff5555>! Vui lòng quay lại cụm đó hoàn tất hoặc hủy bằng <white>/bank cancel<color:#ff5555>.";

    @Comment("Phát thông báo nạp tiền thành công sang các cụm server khác (khi dùng mode: REDIS)")
    public boolean broadcastDeposits = true;

    @Comment("Mẫu tin nhắn phát toàn mạng. Placeholder: {player}, {amount}, {amount_formatted}, {coins}, {server}, {type}")
    public String broadcastMessage = "<gold><bold>[SimpPay]</bold> <yellow>{player} <gray>vừa nạp <green><bold>{amount_formatted}đ</bold> <gray>tại cụm <aqua>{server}<gray>!";

    @Comment("Tự động làm mới cache tổng nạp và mốc nạp toàn server khi cụm khác có giao dịch thành công")
    public boolean syncMilestonesAndCache = true;

    public boolean isRedisMode() {
        return mode != null && "REDIS".equalsIgnoreCase(mode.trim());
    }
}
