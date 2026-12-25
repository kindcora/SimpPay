package org.simpmc.simppay.config.types.banking;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import org.simpmc.simppay.config.annotations.Folder;

@Configuration
@Folder("banking/sepay")
public class SepayConfig {
    @Comment({
            "API Token lấy tại my.sepay.vn -> Cấu hình công ty -> API Access",
            "Dùng chung cho cả SePay API v2 (mặc định) và v1"
    })
    public String apiToken = "your-sepay-api-token";

    @Comment({
            "Mã BIN 6 chữ số của ngân hàng nhận tiền (dùng để tạo mã VietQR trên bản đồ trong game)",
            "Một số mã BIN phổ biến:",
            "- MB Bank: 970422 | Vietcombank: 970436 | VietinBank: 970415",
            "- BIDV: 970418 | ACB: 970416 | Techcombank: 970407",
            "- VPBank: 970432 | TPBank: 970423 | Sacombank: 970403"
    })
    public String bankBin = "970422";

    @Comment({
            "Mã/tên ngắn ngân hàng dùng cho link ảnh QR dự phòng (VD: MB, VCB, BIDV, ACB, TCB)",
            "Nếu để trống, plugin sẽ tự dùng bank-bin"
    })
    public String bankCode = "MB";

    @Comment("Số tài khoản ngân hàng nhận tiền (hoặc số tài khoản ảo VA)")
    public String accountNumber = "your-account-number";

    @Comment({
            "(Tùy chọn) UUID bank_account_id trên SePay API v2 để lọc theo đúng tài khoản",
            "Để trống nếu chỉ dùng 1 tài khoản hoặc lọc theo account-number"
    })
    public String bankAccountId = "";

    @Comment({
            "Tiền tố nội dung chuyển khoản (chỉ chữ cái A-Z và số, không dấu, không khoảng trắng)",
            "Plugin sẽ tự sinh mã giao dịch dạng: SP000001, SP000002..."
    })
    public String descriptionPrefix = "SP";

    @Comment({
            "Đường dẫn API SePay:",
            "- Production v2 (khuyên dùng): https://userapi.sepay.vn/v2",
            "- Sandbox v2 (test): https://userapi-sandbox.sepay.vn/v2",
            "- Legacy v1: https://my.sepay.vn/userapi"
    })
    public String apiBaseUrl = "https://userapi.sepay.vn/v2";

    @Comment("Kiểu giao diện link ảnh QR dự phòng: compact, qronly, standee hoặc để trống")
    public String qrTemplate = "compact";
}
