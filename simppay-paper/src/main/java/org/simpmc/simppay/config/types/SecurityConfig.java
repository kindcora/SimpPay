package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class SecurityConfig {
    @Comment({
            "=== BẢO VỆ ĐĂNG NHẬP SERVER CRACK (AuthMe / nLogin / OpeNLogin) ===",
            "Tự động phát hiện plugin đăng nhập (AuthMeReloaded, nLogin, OpeNLogin).",
            "Nếu bật, người chơi CHƯA /login sẽ bị chặn toàn bộ lệnh nạp, GUI, Dialog, Form và lệnh admin."
    })
    public boolean requireAuthPluginLogin = true;

    @Comment("Thông báo khi người chơi chưa đăng nhập AuthMe/nLogin mà dùng lệnh SimpPay")
    public String unauthenticatedMessage = "<color:#ff5555>Vui lòng đăng nhập tài khoản (AuthMe/nLogin) trước khi thực hiện giao dịch!";

    @Comment({
            "=== HÀNG ĐỢI NHẬN THƯỞNG AN TOÀN KHI OFFLINE / CHƯA LOGIN ===",
            "Rất quan trọng cho server crack dùng AuthMe (protectInventoryBeforeLogin: true)!",
            "Nếu tiền về khi người chơi đang offline hoặc chưa /login, lệnh trao đồ/key/gói sẽ được lưu vào DB",
            "và chỉ chạy sau khi người chơi online + đã đăng nhập thành công (tránh bị AuthMe xóa mất vật phẩm)."
    })
    public boolean queueCommandsWhenOfflineOrUnauthenticated = true;

    @Comment("Tự động trả thưởng đang chờ ngay khi người chơi vào server & đăng nhập thành công")
    public boolean autoDeliverPendingOnAuthLogin = true;

    @Comment("Độ trễ (tick, 20 tick = 1 giây) sau khi đăng nhập trước khi tự động trả thưởng (nên >= 40 để AuthMe khôi phục túi đồ xong)")
    public long pendingRewardAutoDeliverDelayTicks = 40L;

    @Comment({
            "Số ô trống tối thiểu trong túi đồ để tự động trả thưởng (0 = không kiểm tra, luôn trao ngay sau khi đăng nhập).",
            "Nếu đặt > 0 (VD: 4) và túi đồ đầy, người chơi sẽ được nhắc dọn túi rồi gõ /bank claim."
    })
    public int pendingRewardMinFreeInventorySlots = 0;

    @Comment("Thông báo khi người chơi còn phần thưởng chưa nhận lúc vào server")
    public String pendingRewardNotifyMessage = "<gold><bold>🎁 Bạn có <yellow>{count} <gold>phần thưởng nạp tiền đang chờ nhận! <gray>(Gõ <white>/bank claim <gray>nếu chưa tự động nhận)";

    @Comment("Thông báo khi túi đồ không đủ ô trống để nhận thưởng đang chờ")
    public String pendingRewardFullInventoryMessage = "<color:#ffaa00>⚠ Túi đồ cần ít nhất <white>{slots} <color:#ffaa00>ô trống để nhận phần thưởng nạp tiền! Hãy dọn túi rồi gõ <white>/bank claim<color:#ffaa00>.";

    @Comment("Thông báo sau khi nhận xong phần thưởng đang chờ")
    public String pendingRewardDeliveredMessage = "<green><bold>✔ Đã trao thành công <yellow>{count} <green>phần thưởng nạp tiền đang chờ!";

    @Comment({
            "=== CHỐNG FARM NICK CLONE (ANTI-ALT IP GUARD) ===",
            "IP người chơi luôn được băm bằng SHA-256 + salt (không lưu IP gốc dạng văn bản).",
            "Hãy đổi ip-hash-salt thành chuỗi bí mật riêng (và đặt GIỐNG NHAU trên tất cả sub-server nếu dùng mạng đa cụm)."
    })
    public String ipHashSalt = "simppay-change-this-secret-salt";

    @Comment("Chặn Creator tự tạo nick clone cùng IP (hoặc dùng đúng tên mình) để tự nhập mã Creator ăn kép hoa hồng")
    public boolean blockCreatorSelfReferralSameIp = true;

    @Comment({
            "Giới hạn số lần nhận Quà Nạp Lần Đầu (naplandau.yml) trên cùng 1 địa chỉ IP.",
            "0 = không giới hạn theo IP (khuyên để 0 nếu server có nhiều khách chơi quán net; đặt 1-2 để chặn farm nick clone)."
    })
    public int maxFirstChargePerIp = 0;

    @Comment({
            "Danh sách IP (hoặc tiền tố IP như '192.168.') được miễn giới hạn Anti-Alt IP (VD: IP quán net, localhost)."
    })
    public List<String> exemptIps = new ArrayList<>(List.of("127.0.0.1", "::1"));

    @Comment({
            "=== KHÓA LỆNH ADMIN NHẠY CẢM (CHỐNG LỘ MẬT KHẨU / HACK OP) ===",
            "Khi bật, các lệnh cực kỳ nhạy cảm (fakebank, fakecard, deleteplayer, migrateuuid) CHỈ chạy được từ Console",
            "hoặc từ người chơi nằm trong danh sách sensitive-admin-whitelist bên dưới (và đã đăng nhập AuthMe/nLogin)."
    })
    public boolean consoleOnlySensitiveAdmin = true;

    @Comment("Khóa cả lệnh /simppayadmin reconcile chỉ chạy từ Console / whitelist (mặc định false để admin hỗ trợ nhanh trong game)")
    public boolean consoleOnlyReconcile = false;

    @Comment({
            "Danh sách tên người chơi (khớp chính xác hoa/thường) hoặc UUID được phép chạy lệnh admin nhạy cảm trong game.",
            "Để trống = CHỈ Console được phép chạy fakebank, fakecard, deleteplayer, migrateuuid."
    })
    public List<String> sensitiveAdminWhitelist = new ArrayList<>();

    @Comment("Gửi cảnh báo đỏ tới Discord Webhook mỗi khi có lệnh admin nhạy cảm được chạy hoặc bị chặn")
    public boolean alertDiscordOnSensitiveAdmin = true;

    @Comment("Cảnh báo trong console khi khởi động nếu phát hiện cấu hình server crack/proxy có rủi ro lệch UUID")
    public boolean warnOnCrackedProxyMisconfig = true;
}
