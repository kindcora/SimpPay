# SimpPay [![Discord](https://img.shields.io/discord/1353293624238145626.svg?label=&logo=discord&logoColor=ffffff&color=7389D8&labelColor=6A7EC2)](https://discord.typicalsmc.me/discord) ![Supported server version](https://img.shields.io/badge/minecraft-1.21.x%20%7C%2026.x-green) ![Java 21+](https://img.shields.io/badge/java-21%2B-orange)

Language: [Vietnamese](README_VN.md) | **[English](README.md)**

Automated VietQR bank transfer and prepaid mobile card recharge plugin for Vietnamese Minecraft servers (Paper / Purpur / Folia — **Minecraft 1.21.0–1.21.11 & 26.1–26.4+** in a single universal JAR).

- **Supported payment gateways:** [PayOS](https://payos.vn/) (VietQR banking), [TheSieuToc](https://thesieutoc.net/) (prepaid scratch cards)
- **Download compiled server plugin JAR:** [GitHub Releases](https://github.com/kindcora/SimpPay/releases)
- **Maven Packages:** [GitHub Packages](https://github.com/kindcora/SimpPay/packages) (`org.simpmc:simppay-api`, `org.simpmc:simppay-paper`)

![Bstats](https://bstats.org/signatures/bukkit/SimpPay.svg)

---

## Features

- **Universal 1.21.x & 26.x Support (Single JAR):**
  - Compiled to Java 21 bytecode — runs natively on both **Minecraft 1.21.0–1.21.11 (Java 21)** and **Minecraft 26.1–26.4+ (Java 25, unobfuscated Paper/Folia)**
  - Zero-NMS native Bukkit/Paper commands & zero-NMS Paper `MenuType.ANVIL` (`AnvilView`) input on 1.21.4–26.x+ (with `AnvilGUI 1.10.13` fallback for 1.21.0–1.21.3)
  - Powered by `PacketEvents 2.15.1`, `InventoryFramework 3.8.0-rc1` (26.x support), `FoliaLib 0.5.2`, and `ConfigLib 4.8.1`
- **Automated Banking (PayOS VietQR)** & **Scratch Card Recharge (TheSieuToc)** with QR map display and clickable checkout link
- **Real-Money Transaction Hardening:**
  - Atomic single-settlement claiming & idempotency guards to prevent double-crediting coins, commands, or DB rows
  - Safe `/bank cancel` vs. `PAID` reconciliation (if a player paid right before cancelling, coins are credited instead of lost)
  - Resilient polling across transient HTTP `429` / `5xx` / `UNDERPAID` gateway responses and brief player disconnects
  - Exact `BigDecimal` coin calculation (eliminates floating-point truncation)
  - Idempotent H2 and MySQL schema/index initialization and `[SimpPay-Audit]` audit logs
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
3. Start the server once to generate configuration files under `plugins/SimpPay/`, configure your PayOS / TheSieuToc API keys and database settings, then run `/simppayadmin reload` (or restart).

> **Production Safety Tip:** Always test with a small amount (e.g., 10,000 VND) with `debug: true` first, and back up `plugins/SimpPay/last_id.txt` together with your database to prevent PayOS `orderCode` collisions.

---

## Commands & Permissions

### Player Commands

| Command | Description | Permission | Default |
|---|---|---|---|
| `/napthe` | Open card recharge GUI (or Bedrock form) | `simppay.napthe` | `true` |
| `/napthenhanh <serial> <pin> <amount> <telco>` | Quick card recharge with tab-completion | `simppay.napthenhanh` | `true` |
| `/bank <amount>` (`/banking <amount>`) | Create a PayOS VietQR deposit session | `simppay.banking` | `true` |
| `/bank cancel` | Cancel your active PayOS banking session | `simppay.banking` | `true` |
| `/lichsunapthe` | View your personal recharge history | `simppay.lichsunapthe` | `true` |

### Admin Commands

| Command | Description | Permission | Default |
|---|---|---|---|
| `/simppayadmin reload` | Reload plugin configs and milestones | `simppay.admin.reload` | `op` |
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

- Customize GUI layouts in `menus/`
- Configure gateway credentials in `banking/payos/payos-config.yml` and `card/thesieutoc/thesieutoc-config.yml`
- General settings live in `main-config.yml`; messages & sounds live in `message-config.yml`
- Configure conversion rates & promotions in `coins-config.yml`
- Configure personal/server milestones in `moc-nap-config.yml`, `moc-nap-server-config.yml`, and first-charge rewards in `naplandau-config.yml`

---

## Building from Source

Requires **JDK 21**:

```bash
./gradlew clean check build
```

The shaded plugin JAR is output to `build/libs/SimpPay-Paper-<version>.jar`.

[![Powered by DartNode](https://dartnode.com/branding/DN-Open-Source-sm.png)](https://dartnode.com "Powered by DartNode - Free VPS for Open Source")
