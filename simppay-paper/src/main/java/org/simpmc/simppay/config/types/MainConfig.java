package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import org.simpmc.simppay.data.GuiType;

@Configuration
public class MainConfig {
    @Comment("Bật log chi tiết (debug) ra console. Chỉ nên bật tạm thời khi cần kiểm tra lỗi, tắt (false) khi chạy server thật.")
    public boolean debug = false;
    @Comment("Thời gian gọi API kiểm tra thẻ và giao dịch ngân hàng, tính theo giây")
    public int intervalApiCall = 5;
    @Comment("Thời gian làm mới cache, được sử dụng cho placeholder và menu, tính theo giây")
    public int intervalRefreshCache = 5;
    @Comment({
            "Loại giao diện GUI mặc định khi người chơi mở /bank, /lichsunapthe, /napthe:",
            "- AUTO: Tự động chọn đẹp nhất theo client (Bedrock -> Form; Java 1.21.6+/26.x trên Paper 1.21.7+ -> Dialog; còn lại -> Menu rương)",
            "- MENU: Luôn dùng GUI Menu rương truyền thống (hỗ trợ mọi phiên bản 1.21.0 - 26.4+)",
            "- DIALOG: Ưu tiên GUI Dialog mới của Minecraft (tự chuyển về MENU nếu server/client chưa hỗ trợ)",
            "- CHAT: Không mở GUI khi gõ /bank (vẫn mở được bằng /bank menu hoặc /bank dialog)"
    })
    public GuiType guiType = GuiType.AUTO;
}
