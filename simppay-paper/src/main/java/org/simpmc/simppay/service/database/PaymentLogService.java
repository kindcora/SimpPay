package org.simpmc.simppay.service.database;

import com.j256.ormlite.dao.Dao;
import com.j256.ormlite.dao.GenericRawResults;
import com.j256.ormlite.stmt.DeleteBuilder;
import com.j256.ormlite.stmt.QueryBuilder;
import org.simpmc.simppay.data.PaymentType;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.database.dto.PaymentRecord;
import org.simpmc.simppay.database.entities.BankingPayment;
import org.simpmc.simppay.database.entities.CardPayment;
import org.simpmc.simppay.database.entities.SPPlayer;
import org.simpmc.simppay.model.Payment;
import org.simpmc.simppay.util.CalendarUtil;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public class PaymentLogService {
    private final Dao<BankingPayment, UUID> bankDao;
    private final Dao<CardPayment, UUID> cardDao;

    public PaymentLogService(Database database) {
        this.bankDao = database.getBankDao();
        this.cardDao = database.getCardDao();
    }

    public boolean todaysPaymentExists(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        try {
            long epoch = System.currentTimeMillis();
            long startOfDay = CalendarUtil.getFirstHourOfDay(epoch);
            long endOfDay = CalendarUtil.getLastHourOfDay(epoch);

            long bankCount = bankDao.queryBuilder()
                    .where()
                    .eq("player_uuid", playerId)
                    .and()
                    .between("timestamp", startOfDay, endOfDay)
                    .countOf();
            if (bankCount > 0) {
                return true;
            }
            long cardCount = cardDao.queryBuilder()
                    .where()
                    .eq("player_uuid", playerId)
                    .and()
                    .between("timestamp", startOfDay, endOfDay)
                    .countOf();
            return cardCount > 0;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    public List<PaymentRecord> getPaymentsByPlayer(SPPlayer playerId) {
        if (playerId == null) {
            return List.of();
        }
        try {
            List<PaymentRecord> payments = new ArrayList<>(bankDao.queryBuilder()
                    .orderBy("timestamp", false)
                    .where()
                    .eq("player_uuid", playerId)
                    .query()
                    .stream()
                    .map(PaymentRecord::fromBank)
                    .toList());

            payments.addAll(cardDao.queryBuilder()
                    .orderBy("timestamp", false)
                    .where()
                    .eq("player_uuid", playerId)
                    .query()
                    .stream()
                    .map(PaymentRecord::fromCard)
                    .toList());

            payments.sort(Comparator.comparing(PaymentRecord::getTimestamp).reversed());
            return payments;
        } catch (Exception e) {
            e.printStackTrace();
            return List.of();
        }
    }

    public List<PaymentRecord> getEntireServerPayments() {
        try {
            List<PaymentRecord> payments = new ArrayList<>(bankDao.queryBuilder()
                    .orderBy("timestamp", false)
                    .query()
                    .stream()
                    .map(PaymentRecord::fromBank)
                    .toList());

            payments.addAll(cardDao.queryBuilder()
                    .orderBy("timestamp", false)
                    .query()
                    .stream()
                    .map(PaymentRecord::fromCard)
                    .toList());

            payments.sort(Comparator.comparing(PaymentRecord::getTimestamp).reversed());
            return payments;
        } catch (Exception e) {
            e.printStackTrace();
            return List.of();
        }
    }

    public void resetPlayerPaymentLog(SPPlayer playerId) {
        if (playerId == null) {
            return;
        }
        try {
            DeleteBuilder<BankingPayment, UUID> bankDelete = bankDao.deleteBuilder();
            bankDelete.where().eq("player_uuid", playerId);
            int removedBanks = bankDelete.delete();

            DeleteBuilder<CardPayment, UUID> cardDelete = cardDao.deleteBuilder();
            cardDelete.where().eq("player_uuid", playerId);
            int removedCards = cardDelete.delete();

            MessageUtil.debug(String.format("Removed %d bank and %d card payments for %s", removedBanks, removedCards, playerId.getName()));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public Double getPlayerTotalAmount(SPPlayer playerId) {
        if (playerId == null) {
            return 0.0;
        }
        try {
            QueryBuilder<BankingPayment, UUID> bankQb = bankDao.queryBuilder();
            bankQb.selectRaw("COALESCE(SUM(amount), 0)");
            bankQb.where().eq("player_uuid", playerId);

            QueryBuilder<CardPayment, UUID> cardQb = cardDao.queryBuilder();
            cardQb.selectRaw("COALESCE(SUM(amount), 0)");
            cardQb.where().eq("player_uuid", playerId);

            return querySum(bankQb) + querySum(cardQb);
        } catch (Exception e) {
            e.printStackTrace();
            return 0.0;
        }
    }

    public long getEntireServerAmount() {
        return getEntireServerBankAmount() + getEntireServerCardAmount();
    }

    public long getEntireServerBankAmount() {
        try {
            QueryBuilder<BankingPayment, UUID> bankQb = bankDao.queryBuilder();
            bankQb.selectRaw("COALESCE(SUM(amount), 0)");
            return (long) querySum(bankQb);
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getEntireServerCardAmount() {
        try {
            QueryBuilder<CardPayment, UUID> cardQb = cardDao.queryBuilder();
            cardQb.selectRaw("COALESCE(SUM(amount), 0)");
            return (long) querySum(cardQb);
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getEntireServerDailyAmount() {
        try {
            long epoch = System.currentTimeMillis();
            return queryForServerAmount(CalendarUtil.getFirstHourOfDay(epoch), CalendarUtil.getLastHourOfDay(epoch));
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getEntireServerWeeklyAmount() {
        try {
            long epoch = System.currentTimeMillis();
            return queryForServerAmount(CalendarUtil.getFirstDayOfWeek(epoch), CalendarUtil.getLastDayOfWeek(epoch));
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getEntireServerMonthlyAmount() {
        try {
            long epoch = System.currentTimeMillis();
            return queryForServerAmount(CalendarUtil.getFirstDayOfMonth(epoch), CalendarUtil.getLastDayOfMonth(epoch));
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getEntireServerYearlyAmount() {
        try {
            long epoch = System.currentTimeMillis();
            return queryForServerAmount(CalendarUtil.getFirstDayOfYear(epoch), CalendarUtil.getLastDayOfYear(epoch));
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getPlayerDailyAmount(SPPlayer playerId) {
        if (playerId == null) {
            return 0L;
        }
        try {
            long epoch = System.currentTimeMillis();
            return queryForPlayerAmount(playerId, CalendarUtil.getFirstHourOfDay(epoch), CalendarUtil.getLastHourOfDay(epoch));
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getPlayerWeeklyAmount(SPPlayer playerId) {
        if (playerId == null) {
            return 0L;
        }
        try {
            long epoch = System.currentTimeMillis();
            return queryForPlayerAmount(playerId, CalendarUtil.getFirstDayOfWeek(epoch), CalendarUtil.getLastDayOfWeek(epoch));
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getPlayerMonthlyAmount(SPPlayer playerId) {
        if (playerId == null) {
            return 0L;
        }
        try {
            long epoch = System.currentTimeMillis();
            return queryForPlayerAmount(playerId, CalendarUtil.getFirstDayOfMonth(epoch), CalendarUtil.getLastDayOfMonth(epoch));
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public long getPlayerYearlyAmount(SPPlayer playerId) {
        if (playerId == null) {
            return 0L;
        }
        try {
            long epoch = System.currentTimeMillis();
            return queryForPlayerAmount(playerId, CalendarUtil.getFirstDayOfYear(epoch), CalendarUtil.getLastDayOfYear(epoch));
        } catch (Exception e) {
            e.printStackTrace();
            return 0L;
        }
    }

    public record PeriodTotals(
            long all,
            long daily,
            long weekly,
            long monthly,
            long yearly,
            long bankAll,
            long cardAll
    ) {
        public static final PeriodTotals ZERO = new PeriodTotals(0L, 0L, 0L, 0L, 0L, 0L, 0L);
    }

    /**
     * Fetches all 5 period totals (all/daily/weekly/monthly/yearly) for one player in just 2 SQL queries
     * (1 on {@code banking_payments} + 1 on {@code card_payments}) instead of 10 separate queries.
     */
    public PeriodTotals getPlayerAllPeriodTotals(SPPlayer player) {
        if (player == null) {
            return PeriodTotals.ZERO;
        }
        try {
            long epoch = System.currentTimeMillis();
            double[] bank = queryPeriodBuckets(bankDao.queryBuilder(), player, epoch);
            double[] card = queryPeriodBuckets(cardDao.queryBuilder(), player, epoch);
            return new PeriodTotals(
                    (long) (bank[0] + card[0]),
                    (long) (bank[1] + card[1]),
                    (long) (bank[2] + card[2]),
                    (long) (bank[3] + card[3]),
                    (long) (bank[4] + card[4]),
                    (long) bank[0],
                    (long) card[0]
            );
        } catch (Exception e) {
            e.printStackTrace();
            return PeriodTotals.ZERO;
        }
    }

    /**
     * Fetches all server-wide period totals + bank/card breakdown in just 2 SQL queries instead of 10.
     */
    public PeriodTotals getServerAllPeriodTotals() {
        try {
            long epoch = System.currentTimeMillis();
            double[] bank = queryPeriodBuckets(bankDao.queryBuilder(), null, epoch);
            double[] card = queryPeriodBuckets(cardDao.queryBuilder(), null, epoch);
            return new PeriodTotals(
                    (long) (bank[0] + card[0]),
                    (long) (bank[1] + card[1]),
                    (long) (bank[2] + card[2]),
                    (long) (bank[3] + card[3]),
                    (long) (bank[4] + card[4]),
                    (long) bank[0],
                    (long) card[0]
            );
        } catch (Exception e) {
            e.printStackTrace();
            return PeriodTotals.ZERO;
        }
    }

    private double[] queryPeriodBuckets(QueryBuilder<?, UUID> qb, SPPlayer player, long epoch) throws Exception {
        long dStart = CalendarUtil.getFirstHourOfDay(epoch);
        long dEnd = CalendarUtil.getLastHourOfDay(epoch);
        long wStart = CalendarUtil.getFirstDayOfWeek(epoch);
        long wEnd = CalendarUtil.getLastDayOfWeek(epoch);
        long mStart = CalendarUtil.getFirstDayOfMonth(epoch);
        long mEnd = CalendarUtil.getLastDayOfMonth(epoch);
        long yStart = CalendarUtil.getFirstDayOfYear(epoch);
        long yEnd = CalendarUtil.getLastDayOfYear(epoch);

        qb.selectRaw(
                "COALESCE(SUM(amount), 0)",
                "COALESCE(SUM(CASE WHEN timestamp BETWEEN " + dStart + " AND " + dEnd + " THEN amount ELSE 0 END), 0)",
                "COALESCE(SUM(CASE WHEN timestamp BETWEEN " + wStart + " AND " + wEnd + " THEN amount ELSE 0 END), 0)",
                "COALESCE(SUM(CASE WHEN timestamp BETWEEN " + mStart + " AND " + mEnd + " THEN amount ELSE 0 END), 0)",
                "COALESCE(SUM(CASE WHEN timestamp BETWEEN " + yStart + " AND " + yEnd + " THEN amount ELSE 0 END), 0)"
        );
        if (player != null) {
            qb.where().eq("player_uuid", player);
        }
        double[] sums = new double[5];
        try (GenericRawResults<String[]> results = qb.queryRaw()) {
            String[] row = results.getFirstResult();
            if (row != null) {
                for (int i = 0; i < Math.min(5, row.length); i++) {
                    if (row[i] != null && !row[i].isBlank()) {
                        sums[i] = Double.parseDouble(row[i]);
                    }
                }
            }
        }
        return sums;
    }

    private long queryForServerAmount(long start, long end) throws Exception {
        QueryBuilder<BankingPayment, UUID> bankQb = bankDao.queryBuilder();
        bankQb.selectRaw("COALESCE(SUM(amount), 0)");
        bankQb.where().between("timestamp", start, end);

        QueryBuilder<CardPayment, UUID> cardQb = cardDao.queryBuilder();
        cardQb.selectRaw("COALESCE(SUM(amount), 0)");
        cardQb.where().between("timestamp", start, end);

        return (long) (querySum(bankQb) + querySum(cardQb));
    }

    private long queryForPlayerAmount(SPPlayer playerId, long start, long end) throws Exception {
        QueryBuilder<BankingPayment, UUID> bankQb = bankDao.queryBuilder();
        bankQb.selectRaw("COALESCE(SUM(amount), 0)");
        bankQb.where().between("timestamp", start, end)
                .and()
                .eq("player_uuid", playerId);

        QueryBuilder<CardPayment, UUID> cardQb = cardDao.queryBuilder();
        cardQb.selectRaw("COALESCE(SUM(amount), 0)");
        cardQb.where().between("timestamp", start, end)
                .and()
                .eq("player_uuid", playerId);

        return (long) (querySum(bankQb) + querySum(cardQb));
    }

    private double querySum(QueryBuilder<?, ?> qb) throws Exception {
        try (GenericRawResults<String[]> results = qb.queryRaw()) {
            String[] row = results.getFirstResult();
            if (row == null || row.length == 0 || row[0] == null) {
                return 0.0;
            }
            return Double.parseDouble(row[0]);
        }
    }

    public void removePayment(Payment payment) {
        if (payment == null) {
            return;
        }
        if (payment.getPaymentType() == PaymentType.BANKING) {
            removeBankingPayment(payment.getPaymentID());
            return;
        }
        if (payment.getPaymentType() == PaymentType.CARD) {
            removeCardPayment(payment.getPaymentID());
            return;
        }
        throw new IllegalArgumentException("Invalid payment type: " + payment.getPaymentType());
    }

    public void addPayment(Payment payment) {
        if (payment == null) {
            return;
        }
        if (payment.getPaymentType() == PaymentType.BANKING) {
            addBankingPayment(new BankingPayment(payment));
            return;
        }
        if (payment.getPaymentType() == PaymentType.CARD) {
            addCardPayment(new CardPayment(payment));
            return;
        }
        throw new IllegalArgumentException("Invalid payment type: " + payment.getPaymentType());
    }

    public boolean paymentExists(UUID paymentID) {
        if (paymentID == null) {
            return false;
        }
        try {
            return bankDao.idExists(paymentID) || cardDao.idExists(paymentID);
        } catch (Exception e) {
            logSevere("Failed to check payment existence for payment=" + paymentID + ": " + e.getMessage(), e);
            return false;
        }
    }

    public boolean existsBankingRefId(String refId) {
        if (refId == null || refId.isBlank()) {
            return false;
        }
        try {
            return bankDao.queryBuilder()
                    .where()
                    .eq("ref_id", refId.trim())
                    .countOf() > 0;
        } catch (Exception e) {
            logSevere("Failed to check banking ref_id existence for refId=" + refId + ": " + e.getMessage(), e);
            return false;
        }
    }

    /**
     * Checks whether a banking ref_id already exists either as an exact match OR as a settled
     * SePay audit key ({@code SEPAY:<orderCode>:<txKey>}). Prevents post-restart double reconciliation
     * while guarding against SQL {@code LIKE} wildcard characters ({@code %}, {@code _}).
     */
    public boolean existsBankingRefIdOrOrderPrefix(String refId) {
        if (refId == null || refId.isBlank()) {
            return false;
        }
        String trimmed = refId.trim();
        if (existsBankingRefId(trimmed)) {
            return true;
        }
        if (trimmed.startsWith("SEPAY:") || trimmed.contains("%") || trimmed.contains("_")) {
            return false;
        }
        try {
            String exactPrefix = "SEPAY:" + trimmed + ":";
            List<BankingPayment> matches = bankDao.queryBuilder()
                    .where()
                    .like("ref_id", exactPrefix + "%")
                    .query();
            for (BankingPayment bp : matches) {
                if (bp != null && bp.getRefID() != null && bp.getRefID().startsWith(exactPrefix)) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            logSevere("Failed to check banking ref_id prefix existence for refId=" + trimmed + ": " + e.getMessage(), e);
            return false;
        }
    }

    private void addBankingPayment(BankingPayment payment) {
        try {
            bankDao.createOrUpdate(payment);
        } catch (Exception e) {
            logSevere("FAILED to persist BankingPayment payment=" + payment.getPaymentID()
                    + ", player=" + (payment.getPlayer() != null ? payment.getPlayer().getUuid() : "null")
                    + ", amount=" + payment.getAmount()
                    + ", refID=" + payment.getRefID() + ": " + e.getMessage(), e);
        }
    }

    private void addCardPayment(CardPayment payment) {
        try {
            cardDao.createOrUpdate(payment);
        } catch (Exception e) {
            logSevere("FAILED to persist CardPayment payment=" + payment.getPaymentID()
                    + ", player=" + (payment.getPlayer() != null ? payment.getPlayer().getUuid() : "null")
                    + ", amount=" + payment.getAmount()
                    + ", refID=" + payment.getRefID() + ": " + e.getMessage(), e);
        }
    }

    private void removeBankingPayment(UUID paymentID) {
        try {
            BankingPayment payment = bankDao.queryForId(paymentID);
            if (payment != null) {
                bankDao.delete(payment);
            }
        } catch (Exception e) {
            logSevere("Failed to remove BankingPayment payment=" + paymentID + ": " + e.getMessage(), e);
        }
    }

    private void removeCardPayment(UUID paymentID) {
        try {
            CardPayment payment = cardDao.queryForId(paymentID);
            if (payment != null) {
                cardDao.delete(payment);
            }
        } catch (Exception e) {
            logSevere("Failed to remove CardPayment payment=" + paymentID + ": " + e.getMessage(), e);
        }
    }

    private static void logSevere(String message, Exception e) {
        org.simpmc.simppay.SPPlugin plugin = org.simpmc.simppay.SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().severe("[SimpPay-Audit] " + message);
        } else {
            System.err.println("[SimpPay-Audit] " + message);
        }
        e.printStackTrace();
    }


}
