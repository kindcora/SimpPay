# SimpPay [![Discord](https://img.shields.io/discord/1353293624238145626.svg?label=&logo=discord&logoColor=ffffff&color=7389D8&labelColor=6A7EC2)](https://discord.typicalsmc.me/discord) ![Supported server version](https://img.shields.io/badge/minecraft-1.21.x%20%7C%2026.x-green) ![Java 21+](https://img.shields.io/badge/java-21%2B-orange)

Ngôn ngữ: **[Tiếng Việt](README_VN.md)** | [English](README.md)

Giải pháp thanh toán chuyển khoản VietQR và nạp thẻ cào tự động dành cho Server Minecraft Việt Nam (hỗ trợ Paper / Purpur / Folia — **1 bản JAR duy nhất chạy cho cả Minecraft 1.21.0–1.21.11 lẫn 26.1–26.4+**).

- **Cổng thanh toán hỗ trợ:** [PayOS](https://payos.vn/) (chuyển khoản VietQR), [TheSieuToc](https://thesieutoc.net/) (thẻ cào)
- **Tải file plugin `.jar` đã biên dịch cho server:** [GitHub Releases](https://github.com/kindcora/SimpPay/releases)
- **Maven Packages:** [GitHub Packages](https://github.com/kindcora/SimpPay/packages) (`org.simpmc:simppay-api`, `org.simpmc:simppay-paper`)

![Bstats](https://bstats.org/signatures/bukkit/SimpPay.svg)

---

## Tính năng nổi bật

- **Tương thích toàn bộ `1.21.x` & `26.x` trong 1 file JAR duy nhất:**
  - Biên dịch ở chuẩn bytecode **Java 21** — chạy trực tiếp trên cả **Minecraft `1.21.0 – 1.21.11` (Java 21)** lẫn **Minecraft `26.1 – 26.4+` (Java 25, server unobfuscated)**
  - Hệ thống lệnh Bukkit/Paper thuần (không phụ thuộc NMS) và giao diện nhập thẻ Anvil native (`MenuType.ANVIL` / `AnvilView`) trên 1.21.4–26.x+ kèm fallback `AnvilGUI 1.10.13` cho 1.21.0–1.21.3
  - Tích hợp `PacketEvents 2.15.1`, `InventoryFramework 3.8.0-rc1` (hỗ trợ 26.x), `FoliaLib 0.5.2` và `ConfigLib 4.8.1`
- **Tự động nạp thẻ cào (TheSieuToc) & chuyển khoản QR (PayOS)** hiển thị bản đồ QR trực tiếp trên tay kèm link thanh toán dự phòng
- **Gia cố an toàn giao dịch tiền thật:**
  - Khóa kết toán nguyên tử (single-settlement) & chặn idempotency chống cộng trùng xu, chạy trùng lệnh hoặc ghi trùng DB
  - Xử lý an toàn trường hợp bấm `/bank cancel` ngay sau khi đã chuyển khoản (`PAID`): tự đối chiếu PayOS và cộng xu thay vì hủy mất tiền
  - Giữ polling ổn định khi gặp lỗi mạng/HTTP tạm thời (`429`, `5xx`, `UNDERPAID`) hoặc khi người chơi thoát game đột ngột
  - Tính xu chính xác bằng `BigDecimal` (tránh sai số làm tròn dấu phẩy động)
  - Khởi tạo bảng & index an toàn khi restart trên cả **H2** lẫn **MySQL**, kèm log đối soát `[SimpPay-Audit]`
- **Mốc nạp & thưởng nạp lần đầu:** Mốc nạp cá nhân và toàn server theo toàn thời gian / ngày / tuần / tháng / năm có BossBar theo dõi tiến độ
- **Hỗ trợ đa nền tảng:** Paper / Purpur / Folia và giao diện Form cho người chơi Bedrock / GeyserMC qua Floodgate
- **Lịch sử nạp & Bảng xếp hạng:** Menu xem lịch sử nạp và đầy đủ PlaceholderAPI

---

## Hướng dẫn cài đặt

1. **Yêu cầu:**
   - **Minecraft `1.21.0 – 1.21.11`** (Java 21+) hoặc **Minecraft `26.1 – 26.4+`** (Java 25+) dùng Paper / Purpur / Folia
   - [PlayerPoints](https://www.spigotmc.org/resources/playerpoints.80745/)
   - [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/)
   - *(Tùy chọn, cho Bedrock)* [Floodgate](https://geysermc.org/download?project=floodgate)
2. Tải file `SimpPay-Paper-<version>.jar` tại [Releases](https://github.com/kindcora/SimpPay/releases) và bỏ vào thư mục `plugins/`.
3. Khởi động server lần đầu để sinh file cấu hình tại `plugins/SimpPay/`, điền API Key PayOS / TheSieuToc và cấu hình database, sau đó chạy `/simppayadmin reload` (hoặc restart server).

> **Lưu ý vận hành thực tế:** Hãy bật `debug: true` và test trước một giao dịch nhỏ (ví dụ `10.000đ`) trước khi mở chính thức. Luôn sao lưu đồng bộ file `plugins/SimpPay/last_id.txt` cùng database để tránh lỗi trùng `orderCode` (`231`) trên PayOS.

---

## Danh sách lệnh & Quyền

### Lệnh người chơi

| Lệnh | Chức năng | Permission | Mặc định |
|---|---|---|---|
| `/napthe` | Mở menu nạp thẻ (hoặc Form trên Bedrock) | `simppay.napthe` | `true` |
| `/napthenhanh <serial> <pin> <mệnh giá> <nhà mạng>` | Nạp thẻ nhanh có tự động gợi ý | `simppay.napthenhanh` | `true` |
| `/bank <số tiền>` (`/banking <số tiền>`) | Tạo phiên chuyển khoản VietQR qua PayOS | `simppay.banking` | `true` |
| `/bank cancel` | Hủy phiên chuyển khoản ngân hàng đang chờ | `simppay.banking` | `true` |
| `/lichsunapthe` | Xem lịch sử nạp của bản thân | `simppay.lichsunapthe` | `true` |

### Lệnh quản trị

| Lệnh | Chức năng | Permission | Mặc định |
|---|---|---|---|
| `/simppayadmin reload` | Tải lại toàn bộ cấu hình và mốc nạp | `simppay.admin.reload` | `op` |
| `/simppayadmin viewhistory` (`/simppayadmin lichsu`) | Xem lịch sử nạp toàn server | `simppay.admin.viewhistory` | `op` |
| `/simppayadmin viewhistory <tên>` | Xem lịch sử nạp của người chơi chỉ định | `simppay.admin.viewhistory` | `op` |
| `/simppayadmin deleteplayer <tên>` | Xóa lịch sử nạp của người chơi và tải lại mốc nạp | `simppay.admin.deleteplayer` | `op` |
| `/simppayadmin reloadservermilestone` | Tải lại mốc nạp toàn server & BossBar | `simppay.admin.reloadservermilestone` | `op` |
| `/simppayadmin reloadplayermilestone <tên>` | Tải lại mốc nạp của một người chơi | `simppay.admin.reloadplayermilestone` | `op` |
| `/simppayadmin fakebank <số tiền>` | Giả lập sự kiện nạp chuyển khoản thành công (test) | `simppay.admin.fakebank` | `op` |
| `/simppayadmin fakecard <wrongPrice>` | Giả lập sự kiện nạp thẻ thành công (test) | `simppay.admin.fakecard` | `op` |

---

## Placeholder

Có thể dùng để tạo bảng xếp hạng top nạp với [ajLeaderboards](https://www.spigotmc.org/resources/ajleaderboards.85548/) hoặc [Topper](https://www.spigotmc.org/resources/topper.101325/). Mọi placeholder dưới đây đều có phiên bản `_formatted` có dấu phân cách hàng nghìn.

| Placeholder | Chức năng |
|---|---|
| `%simppay_total%` / `%simppay_total_formatted%` | Tổng nạp mọi thời điểm của người chơi |
| `%simppay_daily_total%` / `_formatted` | Tổng nạp hôm nay của người chơi |
| `%simppay_weekly_total%` / `_formatted` | Tổng nạp tuần này của người chơi |
| `%simppay_monthly_total%` / `_formatted` | Tổng nạp tháng này của người chơi |
| `%simppay_yearly_total%` / `_formatted` | Tổng nạp năm nay của người chơi |
| `%simppay_server_total%` / `_formatted` | Tổng nạp mọi thời điểm của toàn server |
| `%simppay_server_daily_total%` / `_formatted` | Tổng nạp hôm nay của toàn server |
| `%simppay_server_weekly_total%` / `_formatted` | Tổng nạp tuần này của toàn server |
| `%simppay_server_monthly_total%` / `_formatted` | Tổng nạp tháng này của toàn server |
| `%simppay_server_yearly_total%` / `_formatted` | Tổng nạp năm nay của toàn server |
| `%simppay_bank_total%` / `_formatted` | Tổng nạp qua chuyển khoản ngân hàng toàn server |
| `%simppay_card_total%` / `_formatted` | Tổng nạp qua thẻ cào toàn server |

---

## Cấu trúc thư mục Config

```text
plugins/SimpPay/
├── coins-config.yml
├── database-config.yml
├── last_id.txt
├── main-config.yml
├── message-config.yml
├── moc-nap-config.yml
├── moc-nap-server-config.yml
├── naplandau-config.yml
├── banking/
│   ├── banking-config.yml
│   └── payos/
│       └── payos-config.yml
├── card/
│   ├── card-config.yml
│   └── thesieutoc/
│       └── thesieutoc-config.yml
└── menus/
    ├── card-list-menu-config.yml
    ├── card-pin-menu-config.yml
    ├── card-price-menu-config.yml
    ├── card-serial-menu-config.yml
    ├── payment-history-menu-config.yml
    └── server-payment-history-menu-config.yml
```

- Tùy chỉnh giao diện menu trong thư mục `menus/`
- Điền API Key cổng thanh toán tại `banking/payos/payos-config.yml` và `card/thesieutoc/thesieutoc-config.yml`
- Cài đặt chung nằm ở `main-config.yml`, thông báo & âm thanh nằm ở `message-config.yml`
- Tỷ lệ quy đổi xu & khuyến mãi nằm ở `coins-config.yml`
- Mốc nạp tích lũy nằm ở `moc-nap-config.yml`, `moc-nap-server-config.yml` và thưởng nạp lần đầu tại `naplandau-config.yml`

---

## Tự build từ mã nguồn

Yêu cầu **JDK 21**:

```bash
./gradlew clean check build
```

File plugin đóng gói hoàn chỉnh sẽ được xuất tại `build/libs/SimpPay-Paper-<version>.jar`.

[![Powered by DartNode](https://dartnode.com/branding/DN-Open-Source-sm.png)](https://dartnode.com "Powered by DartNode - Free VPS for Open Source")