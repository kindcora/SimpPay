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
  - SePay 5-layer verification: incoming-only check, account/VA check, strict word-boundary order-code matching (zero prefix collisions), GMT+7 timestamp guard, persistent DB `ref_id` deduplication, underpayment protection, overpayment exact-amount crediting, and shared 2-second response caching to avoid HTTP `429`
  - Safe `/bank cancel` vs. `PAID` reconciliation (if a player paid right before cancelling, coins are credited instead of lost)
  - Resilient polling across transient HTTP `429` / `5xx` / `UNDERPAID` gateway responses and brief player disconnects
  - Exact `BigDecimal` coin calculation (eliminates floating-point truncation)
  - Idempotent H2 and MySQL 8+ (`mysql-params`) schema/index initialization and `[SimpPay-Audit]` audit logs
- **Flexible Milestones & Rewards:** Personal & server-wide cumulative milestones by all-time / daily / weekly / monthly / yearly periods with BossBar progress, plus first-charge rewards
- **Cross-Platform UI:** Paper / Purpur / Folia support + Bedrock / GeyserMC forms via Floodgate
- **Recharge History & Leaderboards:** In-game history menus and PlaceholderAPI integration

---

## Installation

1. **Requirements:**
   - **Minecraft `1.21.0 – 1.21.11`** (Java 21+) or **Minecraft `26.1 – 26.4+`** (Java 25+) running Paper / Purpur / Folia
   - [PlayerPoints](https://www.spigotmc.org/resources/playerpoints.80745/)
   - [PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/)
   - *(Optional, for Bedrock forms)* [Floodgate](https://geysermc.org/download?project=floodgate)
2. Download `SimpPay-Paper-<version>.jar` from [Releases](https://github.com/kindcora/SimpPay/releases) and drop it into your server's `plugins/` folder.
3. Start the server once to generate configuration files under `plugins/SimpPay/`.
4. Choose your VietQR banking gateway in `banking/banking-config.yml` (`PAYOS` or `SEPAY`), fill in your credentials in `banking/payos/payos-config.yml` or `banking/sepay/sepay-config.yml`, then run `/simppayadmin reload`.

> **Production Safety Tip:** Always test with a small amount (e.g., 10,000 VND) with `debug: true` first, and back up `plugins/SimpPay/last_id.txt` together with your database so `orderCode` stays strictly monotonic.

---

## Commands & Permissions

### Player Commands

| Command | Description | Permission | Default |
|---|---|---|---|
| `/bank <amount>` (`/banking <amount>`) | Create a VietQR deposit session (PayOS / SePay) | `simppay.banking` | `true` |
| `/bank cancel` | Cancel your active banking session | `simppay.banking` | `true` |
| `/lichsunapthe` | View your personal recharge history | `simppay.lichsunapthe` | `true` |
| `/napthe` | Open card recharge GUI (when `card-config.yml -> enabled: true`) | `simppay.napthe` | `true` |
| `/napthenhanh <serial> <pin> <amount> <telco>` | Quick card recharge (when `card-config.yml -> enabled: true`) | `simppay.napthenhanh` | `true` |

### Admin Commands

| Command | Description | Permission | Default |
|---|---|---|---|
| `/simppayadmin reload` | Reload plugin configs, gateways (when idle), and milestones | `simppay.admin.reload` | `op` |
| `/simppayadmin viewhistory` (`/simppayadmin lichsu`) | View server-wide recharge history | `simppay.admin.viewhistory` | `op` |
| `/simppayadmin viewhistory <player>` | View recharge history of a specific player | `simppay.admin.viewhistory` | `op` |
| `/simppayadmin deleteplayer <player>` | Reset a player's payment log and reload milestones | `simppay.admin.deleteplayer` | `op` |
| `/simppayadmin reloadservermilestone` | Reload server milestones and bossbars | `simppay.admin.reloadservermilestone` | `op` |
| `/simppayadmin reloadplayermilestone <player>` | Reload a player's personal milestones | `simppay.admin.reloadplayermilestone` | `op` |
| `/simppayadmin fakebank <amount>` | Trigger a simulated banking success event (testing) | `simppay.admin.fakebank` | `op` |
| `/simppayadmin fakecard <wrongPrice>` | Trigger a simulated card success event (testing) | `simppay.admin.fakecard` | `op` |

---

## Placeholders

Compatible with leaderboard plugins such as [ajLeaderboards](https://www.spigotmc.org/resources/ajleaderboards.85548/) or [Topper](https://www.spigotmc.org/resources/topper.101325/). Every placeholder below also has a `_formatted` variant (e.g., `%simppay_total_formatted%`) with thousands separators.

| Placeholder | Description |
|---|---|
| `%simppay_total%` / `%simppay_total_formatted%` | Player's all-time total recharge |
| `%simppay_daily_total%` / `_formatted` | Player's daily total recharge |
| `%simppay_weekly_total%` / `_formatted` | Player's weekly total recharge |
| `%simppay_monthly_total%` / `_formatted` | Player's monthly total recharge |
| `%simppay_yearly_total%` / `_formatted` | Player's yearly total recharge |
| `%simppay_server_total%` / `_formatted` | Server-wide all-time total recharge |
| `%simppay_server_daily_total%` / `_formatted` | Server-wide daily total recharge |
| `%simppay_server_weekly_total%` / `_formatted` | Server-wide weekly total recharge |
| `%simppay_server_monthly_total%` / `_formatted` | Server-wide monthly total recharge |
| `%simppay_server_yearly_total%` / `_formatted` | Server-wide yearly total recharge |
| `%simppay_bank_total%` / `_formatted` | Server-wide total via banking |
| `%simppay_card_total%` / `_formatted` | Server-wide total via scratch cards |

---

## Configuration Structure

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
│   ├── payos/
│   │   └── payos-config.yml
│   └── sepay/
│       └── sepay-config.yml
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

- Select `bank-api: PAYOS` or `bank-api: SEPAY` in `banking/banking-config.yml`
- Configure gateway credentials in `banking/payos/payos-config.yml` or `banking/sepay/sepay-config.yml`
- Configure conversion rates, promotions, and banking reward commands (`bank-global-commands`, `bank-amount-commands`) in `coins-config.yml`
- Configure H2 or MySQL 8+ (`mysql-params`) in `database-config.yml`
- Configure personal/server milestones in `moc-nap-config.yml`, `moc-nap-server-config.yml`, and first-charge rewards in `naplandau-config.yml`

---

## Building from Source

Requires **JDK 21**:

```bash
./gradlew clean check build
```

The shaded plugin JAR is output to `build/libs/SimpPay-Paper-<version>.jar`.

[![Powered by DartNode](https://dartnode.com/branding/DN-Open-Source-sm.png)](https://dartnode.com "Powered by DartNode - Free VPS for Open Source")
