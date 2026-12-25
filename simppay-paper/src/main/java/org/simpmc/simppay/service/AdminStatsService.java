package org.simpmc.simppay.service;

import org.simpmc.simppay.data.PaymentType;
import org.simpmc.simppay.database.dto.PaymentRecord;
import org.simpmc.simppay.service.database.PaymentLogService;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Computes real-time revenue statistics, top donors, and sanitized UTF-8 CSV accounting exports.
 */
public class AdminStatsService {
    private static final DateTimeFormatter CSV_TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter FILE_DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter FILE_TS_FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    public record TopDonor(String playerName, double totalVnd, long txCount) {
    }

    public record RevenueStats(
            long allTimeVnd,
            long dailyVnd,
            long weeklyVnd,
            long monthlyVnd,
            long yearlyVnd,
            long bankVnd,
            long cardVnd,
            long totalTxCount,
            long bankTxCount,
            long cardTxCount,
            long todayTxCount,
            long bundlePurchases,
            double bundleRevenueVnd,
            long couponUsages,
            List<TopDonor> topDonors
    ) {
    }

    public record ExportResult(File file, int rowCount, double totalVnd) {
    }

    private final PaymentLogService paymentLogService;
    private final BundleService bundleService;
    private final CouponService couponService;

    public AdminStatsService(PaymentLogService paymentLogService, BundleService bundleService, CouponService couponService) {
        this.paymentLogService = paymentLogService;
        this.bundleService = bundleService;
        this.couponService = couponService;
    }

    public RevenueStats computeStats(int topLimit, ZoneId zone) {
        ZoneId effectiveZone = zone != null ? zone : ZoneId.of("Asia/Ho_Chi_Minh");
        long allTime = paymentLogService.getEntireServerAmount();
        long daily = paymentLogService.getEntireServerDailyAmount();
        long weekly = paymentLogService.getEntireServerWeeklyAmount();
        long monthly = paymentLogService.getEntireServerMonthlyAmount();
        long yearly = paymentLogService.getEntireServerYearlyAmount();
        long bank = paymentLogService.getEntireServerBankAmount();
        long card = paymentLogService.getEntireServerCardAmount();

        List<PaymentRecord> allRecords = paymentLogService.getEntireServerPayments();
        LocalDate today = LocalDate.now(effectiveZone);

        long bankCount = 0L;
        long cardCount = 0L;
        long todayCount = 0L;
        Map<String, double[]> donorTotals = new LinkedHashMap<>();
        Map<String, Long> donorCounts = new LinkedHashMap<>();

        for (PaymentRecord r : allRecords) {
            if (r.getPaymentType() == PaymentType.BANKING) {
                bankCount++;
            } else if (r.getPaymentType() == PaymentType.CARD) {
                cardCount++;
            }
            if (r.getTimestamp() != null) {
                LocalDate txDate = r.getTimestamp().toInstant().atZone(effectiveZone).toLocalDate();
                if (today.equals(txDate)) {
                    todayCount++;
                }
            }
            String name = (r.getPlayerName() != null && !r.getPlayerName().isBlank()) ? r.getPlayerName() : "Unknown";
            donorTotals.computeIfAbsent(name, k -> new double[1])[0] += r.getAmount();
            donorCounts.merge(name, 1L, Long::sum);
        }

        List<TopDonor> topDonors = new ArrayList<>();
        for (Map.Entry<String, double[]> entry : donorTotals.entrySet()) {
            String name = entry.getKey();
            topDonors.add(new TopDonor(name, entry.getValue()[0], donorCounts.getOrDefault(name, 0L)));
        }
        topDonors.sort(Comparator.comparingDouble(TopDonor::totalVnd).reversed());
        if (topLimit > 0 && topDonors.size() > topLimit) {
            topDonors = new ArrayList<>(topDonors.subList(0, topLimit));
        }

        BundleService.BundleStats bStats = bundleService != null
                ? bundleService.getBundleStats()
                : new BundleService.BundleStats(0L, 0.0);
        long couponUses = couponService != null ? couponService.getTotalUsageCount() : 0L;

        return new RevenueStats(
                allTime, daily, weekly, monthly, yearly, bank, card,
                allRecords.size(), bankCount, cardCount, todayCount,
                bStats.totalPurchases(), bStats.totalRevenueVnd(),
                couponUses, topDonors
        );
    }

    /**
     * Exports filtered payment records to a UTF-8 BOM CSV file inside {@code exportDir}.
     * If {@code fromDate} or {@code toDate} is null, exports all historical records.
     */
    public ExportResult exportCsv(File exportDir, LocalDate fromDate, LocalDate toDate, ZoneId zone) throws IOException {
        ZoneId effectiveZone = zone != null ? zone : ZoneId.of("Asia/Ho_Chi_Minh");
        if (!exportDir.exists() && !exportDir.mkdirs()) {
            throw new IOException("Could not create export directory: " + exportDir.getAbsolutePath());
        }

        long startMillis = fromDate != null
                ? fromDate.atStartOfDay(effectiveZone).toInstant().toEpochMilli()
                : Long.MIN_VALUE;
        long endMillis = toDate != null
                ? toDate.plusDays(1).atStartOfDay(effectiveZone).toInstant().toEpochMilli() - 1L
                : Long.MAX_VALUE;

        String filename;
        if (fromDate != null && toDate != null) {
            filename = "simppay-export-" + FILE_DATE_FMT.format(fromDate) + "-" + FILE_DATE_FMT.format(toDate) + ".csv";
        } else {
            filename = "simppay-export-all-" + FILE_TS_FMT.format(ZonedDateTime.now(effectiveZone)) + ".csv";
        }
        File outFile = new File(exportDir, filename);

        List<PaymentRecord> records = paymentLogService.getEntireServerPayments();
        int rows = 0;
        double totalVnd = 0.0;

        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(outFile), StandardCharsets.UTF_8))) {
            // UTF-8 BOM so Microsoft Excel on Windows displays Vietnamese characters cleanly
            writer.write('\uFEFF');
            writer.write("timestamp_vn,payment_id,type,player_name,amount_vnd,provider,ref_id");
            writer.newLine();

            for (PaymentRecord r : records) {
                long ts = r.getTimestamp() != null ? r.getTimestamp().getTime() : 0L;
                if (ts < startMillis || ts > endMillis) {
                    continue;
                }
                String tsFormatted = CSV_TS_FMT.format(Instant.ofEpochMilli(ts).atZone(effectiveZone));
                String type = r.getPaymentType() != null ? r.getPaymentType().name() : "";
                String line = String.join(",",
                        escapeCsv(tsFormatted),
                        escapeCsv(r.getPaymentId() != null ? r.getPaymentId().toString() : ""),
                        escapeCsv(type),
                        escapeCsv(r.getPlayerName() != null ? r.getPlayerName() : ""),
                        escapeCsv(String.valueOf(Math.round(r.getAmount()))),
                        escapeCsv(r.getProvider() != null ? r.getProvider() : ""),
                        escapeCsv(r.getRefId() != null ? r.getRefId() : "")
                );
                writer.write(line);
                writer.newLine();
                rows++;
                totalVnd += r.getAmount();
            }
        }
        return new ExportResult(outFile, rows, totalVnd);
    }

    /**
     * Escapes CSV cell values and neutralizes spreadsheet formula injection (=, +, -, @, tab, CR).
     */
    public static String escapeCsv(String raw) {
        if (raw == null) {
            return "";
        }
        String sanitized = raw;
        if (!sanitized.isEmpty()) {
            char first = sanitized.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                sanitized = "'" + sanitized;
            }
        }
        boolean needsQuotes = sanitized.contains(",") || sanitized.contains("\"")
                || sanitized.contains("\n") || sanitized.contains("\r");
        if (needsQuotes) {
            return "\"" + sanitized.replace("\"", "\"\"") + "\"";
        }
        return sanitized;
    }
}
