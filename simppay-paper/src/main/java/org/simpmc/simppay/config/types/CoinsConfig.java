package org.simpmc.simppay.config.types;

import de.exlll.configlib.Comment;
import de.exlll.configlib.Configuration;
import de.exlll.configlib.Ignore;
import lombok.Data;
import org.simpmc.simppay.data.card.CardPrice;
import org.simpmc.simppay.handler.data.CoinsAPI;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

@Configuration
@Data
public class CoinsConfig {
    @Ignore
    public final DateTimeFormatter formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    @Comment("Plugin sử dụng để cộng xu: PLAYERPOINTS")
    public CoinsAPI pointsProvider = CoinsAPI.PLAYERPOINTS;
    @Comment("Lượng xu cộng vào tương ứng với giá trị thẻ cào")
    public Map<CardPrice, Long> cardToCoins = Map.of(
            CardPrice._10K, 10L,
            CardPrice._20K, 20L,
            CardPrice._30K, 30L,
            CardPrice._50K, 50L,
            CardPrice._100K, 100L,
            CardPrice._200K, 200L,
            CardPrice._300K, 300L,
            CardPrice._500K, 500L,
            CardPrice._1000K, 1000L
    );
    @Comment({"Lệnh chạy tương ứng với giá trị thẻ cào", "Có hỗ trợ PlaceholderAPI dạng %player_name%"})
    public Map<CardPrice, List<String>> cardToCommands = Map.of(
            CardPrice._10K, List.of("tell %player_name% Bạn vừa nạp 10k"),
            CardPrice._20K, List.of("tell %player_name% Bạn vừa nạp 20k"),
            CardPrice._30K, List.of("tell %player_name% Bạn vừa nạp 30k"),
            CardPrice._50K, List.of("tell %player_name% Bạn vừa nạp 50k"),
            CardPrice._100K, List.of("tell %player_name% Bạn vừa nạp 100k"),
            CardPrice._200K, List.of("tell %player_name% Bạn vừa nạp 200k"),
            CardPrice._300K, List.of("tell %player_name% Bạn vừa nạp 300k"),
            CardPrice._500K, List.of("tell %player_name% Bạn vừa nạp 500k"),
            CardPrice._1000K, List.of("tell %player_name% Bạn vừa nạp 1000k")
    );
    @Comment({"Lệnh chạy cho MỌI giao dịch nạp ngân hàng thành công",
            "Hỗ trợ PlaceholderAPI (%player_name%, ...) và placeholder tích hợp: {player}, {amount}, {amount_formatted}, {coins}"})
    public List<String> bankGlobalCommands = List.of();
    @Comment({"Lệnh thưởng theo mốc mệnh giá nạp ngân hàng (chọn mốc cao nhất <= số tiền nạp)",
            "Ví dụ:",
            "  50000:",
            "    - 'crate give %player_name% vip 1'",
            "  100000:",
            "    - 'crate give %player_name% vip 3'"})
    public Map<Long, List<String>> bankAmountCommands = new java.util.LinkedHashMap<>();
    @Comment({"Công thức tính xu được nhận khi nạp chuyển khoản",
            "- Số xu nhận được = Số xu tiêu chuẩn + Số xu được nhận thêm + (Số tiền nạp chuyển khoản / 1000) × Khuyến mãi)",
            "Trong đó:",
            "- Số xu tiêu chuẩn = (Số tiền nạp chuyển khoản / 1000) x Tỷ lệ tiêu chuẩn cho chuyển khoản",
            "- Số xu được nhận thêm = (Số tiền nạp chuyển khoản / 1000) × Tỷ lệ nhận thêm cho chuyển khoản",
            " ",
            "Lượng xu tiêu chuẩn cộng vào tương ứng với mỗi 1000đ nạp chuyển khoản", "Mặc định: 1000đ = 1 xu"})
    public double baseBankRate = 1.0;
    @Comment({"Tỷ lệ nhận thêm cho chuyển khoản, tương ứng với mõi 1000đ khi nạp chuyển khoản",
            "Mặc định: 1000đ = 0.5 xu"})

    public double extraBankRate = 0.5;

    @Comment({"Giá trị khuyến mãi thêm",
            "VD: ",
            "0: Không có khuyến mãi",
            "0.5: Khuyến mãi 50%, VD: nạp 100k được 150k",
            "1: Khuyến mãi 100%, VD: nạp 100k được 200k",
            "1.5: Khuyến mãi 150%, VD: nạp 100k được 250k"})
    public double promoRate = 0.0;
    @Comment("Thời gian kết thúc khuyến mãi")
    public LocalDateTime promoEndTime = LocalDateTime.parse("30/04/1975 11:30", formatter);

    public double getPromoRate() {
        if (promoEndTime == null || promoEndTime.isBefore(LocalDateTime.now())) {
            return 0.0;
        }
        if (!Double.isFinite(promoRate)) {
            return 0.0;
        }
        return Math.max(0.0, promoRate);
    }

    public double getEffectivePromoRate() {
        org.simpmc.simppay.SPPlugin plugin = org.simpmc.simppay.SPPlugin.getInstance();
        if (plugin != null && plugin.getHappyHourService() != null) {
            return getEffectivePromoRate(
                    plugin.getHappyHourService().getActiveBonusRate(),
                    plugin.getHappyHourService().isStackWithManualPromo()
            );
        }
        return getPromoRate();
    }

    public double getEffectivePromoRate(double happyHourBonus, boolean stackWithManual) {
        double manual = getPromoRate();
        double hh = Double.isFinite(happyHourBonus) ? Math.max(0.0, happyHourBonus) : 0.0;
        if (hh <= 0.0) {
            return manual;
        }
        if (stackWithManual) {
            return java.math.BigDecimal.valueOf(manual)
                    .add(java.math.BigDecimal.valueOf(hh))
                    .doubleValue();
        }
        return Math.max(manual, hh);
    }

    public double getEffectiveBankRatePer1000() {
        return getEffectiveBankRatePer1000(getEffectivePromoRate());
    }

    public double getEffectiveBankRatePer1000(double effectivePromo) {
        if (!Double.isFinite(baseBankRate) || baseBankRate <= 0.0) {
            return 0.0;
        }
        double safeExtraRate = Double.isFinite(extraBankRate) ? Math.max(0.0, extraBankRate) : 0.0;
        double safePromo = Double.isFinite(effectivePromo) ? Math.max(0.0, effectivePromo) : 0.0;
        return java.math.BigDecimal.valueOf(baseBankRate)
                .add(java.math.BigDecimal.valueOf(safeExtraRate))
                .add(java.math.BigDecimal.valueOf(safePromo))
                .doubleValue();
    }

    public long calculateCardCoins(CardPrice price) {
        return calculateCardCoins(price, getEffectivePromoRate());
    }

    public long calculateCardCoins(CardPrice price, double effectivePromo) {
        if (price == null || cardToCoins == null) {
            return 0L;
        }
        Long baseCoinObj = cardToCoins.get(price);
        if (baseCoinObj == null || baseCoinObj <= 0L) {
            return 0L;
        }
        double safePromo = Double.isFinite(effectivePromo) ? Math.max(0.0, effectivePromo) : 0.0;
        java.math.BigDecimal base = java.math.BigDecimal.valueOf(baseCoinObj);
        java.math.BigDecimal promo = base.multiply(java.math.BigDecimal.valueOf(safePromo));
        return base.add(promo).longValue();
    }

    public long calculateBankCoins(double amountVnd) {
        return calculateBankCoins(amountVnd, getEffectivePromoRate());
    }

    public long calculateBankCoins(double amountVnd, double effectivePromo) {
        if (!Double.isFinite(amountVnd) || amountVnd <= 0.0
                || !Double.isFinite(baseBankRate) || baseBankRate <= 0.0) {
            return 0L;
        }
        double safeExtraRate = Double.isFinite(extraBankRate) ? Math.max(0.0, extraBankRate) : 0.0;
        double safePromo = Double.isFinite(effectivePromo) ? Math.max(0.0, effectivePromo) : 0.0;
        java.math.BigDecimal units = java.math.BigDecimal.valueOf(amountVnd)
                .divide(java.math.BigDecimal.valueOf(1000L), 10, java.math.RoundingMode.HALF_UP);
        java.math.BigDecimal base = units.multiply(java.math.BigDecimal.valueOf(baseBankRate));
        java.math.BigDecimal extra = units.multiply(java.math.BigDecimal.valueOf(safeExtraRate));
        java.math.BigDecimal promo = units.multiply(java.math.BigDecimal.valueOf(safePromo));
        return base.add(extra).add(promo).longValue();
    }

    /**
     * Resolves all console commands to execute for a successful banking deposit:
     * all non-blank entries in {@link #bankGlobalCommands} plus the commands of the highest
     * configured threshold in {@link #bankAmountCommands} that is {@code <= amountVnd}.
     */
    public List<String> resolveBankCommands(double amountVnd) {
        if (!Double.isFinite(amountVnd) || amountVnd <= 0.0) {
            return List.of();
        }
        long amount = Math.round(amountVnd);
        List<String> resolved = new java.util.ArrayList<>();
        if (bankGlobalCommands != null) {
            for (String cmd : bankGlobalCommands) {
                if (cmd != null && !cmd.isBlank()) {
                    resolved.add(cmd);
                }
            }
        }
        if (bankAmountCommands != null && !bankAmountCommands.isEmpty()) {
            long bestTier = -1L;
            List<String> bestTierCommands = null;
            for (Map.Entry<Long, List<String>> entry : bankAmountCommands.entrySet()) {
                Long threshold = entry.getKey();
                List<String> cmds = entry.getValue();
                if (threshold == null || threshold <= 0L || cmds == null || cmds.isEmpty()) {
                    continue;
                }
                if (threshold <= amount && threshold > bestTier) {
                    bestTier = threshold;
                    bestTierCommands = cmds;
                }
            }
            if (bestTierCommands != null) {
                for (String cmd : bestTierCommands) {
                    if (cmd != null && !cmd.isBlank()) {
                        resolved.add(cmd);
                    }
                }
            }
        }
        return resolved;
    }
}
