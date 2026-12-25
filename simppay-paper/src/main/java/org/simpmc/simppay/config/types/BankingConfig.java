package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import org.simpmc.simppay.config.annotations.Folder;
import org.simpmc.simppay.handler.data.BankAPI;

import java.util.List;

@Configuration
@Folder("banking")
public class BankingConfig {
    @Comment("Dịch vụ cổng banking: PAYOS, SEPAY")
    public BankAPI bankApi = BankAPI.PAYOS;

    @Comment("Thời gian chờ thanh toán ngân hàng (giây)")
    public int bankingTimeout = 60 * 5; // 5 minutes

    @Comment("Số tiền nạp chuyển khoản tối thiểu (VND)")
    public int minBanking = 10000;

    @Comment("Số tiền nạp chuyển khoản tối đa mỗi lần (VND, giới hạn Napas247 <= 500,000,000)")
    public long maxBanking = 500_000_000L;

    @Comment("Các mức nạp gợi ý hiển thị khi tab-complete lệnh /bank")
    public List<Long> suggestedAmounts = List.of(10000L, 20000L, 50000L, 100000L, 200000L, 500000L);
}
