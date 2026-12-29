# SimpPay [![Discord](https://img.shields.io/discord/1353293624238145626.svg?label=&logo=discord&logoColor=ffffff&color=7389D8&labelColor=6A7EC2)](https://discord.typicalsmc.me/discord) ![Supported server version](https://img.shields.io/badge/minecraft-1.21.x%20%7C%2026.x-green) ![Java 21+](https://img.shields.io/badge/java-21%2B-orange)

Language: [Vietnamese](README_VN.md) | **[English](README.md)**

Automated **VietQR bank transfer** plugin for Vietnamese Minecraft servers (Paper / Purpur / Folia — **Minecraft 1.21.0–1.21.11 & 26.1–26.4+** in a single universal JAR), with optional scratch card support.

- **Supported banking gateways (Recommended — ~0% fees):** [PayOS](https://payos.vn/) & [SePay](https://sepay.vn/) (API v2 / Sandbox v2 / Legacy v1)
- **Legacy card gateway (disabled by default):** TheSieuToc (`card/card-config.yml -> enabled: false`)
- **Download compiled server plugin JAR:** [GitHub Releases](https://github.com/kindcora/SimpPay/releases)
- **Maven Packages:** [GitHub Packages](https://github.com/kindcora/SimpPay/packages) (`org.simpmc:simppay-api`, `org.simpmc:simppay-paper`)

![Bstats](https://bstats.org/signatures/bukkit/SimpPay.svg)

---

## Features

- **Universal 1.21.x & 26.x Support (Single JAR):**
  - Compiled to Java 21 bytecode — runs natively on both **Minecraft 1.21.0–1.21.11 (Java 21)** and **Minecraft 26.1–26.4+ (Java 25, unobfuscated Paper/Folia)**
  - Zero-NMS native Bukkit/Paper commands & zero-NMS Paper `MenuType.ANVIL` (`AnvilView`) input on 1.21.4–26.x+ (with `AnvilGUI 1.10.13` fallback for 1.21.0–1.21.3)
  - Powered by `PacketEvents 2.15.1`, `InventoryFramework 3.8.0-rc1` (26.x support), `FoliaLib 0.5.2`, and `ConfigLib 4.8.1`
- **VietQR Banking-First (`PayOS` & `SePay`):**
  - In-game dynamic VietQR map display + clickable QR checkout link + clickable copy-to-clipboard manual transfer info (`account`, `amount`, `description`)
  - Hot-switch between `PAYOS` and `SEPAY` via `banking/banking-config.yml` and `/simppayadmin reload` (deferred safely if orders are actively polling)
  - Bonus banking coin multiplier (`base-bank-rate` + `extra-bank-rate` + timed `promo-rate`) and tiered banking reward commands (`bank-global-commands` & `bank-amount-commands`)
  - Scratch card commands (`/napthe`, `/napthenhanh`) are disabled by default (`card/card-config.yml -> enabled: false`) and gracefully guide players to `/bank <amount>`
- **Real-Money Transaction Hardening:**
  - Atomic single-settlement claiming & idempotency guards to prevent double-crediting coins, commands, or DB rows
  - **Automatic Crash & Restart Order Recovery (`active_pending_orders`)**: Durably journals active PayOS/SePay VietQR orders on creation and automatically resumes polling or settles post-downtime paid orders on startup (with transient-error protection & strict DB/JVM deduplication — zero lost payments even after `OOM` / `kill -9` or scheduled restarts)
  - SePay 5-layer verification: incoming-only check, account/VA check, strict word-boundary order-code matching (zero prefix collisions), GMT+7 timestamp guard, persistent DB `ref_id` deduplication, underpayment protection, overpayment exact-amount crediting, and shared 2-second response caching to avoid HTTP `429`
  - Safe `/bank cancel` vs. `PAID` reconciliation (if a player paid right before cancelling, coins are credited instead of lost)
  - Resilient polling across transient HTTP `429` / `5xx` / `UNDERPAID` gateway responses and brief player disconnects
  - Exact `BigDecimal` coin calculation (eliminates floating-point truncation)
  - Idempotent H2 and MySQL 8+ (`mysql-params`) schema/index initialization, clean production logging (`main-config.yml -> debug: false`), and `[SimpPay-Audit]` audit logs
  - **Anti-Exploit & Lightweight Performance Engine**: Atomic bundle claiming (closes multi-threaded TOCTOU bypass), synchronized first-charge IP checks (including gift buyer IP), per-player command rate limiting against gateway HTTP `429` spam, universal MiniMessage/`<papi:...>` tag-injection escaping, disconnect rollback on pending reward delivery, zero-item-theft Paper Native Anvil cleanup, 2-query SQL `CASE WHEN` period aggregation (**5× fewer DB queries**), zero `queryForAll()` full-table scans, composite SQL indexes + HikariCP MySQL statement tuning, and FIFO-bounded caches for zero memory leaks over months of uptime
- **Dual-GUI & Cross-Platform UI (Chest Menu + Minecraft Native Dialog + Bedrock Mobile Form):**
  - Supports **Chest Inventory Menu GUI** (`menus/bank-menu-config.yml` + existing history/card menus), **Minecraft Native Dialog GUI** (Paper/Purpur/Folia `1.21.7+` & `26.x` on Java `1.21.6+` clients via zero-NMS reflection — with clickable preset buttons and native text input fields), and **Bedrock Floodgate Forms** (`BankForm`, `ViewHistoryForm`, `NaptheForm`)
  - **Bedrock / Mobile Copyable Transfer Info Form**: Automatically opens a pre-filled `CustomForm` with Bank Name (22 VN banks), Account Number (STK), Exact VND Amount, Transfer Description, QR checkout link, and Cancel toggle so phone players can tap & copy directly into banking apps (and re-open anytime from `/bank`)
  - **Dynamic Pending Claim Button**: Automatically surfaces a **"🎁 Claim Pending Rewards (`/bank claim`)"** shortcut inside Chest Menu (`'G'` slot), Native Dialog, and Bedrock Form whenever the player has unclaimed rewards
  - Configurable default mode in `main-config.yml` via `gui-type`: `AUTO` (smart detection per client), `MENU` (classic Chest GUI), `DIALOG` (Native Dialog with automatic fallback to `MENU` on older servers/clients), or `CHAT`
  - Players can also explicitly pick their preferred UI anytime via `/bank menu`, `/bank dialog`, `/lichsunapthe [menu|dialog]`, or `/napthe [menu|dialog]`
- **Cracked-Safe Friend Gifting (`/bank gift <player> <amount|bundleId>`):**
  - Let players gift VND deposits or Bundles to friends via VietQR with exact-case/collision rejection, anti-typo confirmation UI (Bedrock `ModalForm`, Paper Native `Dialog`, or clickable MiniMessage chat), dual sender/recipient notifications, offline reward queueing, and buyer-IP Anti-Alt enforcement
- **Direct VietQR Bundles Store (`bundles-config.yml`):**
  - Sell fixed-price bundles/packages (Starter Pack, Monthly VIP, Key Combos) directly via VietQR across Chest Menu, Native Dialog, and Bedrock Forms (`/bank goi` / `/bank bundle`)
  - Supports lifetime or rolling-window cooldown purchase limits (`max-purchases-per-player`, `cooldown-days`), bonus coins, optional base-coin stacking, and automatic fallback to standard coin conversion if a bundle is modified mid-payment
- **Promo Coupons & Creator/Affiliate Codes (`coupon-config.yml`):**
  - Players apply codes via `/bank code <CODE>` or directly in Chest Menu / Dialog / Bedrock Form for `%` or flat bonus coins + optional commands (enforces expiry, min amount, total limit, and per-player limit idempotently per payment)
  - Track YouTuber/TikToker referral revenue and commission rates with `/simppayadmin creator`
- **Scheduled Happy Hour (`happy-hour-config.yml`) & Daily Recharge Streaks (`streak-config.yml`):**
  - Automatic scheduled promo windows (including overnight windows like `22:00 -> 02:00`) with Adventure BossBar countdowns and start/end server broadcasts
  - Timezone-aware (GMT+7 default) consecutive daily recharge streak tracking with configurable milestone coins & commands
- **Admin Revenue Dashboard, Live Reconciliation & CSV Export:**
  - `/simppayadmin stats` (Native Dialog dashboard + console/chat summary), `/simppayadmin export` (formula-injection-safe UTF-8 BOM CSV in `plugins/SimpPay/exports/`), and `/simppayadmin reconcile` (live PayOS/SePay verification with canonical `ref_id` & `SEPAY:<orderCode>:%` duplicate protection)
- **Multi-Server Network Sync (`network-sync-config.yml`):**
  - Cross-server distributed banking locks via **MySQL** (`active_payment_locks`) or zero-dependency pure-Java **Redis RESP2** (`SET NX EX` + Lua compare-delete) and cross-server atomic `OrderID` sequences to prevent duplicate sessions/order codes across proxy sub-servers, plus live Redis Pub/Sub deposit broadcasts and cache/milestone sync
- **Cracked Server (`online-mode=false`) Hardening (`security-config.yml`):**
  - **AuthGuard (`AuthMeReloaded`, `nLogin`, `OpeNLogin`)**: Zero-dependency reflection guard blocks unauthenticated players from all `/bank`, `/napthe`, `/lichsunapthe`, `/simppayadmin` commands, Chest Menus, Native Dialogs, and Bedrock Forms until `/login` completes
  - **Durable Offline / Pre-Login Reward Queue (`PendingRewardService` + `/bank claim`)**: Queues console reward commands (Bundles, First-Charge, Streaks, Personal Milestones, Coupons) in DB whenever a player is offline or hasn't finished AuthMe `/login` (preventing AuthMe's `protectInventoryBeforeLogin` from wiping purchased items!) and delivers them atomically (`WHERE delivered = false`) after login
  - **Anti-Alt IP Guard (Salted SHA-256)**: Optional per-IP purchase/usage limits (`max-purchases-per-ip` for Starter Bundles, `max-uses-per-ip` for Coupons, `max-first-charge-per-ip` for First-Charge), Creator same-name/same-IP self-referral blocking, and `exempt-ips` whitelist
  - **Case-Safe Cracked Lookup & UUID Migration**: Exact-case priority lookup (rejects ambiguous `Steve` vs `steve` collisions on admin commands) + `/simppayadmin migrateuuid <old> <new>` to merge all payment logs, milestones, streak, bundles, coupons, pending rewards, and active pending orders across UUID changes (e.g. FastLogin cracked-to-premium)
  - **Sensitive Admin Command Lock**: Locks `fakebank`, `fakecard`, `deleteplayer`, `migrateuuid` (and optionally `reconcile`) to Console or exact-case `sensitive-admin-whitelist` with immediate Discord audit alerts
- **Discord Webhook Notifications & Real-Money Audit Alerts (`discord-config.yml`):**
  - Sends clean Discord Embed receipts for successful banking/card deposits on a non-blocking bounded background queue (with strict Discord HTTPS host validation and HTTP 429/5xx retry)
  - Supports an optional separate `audit-webhook-url` for admin-only `[SimpPay-Audit]` incident alerts (underpaid/overpaid transfers, `PlayerPoints.give` failures, invalid SePay API token, polling timeout, sensitive admin usage/blocks, post-crash auto-recovery summaries, and server shutdown with pending payments)
- **Flexible Milestones & Rewards:** Personal & server-wide cumulative milestones by all-time / daily / weekly / monthly / yearly periods with BossBar progress, plus first-charge rewards
- **Recharge History & Leaderboards:** In-game history menus/dialogs and PlaceholderAPI integration

---

## Installation

1. **Requirements:**
   - **Minecraft `1.21.0 – 1.21.11`** (Java 21+) or **Minecraft `26.1 – 26.4+`** (Java 25+) running Paper / Purpur / Folia *(Minecraft Native Dialog GUI activates automatically on Paper/Folia `1.21.7+` & `26.x` with Java `1.21.6+` clients)*
   - [PlayerPoints](https://www.spigotmc.org/resources/playerpoints.80745/)
   - [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/)
   - *(Optional, for Bedrock forms)* [Floodgate](https://geysermc.org/download?project=floodgate)
   - *(Optional, auto-hooked on cracked servers)* `AuthMeReloaded`, `nLogin`, or `OpeNLogin`
2. Download `SimpPay-Paper-<version>.jar` from [Releases](https://github.com/kindcora/SimpPay/releases) and drop it into your server's `plugins/` folder.
3. Start the server once to generate configuration files under `plugins/SimpPay/`.
4. Choose your VietQR banking gateway in `banking/banking-config.yml` (`PAYOS` or `SEPAY`), fill in your credentials in `banking/payos/payos-config.yml` or `banking/sepay/sepay-config.yml`, optionally configure `security-config.yml` (set a unique `ip-hash-salt` on cracked servers!), `bundles-config.yml`, `coupon-config.yml`, `happy-hour-config.yml`, `streak-config.yml`, `discord-config.yml`, `network-sync-config.yml`, and `main-config.yml -> gui-type`, then run `/simppayadmin reload`.

> **Cracked Server (`online-mode=false`) Checklist:** Enable `preventDifferentCase: true` in AuthMe/nLogin, keep Velocity (`modern`) / BungeeCord forwarding consistent across all sub-servers, set a unique `ip-hash-salt` in `security-config.yml`, and only install SimpPay on gameplay servers (not on AuthLobby/Limbo).

---

## Commands & Permissions

### Player Commands

| Command | Description | Permission | Default |
|---|---|---|---|
| `/bank` (`/banking`) | Open banking GUI (`AUTO`: Dialog / Chest Menu / Bedrock Form) | `simppay.banking` | `true` |
| `/bank <amount>` | Directly create a VietQR deposit session (PayOS / SePay) | `simppay.banking` | `true` |
| `/bank menu` \| `/bank dialog` | Explicitly open Chest Menu GUI or Native Dialog GUI | `simppay.banking` | `true` |
| `/bank goi [id]` (`/bank bundle`) | Browse or buy direct VietQR Bundles | `simppay.banking` | `true` |
| `/bank pass [buy\|claim]` (`/bank thethang`) | Open 30-day Monthly Pass UI, buy/extend via VietQR, or claim daily reward | `simppay.banking` | `true` |
| `/bank top [month\|week\|day\|all]` (`/bank bxh`) | Open Live Recharge Leaderboard with gap-to-overtake rank display | `simppay.banking` | `true` |
| `/bank thank <token>` (`/bank camon`) | Clickable thank-you button after Big Donor deposits | `simppay.banking` | `true` |
| `/bank code <code\|clear>` | Apply or clear a promo coupon or Creator referral code | `simppay.banking` | `true` |
| `/bank gift <player> <amount\|bundleId>` | Gift a VietQR deposit or Bundle to another player (with anti-typo confirmation) | `simppay.banking` | `true` |
| `/bank claim` (`/bank nhanqua`) | Claim queued offline / pre-login / full-inventory payment rewards | `simppay.banking` | `true` |
| `/bank cancel` | Cancel your active banking session | `simppay.banking` | `true` |
| `/bank help` (`/bank huongdan`) | Open the interactive clickable help menu with live rate, Happy Hour & status | `simppay.banking` | `true` |
| `/lichsunapthe [menu\|dialog]` | View your personal recharge history (auto or chosen GUI) | `simppay.lichsunapthe` | `true` |
| `/napthe [menu\|dialog]` | Open card recharge GUI (when `card-config.yml -> enabled: true`) | `simppay.napthe` | `true` |
| `/napthenhanh <serial> <pin> <amount> <telco>` | Quick card recharge (when `card-config.yml -> enabled: true`) | `simppay.napthenhanh` | `true` |

### Admin Commands

| Command | Description | Permission | Default |
|---|---|---|---|
| `/simppayadmin help` | View categorized interactive admin help menu with clickable shortcuts | `simppay.admin` | `op` |
| `/simppayadmin reload` | Reload plugin configs, gateways (when idle), milestones, Happy Hour & network sync | `simppay.admin.reload` | `op` |
| `/simppayadmin stats [dialog\|chat]` | View live revenue dashboard, top donors, bundle & coupon stats | `simppay.admin.stats` | `op` |
| `/simppayadmin reconcile <refId\|orderCode> <player\|uuid> [amount]` | Verify a late/expired order directly with PayOS/SePay and credit safely | `simppay.admin.reconcile` | `op` |
| `/simppayadmin export [today\|week\|month\|all\|YYYY-MM-DD YYYY-MM-DD]` | Export sanitized UTF-8 BOM CSV report to `plugins/SimpPay/exports/` | `simppay.admin.export` | `op` |
| `/simppayadmin creator [name\|all]` | View Creator/Affiliate code usage, revenue & commission summary | `simppay.admin.creator` | `op` |
| `/simppayadmin migrateuuid <oldName\|uuid> <newName\|uuid>` | Safely migrate all payment logs, streak, bundles, monthly pass, coupons & rewards to a new UUID *(Console/whitelisted)* | `simppay.admin.migrateuuid` | `op` |
| `/simppayadmin viewhistory [player]` (`/simppayadmin lichsu`) | View server-wide or player recharge history | `simppay.admin.viewhistory` | `op` |
| `/simppayadmin deleteplayer <player\|uuid>` | Reset a player's payment log, streak, bundles, monthly pass, VIP claims, coupons & pending rewards *(Console/whitelisted)* | `simppay.admin.deleteplayer` | `op` |
| `/simppayadmin reloadservermilestone` | Reload server milestones and bossbars | `simppay.admin.reloadservermilestone` | `op` |
| `/simppayadmin reloadplayermilestone <player>` | Reload a player's personal milestones | `simppay.admin.reloadplayermilestone` | `op` |
| `/simppayadmin fakebank <amount> [player]` | Trigger a simulated banking success event *(Console/whitelisted)* | `simppay.admin.fakebank` | `op` |
| `/simppayadmin fakecard <wrongPrice> [player]` | Trigger a simulated card success event *(Console/whitelisted)* | `simppay.admin.fakecard` | `op` |

---

## Placeholders

Compatible with leaderboard plugins such as [ajLeaderboards](https://www.spigotmc.org/resources/ajleaderboards.85548/) or [Topper](https://www.spigotmc.org/resources/topper.101325/). Every numeric total placeholder below also has a `_formatted` variant (e.g., `%simppay_total_formatted%`) with thousands separators.

| Placeholder | Description |
|---|---|
| `%simppay_total%` / `%simppay_daily_total%` / `_weekly_` / `_monthly_` / `_yearly_` | Player recharge totals (`_formatted` supported) |
| `%simppay_server_total%` / `_daily_` / `_weekly_` / `_monthly_` / `_yearly_` | Server-wide recharge totals (`_formatted` supported) |
| `%simppay_bank_total%` / `%simppay_card_total%` | Server-wide totals by banking or scratch cards (`_formatted` supported) |
| `%simppay_vip_tier%` / `_name%` / `_bonus%` / `_next_name%` / `_next_remaining_formatted%` / `_progress_bar%` | Auto VIP Tier rank, permanent bonus %, gap to next tier & MiniMessage progress bar |
| `%simppay_pass_active%` / `_days_left%` / `_can_claim%` / `_total_claimed%` | 30-day Monthly Pass status, remaining days, and daily claim readiness |
| `%simppay_top_name_<period>_<rank>%` / `_amount_<period>_<rank>%` / `%simppay_rank_<period>%` | Non-blocking SQL-cached leaderboard (`period`: `all`, `month`, `week`, `day`; `rank`: `1..100`) |
| `%simppay_goal_current_formatted%` / `_target_formatted%` / `_remaining_formatted%` / `_percent%` | Persistent Community Donation Goal progress |
| `%simppay_streak%` / `%simppay_streak_next_milestone%` / `%simppay_streak_remaining%` | Player's active consecutive daily recharge streak & next reward |
| `%simppay_active_code%` | Player's currently active coupon or Creator code |
| `%simppay_pending_rewards%` | Number of unclaimed queued offline/pre-login reward commands |
| `%simppay_happy_hour_active%` / `_name%` / `_percent%` / `_remaining%` | Live Happy Hour status, window name, bonus %, and remaining countdown |
| `%simppay_promo_percent%` | Effective combined promo percentage (manual promo + Happy Hour) |

---

## Configuration Structure

```text
plugins/SimpPay/
├── bundles-config.yml
├── celebration-config.yml
├── coins-config.yml
├── coupon-config.yml
├── database-config.yml
├── discord-config.yml
├── happy-hour-config.yml
├── last_id.txt
├── main-config.yml
├── message-config.yml
├── moc-nap-config.yml
├── moc-nap-server-config.yml
├── monthly-pass-config.yml
├── naplandau-config.yml
├── network-sync-config.yml
├── security-config.yml
├── streak-config.yml
├── vip-tier-config.yml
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
├── exports/
│   └── simppay-export-*.csv
└── menus/
    ├── bank-menu-config.yml
    ├── card-list-menu-config.yml
    ├── card-pin-menu-config.yml
    ├── card-price-menu-config.yml
    ├── card-serial-menu-config.yml
    ├── payment-history-menu-config.yml
    └── server-payment-history-menu-config.yml
```

- Configure Growth & Conversion features in `vip-tier-config.yml` (Auto VIP Tiers + permanent bonus %), `monthly-pass-config.yml` (30-day Welkin-style daily reward pass), and `celebration-config.yml` (Big Donor zero-damage fireworks, interactive `[👏 Cảm ơn]` rewards & persistent Community Donation Goal)
- Configure Cracked Server Hardening (AuthMe/nLogin guard, offline reward queue, Anti-Alt IP limits, console-only sensitive admin lock) in `security-config.yml`
- Select `gui-type: AUTO | MENU | DIALOG | CHAT` in `main-config.yml` and customize chest deposit presets in `menus/bank-menu-config.yml`
- Configure VietQR Bundles in `bundles-config.yml`, Coupons/Creator codes in `coupon-config.yml`, Happy Hour schedules in `happy-hour-config.yml`, and daily Streaks in `streak-config.yml`
- Configure multi-server MySQL/Redis sync in `network-sync-config.yml` and Discord transaction receipts / `[SimpPay-Audit]` alerts in `discord-config.yml`
- Select `bank-api: PAYOS` or `bank-api: SEPAY` in `banking/banking-config.yml` and fill credentials in `banking/payos/payos-config.yml` or `banking/sepay/sepay-config.yml`
- Configure conversion rates, promotions, and banking reward commands (`bank-global-commands`, `bank-amount-commands`) in `coins-config.yml`
- Configure H2 or MySQL 8+ (`mysql-params`) in `database-config.yml`

---

## Building from Source

Requires **JDK 21**:

```bash
./gradlew clean check build
```

The shaded plugin JAR is output to `build/libs/SimpPay-Paper-<version>.jar`.

[![Powered by DartNode](https://dartnode.com/branding/DN-Open-Source-sm.png)](https://dartnode.com "Powered by DartNode - Free VPS for Open Source")
