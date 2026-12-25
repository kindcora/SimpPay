# SimpPay [![Discord](https://img.shields.io/discord/1353293624238145626.svg?label=&logo=discord&logoColor=ffffff&color=7389D8&labelColor=6A7EC2)](https://discord.typicalsmc.me/discord) ![Supported server version](https://img.shields.io/badge/minecraft-1.21.x%20%7C%2026.x-green) ![Java 21+](https://img.shields.io/badge/java-21%2B-orange)

Ngôn ngữ: **[Tiếng Việt](README_VN.md)** | [English](README.md)

Giải pháp thanh toán **chuyển khoản VietQR tự động** dành cho Server Minecraft Việt Nam (hỗ trợ Paper / Purpur / Folia — **1 bản JAR duy nhất chạy cho cả Minecraft 1.21.0–1.21.11 lẫn 26.1–26.4+**), ưu tiên kênh ngân hàng trực tiếp.

- **Cổng ngân hàng VietQR (Khuyên dùng — ~0% chiết khấu):** [PayOS](https://payos.vn/) & [SePay](https://sepay.vn/) (API v2 / Sandbox v2 / Legacy v1)
- **Cổng thẻ cào cũ (tắt mặc định):** TheSieuToc (`card/card-config.yml -> enabled: false`)
- **Tải file plugin `.jar` đã biên dịch cho server:** [GitHub Releases](https://github.com/kindcora/SimpPay/releases)
- **Maven Packages:** [GitHub Packages](https://github.com/kindcora/SimpPay/packages) (`org.simpmc:simppay-api`, `org.simpmc:simppay-paper`)

![Bstats](https://bstats.org/signatures/bukkit/SimpPay.svg)

---

## Tính năng nổi bật

- **Tương thích toàn bộ `1.21.x` & `26.x` trong 1 file JAR duy nhất:**
  - Biên dịch ở chuẩn bytecode **Java 21** — chạy trực tiếp trên cả **Minecraft `1.21.0 – 1.21.11` (Java 21)** lẫn **Minecraft `26.1 – 26.4+` (Java 25, server unobfuscated)**
  - Hệ thống lệnh Bukkit/Paper thuần (không phụ thuộc NMS) và giao diện nhập Anvil native (`MenuType.ANVIL` / `AnvilView`) trên 1.21.4–26.x+ kèm fallback `AnvilGUI 1.10.13` cho 1.21.0–1.21.3
  - Tích hợp `PacketEvents 2.15.1`, `InventoryFramework 3.8.0-rc1` (hỗ trợ 26.x), `FoliaLib 0.5.2` và `ConfigLib 4.8.1`
- **Ưu tiên chuyển khoản VietQR (`PayOS` & `SePay`):**
  - Hiển thị bản đồ mã QR trực tiếp trên tay kèm link ảnh/trang thanh toán và thông tin chuyển khoản thủ công bấm-để-sao-chép (`STK`, `Số tiền`, `Nội dung`)
  - Chuyển đổi nhanh giữa `PAYOS` và `SEPAY` trong `banking/banking-config.yml` rồi chạy `/simppayadmin reload` (tự hoãn an toàn nếu đang có đơn chờ duyệt)
  - Tặng thêm tỷ lệ xu khi nạp ngân hàng (`base-bank-rate` + `extra-bank-rate` + khuyến mãi `promo-rate`) và hỗ trợ chạy lệnh thưởng nạp bank (`bank-global-commands` & `bank-amount-commands` theo mốc mệnh giá)
  - Nạp thẻ cào (`/napthe`, `/napthenhanh`) mặc định tắt (`card/card-config.yml -> enabled: false`) và tự động hướng dẫn người chơi sang `/bank <số tiền>`
- **Gia cố an toàn giao dịch tiền thật:**
  - Khóa kết toán nguyên tử (single-settlement) & chặn idempotency chống cộng trùng xu, chạy trùng lệnh hoặc ghi trùng DB
  - Xác thực SePay 5 lớp: chỉ nhận tiền vào, khớp đúng STK/VA, khớp mã đơn có ranh giới ký tự (chống đụng `SP000001` với `SP0000010`), chặn giao dịch cũ theo giờ VN (GMT+7), chống dùng lại qua DB `ref_id`, chặn nạp thiếu, cộng đúng số tiền thật nếu nạp dư, và cache chung 2 giây tránh lỗi HTTP `429`
  - Xử lý an toàn trường hợp bấm `/bank cancel` ngay sau khi đã chuyển khoản (`PAID`): tự đối chiếu lại với PayOS/SePay và cộng xu thay vì hủy mất tiền
  - Giữ polling ổn định khi gặp lỗi mạng/HTTP tạm thời (`429`, `5xx`, `UNDERPAID`) hoặc khi người chơi thoát game đột ngột
  - Tính xu chính xác bằng `BigDecimal` (tránh sai số làm tròn dấu phẩy động)
  - Khởi tạo bảng & index an toàn khi restart trên cả **H2** lẫn **MySQL 8+** (`mysql-params`), kèm log đối soát `[SimpPay-Audit]`
- **Hỗ trợ cả 2 loại GUI Minecraft + Form Bedrock (Dual-GUI):**
  - Hỗ trợ song song **GUI Menu rương truyền thống** (`menus/bank-menu-config.yml` + các menu lịch sử/thẻ cào), **GUI Dialog mới của Minecraft** (chạy native trên Paper/Purpur/Folia `1.21.7+` & `26.x` cho client Java `1.21.6+`, tích hợp nút chọn mệnh giá + ô nhập số tiền trực tiếp, không phụ thuộc NMS), và **Form Floodgate cho Bedrock** (`BankForm`, `ViewHistoryForm`, `NaptheForm`)
  - Tùy chỉnh chế độ mặc định trong `main-config.yml -> gui-type`: `AUTO` (tự động chọn đẹp nhất theo client), `MENU` (luôn mở Menu rương), `DIALOG` (ưu tiên Dialog mới, tự lùi về `MENU` nếu server/client bản cũ chưa hỗ trợ), hoặc `CHAT`
  - Người chơi có thể chọn nhanh loại giao diện bất kỳ lúc nào qua `/bank menu`, `/bank dialog`, `/lichsunapthe [menu|dialog]`, `/napthe [menu|dialog]`
- **Thông báo Discord Webhook & Cảnh báo sự cố tiền thật (`discord-config.yml`):**
  - Gửi Embed biên lai nạp tiền thành công về Discord qua hàng đợi chạy nền bất đồng bộ (kiểm tra chặt domain HTTPS của Discord, tự retry khi gặp HTTP 429/5xx, không ảnh hưởng TPS)
  - Hỗ trợ kênh `audit-webhook-url` riêng cho Admin nhận cảnh báo `[SimpPay-Audit]` (nạp thiếu/nạp dư, lỗi cộng xu `PlayerPoints`, sai API token SePay, quá hạn polling, tắt server khi còn đơn đang chờ)
- **Mốc nạp & thưởng nạp lần đầu:** Mốc nạp cá nhân và toàn server theo toàn thời gian / ngày / tuần / tháng / năm có BossBar theo dõi tiến độ
- **Lịch sử nạp & Bảng xếp hạng:** Menu/Dialog xem lịch sử nạp và đầy đủ PlaceholderAPI

---

## Hướng dẫn cài đặt

1. **Yêu cầu:**
   - **Minecraft `1.21.0 – 1.21.11`** (Java 21+) hoặc **Minecraft `26.1 – 26.4+`** (Java 25+) dùng Paper / Purpur / Folia *(GUI Dialog tự kích hoạt trên Paper/Folia `1.21.7+` & `26.x` với client Java `1.21.6+`)*
   - [PlayerPoints](https://www.spigotmc.org/resources/playerpoints.80745/)
   - [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/)
   - *(Tùy chọn, cho Bedrock)* [Floodgate](https://geysermc.org/download?project=floodgate)
2. Tải file `SimpPay-Paper-<version>.jar` tại [Releases](https://github.com/kindcora/SimpPay/releases) và bỏ vào thư mục `plugins/`.
3. Khởi động server lần đầu để sinh file cấu hình tại `plugins/SimpPay/`.
4. Chọn cổng ngân hàng trong `banking/banking-config.yml` (`PAYOS` hoặc `SEPAY`), điền thông tin tương ứng tại `banking/payos/payos-config.yml` hoặc `banking/sepay/sepay-config.yml`, tùy chỉnh `discord-config.yml` và `main-config.yml -> gui-type` nếu muốn, rồi chạy `/simppayadmin reload`.

> **Lưu ý vận hành thực tế:** Hãy bật `debug: true` và test trước một giao dịch nhỏ (ví dụ `10.000đ`) trước khi mở chính thức. Luôn sao lưu đồng bộ file `plugins/SimpPay/last_id.txt` cùng database để tránh trùng mã đơn (`orderCode`).

---

## Danh sách lệnh & Quyền

### Lệnh người chơi

| Lệnh | Chức năng | Permission | Mặc định |
|---|---|---|---|
| `/bank` (`/banking`) | Mở giao diện nạp ngân hàng (`AUTO`: Dialog / Menu rương / Bedrock Form) | `simppay.banking` | `true` |
| `/bank <số tiền>` | Tạo nhanh phiên chuyển khoản VietQR (PayOS / SePay) | `simppay.banking` | `true` |
| `/bank menu` \| `/bank dialog` | Mở trực tiếp giao diện Menu rương hoặc giao diện Dialog mới | `simppay.banking` | `true` |
| `/bank cancel` | Hủy phiên chuyển khoản ngân hàng đang chờ | `simppay.banking` | `true` |
| `/lichsunapthe [menu\|dialog]` | Xem lịch sử nạp của bản thân (tự động hoặc chọn loại GUI) | `simppay.lichsunapthe` | `true` |
| `/napthe [menu\|dialog]` | Mở giao diện nạp thẻ (chỉ khi bật `card-config.yml -> enabled: true`) | `simppay.napthe` | `true` |
| `/napthenhanh <serial> <pin> <mệnh giá> <nhà mạng>` | Nạp thẻ nhanh (chỉ khi bật `card-config.yml -> enabled: true`) | `simppay.napthenhanh` | `true` |

### Lệnh quản trị

| Lệnh | Chức năng | Permission | Mặc định |
|---|---|---|---|
| `/simppayadmin reload` | Tải lại cấu hình, cổng thanh toán (khi không có đơn chờ) và mốc nạp | `simppay.admin.reload` | `op` |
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
├── discord-config.yml
├── last_id.txt
├── main-config.yml
├── message-config.yml
├── moc-nap-config.yml
├── moc-nap-server-config.yml
├── naplandau-config.yml
├── banking/
│   ├── banking-config.yml
│   ├── payos/
│   │   └── payos-config.yml
│   └── sepay/
│       └── sepay-config.yml
├── card/
│   ├── card-config.yml
│   └── thesieutoc/
│       └── thesieutoc-config.yml
└── menus/
    ├── bank-menu-config.yml
    ├── card-list-menu-config.yml
    ├── card-pin-menu-config.yml
    ├── card-price-menu-config.yml
    ├── card-serial-menu-config.yml
    ├── payment-history-menu-config.yml
    └── server-payment-history-menu-config.yml
```

- Chọn kiểu giao diện `gui-type: AUTO | MENU | DIALOG | CHAT` tại `main-config.yml` và tùy chỉnh mệnh giá menu rương tại `menus/bank-menu-config.yml`
- Cấu hình thông báo giao dịch & cảnh báo `[SimpPay-Audit]` về Discord tại `discord-config.yml`
- Chọn `bank-api: PAYOS` hoặc `bank-api: SEPAY` trong `banking/banking-config.yml`
- Điền API Key tại `banking/payos/payos-config.yml` hoặc `banking/sepay/sepay-config.yml`
- Cấu hình tỷ lệ quy đổi xu, khuyến mãi & lệnh thưởng nạp bank (`bank-global-commands`, `bank-amount-commands`) tại `coins-config.yml`
- Cấu hình H2 hoặc MySQL 8+ (`mysql-params`) tại `database-config.yml`
- Mốc nạp tích lũy nằm ở `moc-nap-config.yml`, `moc-nap-server-config.yml` và thưởng nạp lần đầu tại `naplandau-config.yml`

---

## Tự build từ mã nguồn

Yêu cầu **JDK 21**:

```bash
./gradlew clean check build
```

File plugin đóng gói hoàn chỉnh sẽ được xuất tại `build/libs/SimpPay-Paper-<version>.jar`.

[![Powered by DartNode](https://dartnode.com/branding/DN-Open-Source-sm.png)](https://dartnode.com "Powered by DartNode - Free VPS for Open Source")