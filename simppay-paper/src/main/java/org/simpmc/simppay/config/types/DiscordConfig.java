package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;

@Configuration
public class DiscordConfig {
    @Comment("Bật/tắt gửi thông báo giao dịch & cảnh báo sự cố về Discord Webhook")
    public boolean enabled = false;

    @Comment("URL Webhook kênh lịch sử nạp tiền chính (VD: https://discord.com/api/webhooks/...)")
    public String webhookUrl = "";

    @Comment({
            "(Tùy chọn) URL Webhook riêng cho kênh cảnh báo Admin (lỗi cộng xu, nạp thiếu, lỗi token, quá hạn poll)",
            "Nếu để trống, cảnh báo sẽ gửi về webhook-url chính ở trên"
    })
    public String auditWebhookUrl = "";

    @Comment("Tên server hiển thị ở chân Embed Discord")
    public String serverName = "SimpPay Server";

    @Comment("Gửi thông báo khi có giao dịch nạp thành công")
    public boolean notifySuccess = true;

    @Comment("Gửi thông báo cho giao dịch chuyển khoản ngân hàng (PayOS / SePay)")
    public boolean notifyBank = true;

    @Comment("Gửi thông báo cho giao dịch thẻ cào")
    public boolean notifyCard = true;

    @Comment("Gửi cảnh báo sự cố tiền thật ([SimpPay-Audit]: nạp thiếu, nạp dư, lỗi PlayerPoints, lỗi API token)")
    public boolean notifyAuditAlerts = true;

    @Comment("Màu Embed giao dịch thành công (mã thập phân RGB, mặc định xanh ngọc 3066993 = #2ECC71)")
    public int successColor = 0x2ECC71;

    @Comment("Màu Embed cảnh báo (mã thập phân RGB, mặc định vàng cam 15965202 = #F39C12)")
    public int warningColor = 0xF39C12;

    @Comment("Màu Embed lỗi nghiêm trọng (mã thập phân RGB, mặc định đỏ 15158332 = #E74C3C)")
    public int errorColor = 0xE74C3C;
}
