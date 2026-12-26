package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import net.kyori.adventure.key.Key;
import org.simpmc.simppay.config.types.data.SoundConfig;
import org.simpmc.simppay.data.PaymentStatus;

import java.util.Map;

@Configuration
public class MessageConfig {

    // <gradient:#f9535c:#FCD05C>SimpPay</gradient>
    @Comment({"Tất cả message đều hỗ trợ PlaceholderAPI dưới dạng [papi:<placeholder>]",
            "Không điền % %, ví dụ <papi:player_name>"})
    public String prefix = "<gradient:#FF5F6D:#FFC371><bold>✦ SimpPay</bold></gradient> <#475569>┃ <reset>";

    public String configReloaded = "<#34D399>✔ Đã tải lại toàn bộ cấu hình thành công!";

    public String pendingCard = "<#FBBF24>⏳ Thẻ của bạn đang được hệ thống xử lý, vui lòng chờ trong giây lát...";

    public String cardDisabled = "<#F87171>✖ Nạp thẻ cào hiện đang tạm tắt! <#94A3B8>Hãy dùng <click:run_command:'/bank'><#38BDF8><bold>/bank</bold></click> <#94A3B8>để nạp VietQR (nhận nhiều xu hơn)!";

    public String failedCard = "<#F87171>✖ Nạp thẻ thất bại! Vui lòng kiểm tra lại mệnh giá, serial và mã thẻ.";

    public String wrongPriceCard = "<#FBBF24>⚠ Bạn đã chọn sai mệnh giá thẻ cào — hệ thống đã cộng theo mệnh giá thực <white><bold><amount>đ</bold><#FBBF24>!";

    public String successPayment = "<#34D399><bold>✔ Nạp tiền thành công!</bold> <#94A3B8>Đã ghi nhận giao dịch <white><bold><amount>đ</bold> <#94A3B8>vào tài khoản của bạn!";

    public String cancelBanking = "<#F87171>✖ Đã hủy phiên chuyển khoản VietQR đang chờ.";

    public String existBankingSession = "<#FBBF24>⚠ Bạn đang có một phiên VietQR chờ thanh toán! <#94A3B8>Gõ <click:run_command:'/bank cancel'><#F87171><bold>/bank cancel</bold></click> <#94A3B8>nếu muốn tạo mã mới.";

    public String noExistBankingSession = "<#F87171>✖ Bạn chưa có phiên nạp nào đang chờ! <#94A3B8>Dùng <click:run_command:'/bank'><#38BDF8><bold>/bank</bold></click> <#94A3B8>để mở giao diện nạp.";

    public String pendingBank = "<#34D399>✦ Đã tạo mã VietQR! <#94A3B8>Hãy quét bản đồ QR trên tay hoặc sao chép thông tin chuyển khoản bên dưới.";

    public String promptPaymentLink = "<#94A3B8>▸ Link ảnh QR / Thanh toán: <#38BDF8><bold><click:open_url:'<link>'><hover:show_text:'<aqua>Bấm để mở trang QR trên trình duyệt'>[🔗 Bấm Mở Trang VietQR]</hover></click></bold>";

    public String bankTransferInfo = "<#94A3B8>▸ CK thủ công: <white>STK: <click:copy_to_clipboard:'<account>'><hover:show_text:'<green>Bấm để sao chép STK'><#38BDF8><bold><account></bold></hover></click> <#475569>┃ <white>Tiền: <#34D399><bold><amount>đ</bold> <#475569>┃ <white>ND: <click:copy_to_clipboard:'<desc>'><hover:show_text:'<yellow>Bấm để sao chép nội dung CK'><#FBBF24><bold><desc></bold></hover></click> <#64748B>(chạm để copy)";

    public String bankUsageInfo = "<#94A3B8>Cách nạp VietQR: <#38BDF8>/<label> <số tiền|menu|dialog|goi|code|gift|claim|cancel|help> <#64748B>(Tối thiểu <white><min>đ<#64748B>, tỷ lệ: <#34D399>1.000đ = <rate> xu<#64748B>)";

    public String mustDivisibleBy1000 = "<#F87171>✖ Số tiền nạp phải chia hết cho <white><bold>1.000đ</bold><#F87171>!";

    public String unknownErrror = "<#F87171>✖ Đã xảy ra lỗi không xác định! Vui lòng báo cho <white>Admin Server <#F87171>để kiểm tra.";

    public String invalidAmount = "<#F87171>✖ Số tiền không hợp lệ (tối thiểu <white><bold>{amount}đ</bold><#F87171>)!";

    public String invalidParam = "<#F87171>✖ Số Serial, mã thẻ hoặc mệnh giá chưa chính xác!";

    public String playerNotFound = "<#F87171>✖ Không tìm thấy người chơi <white>{name}<#F87171>!";

    // TODO: store sound directly or have a toSound method
    public Map<PaymentStatus, SoundConfig> soundEffect = Map.of(
            PaymentStatus.SUCCESS, new SoundConfig(Key.key(Key.MINECRAFT_NAMESPACE, "entity.player.levelup"), 1, 1), // /playsound minecraft:entity.player.levelup ambient @a ~ ~ ~ 1 1
            PaymentStatus.PENDING, new SoundConfig(Key.key(Key.MINECRAFT_NAMESPACE, "block.amethyst_block.resonate"), 1, 1), // /playsound minecraft:block.amethyst_block.resonate master ThatCorona ~ ~ ~ 1 1
            PaymentStatus.FAILED, new SoundConfig(Key.key(Key.MINECRAFT_NAMESPACE, "block.amethyst_block.resonate"), 1, 0.5F) // /playsound minecraft:block.amethyst_block.resonate master ThatCorona ~ ~ ~ 1 0.5
    );

}
