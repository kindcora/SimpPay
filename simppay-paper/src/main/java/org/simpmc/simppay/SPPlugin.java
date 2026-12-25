package org.simpmc.simppay;

import com.github.retrooper.packetevents.PacketEvents;
import com.tcoded.folialib.FoliaLib;
import io.github.retrooper.packetevents.factory.spigot.SpigotPacketEventsBuilder;
import lombok.Getter;
import me.devnatan.inventoryframework.ViewFrame;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.simpmc.simppay.api.DatabaseSettings;
import org.simpmc.simppay.commands.CommandHandler;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.DatabaseConfig;
import org.simpmc.simppay.database.Database;
import org.simpmc.simppay.hook.HookManager;
import org.simpmc.simppay.listener.internal.cache.CacheUpdaterListener;
import org.simpmc.simppay.listener.internal.milestone.MilestoneListener;
import org.simpmc.simppay.listener.internal.payment.PaymentHandlingListener;
import org.simpmc.simppay.listener.internal.player.BankPromptListener;
import org.simpmc.simppay.listener.internal.player.NaplandauListener;
import org.simpmc.simppay.listener.internal.player.SuccessHandlingListener;
import org.simpmc.simppay.listener.internal.player.database.SuccessDatabaseHandlingListener;
import org.simpmc.simppay.menu.PaymentHistoryView;
import org.simpmc.simppay.menu.ServerPaymentHistoryView;
import org.simpmc.simppay.menu.card.CardListView;
import org.simpmc.simppay.menu.card.CardPriceView;
import org.simpmc.simppay.service.AdminStatsService;
import org.simpmc.simppay.service.BundleService;
import org.simpmc.simppay.service.CouponService;
import org.simpmc.simppay.service.DatabaseService;
import org.simpmc.simppay.service.DiscordWebhookService;
import org.simpmc.simppay.service.HappyHourService;
import org.simpmc.simppay.service.MilestoneService;
import org.simpmc.simppay.service.NetworkSyncService;
import org.simpmc.simppay.service.OrderIDService;
import org.simpmc.simppay.service.PaymentService;
import org.simpmc.simppay.service.cache.CacheDataService;

import java.io.File;
import java.sql.SQLException;
import java.util.Set;

public final class SPPlugin extends JavaPlugin {

    @Getter
    private static SPPlugin instance;
    @Getter
    private ConfigManager configManager;
    @Getter
    private FoliaLib foliaLib;
    private Database database;

    @Getter
    private CommandHandler commandHandler;

    @Getter
    private PaymentService paymentService;
    @Getter
    private CacheDataService cacheDataService;
    @Getter
    private MilestoneService milestoneService;
    @Getter
    private DatabaseService databaseService;
    @Getter
    private DiscordWebhookService discordWebhookService;
    @Getter
    private HappyHourService happyHourService;
    @Getter
    private CouponService couponService;
    @Getter
    private BundleService bundleService;
    @Getter
    private AdminStatsService adminStatsService;
    @Getter
    private NetworkSyncService networkSyncService;
    private HookManager hookManager;
    private boolean dev = false;
    @Getter
    private ViewFrame viewFrame;
    @Getter
    private boolean floodgateEnabled;

    @Override
    public void onLoad() {
        PacketEvents.setAPI(SpigotPacketEventsBuilder.build(this));
        PacketEvents.getAPI().load();
        commandHandler = new CommandHandler(this);
        commandHandler.onLoad();
    }

    @Override
    public void onEnable() {
        instance = this;
        PacketEvents.getAPI().init();
        registerMetrics();
        if (getServer().getPluginManager().getPlugin("floodgate") != null) {
            floodgateEnabled = true;
            getLogger().info("Enabled floodgate support");
        }
        OrderIDService.init(this);
        foliaLib = new FoliaLib(this);
        // Plugin startup logic
        configManager = new ConfigManager(this);
        try {
            DatabaseSettings databaseConf = ConfigManager.getInstance().getConfig(DatabaseConfig.class);
            database = new Database(databaseConf);
        } catch (RuntimeException | SQLException e) {
            getLogger().warning("SimpPay failed to connect to database");
            this.getServer().getPluginManager().disablePlugin(this);
            e.printStackTrace();
            return;
        }
        databaseService = new DatabaseService(database);
        discordWebhookService = new DiscordWebhookService();
        couponService = new CouponService(database.getCouponUsageDao());
        bundleService = new BundleService(database.getBundlePurchaseDao());
        adminStatsService = new AdminStatsService(databaseService.getPaymentLogService(), bundleService, couponService);
        happyHourService = new HappyHourService();
        networkSyncService = new NetworkSyncService(database.getSessionLockDao(), database.getNetworkCounterDao());
        cacheDataService = CacheDataService.getInstance();
        hookManager = new HookManager(this);
        paymentService = new PaymentService();
        milestoneService = new MilestoneService();
        happyHourService.start(this);
        networkSyncService.start();
        registerListener();
        commandHandler.onEnable();
        registerInventoryFramework();
    }

    @Override
    public void onDisable() {
        // Plugin shutdown logic
        if (hookManager != null) {
            hookManager.unregister();
        }
        if (happyHourService != null) {
            happyHourService.shutdown();
        }
        if (milestoneService != null) {
            milestoneService.clearAllBossBars();
        }
        if (paymentService != null) {
            if (!paymentService.getPollingPayments().isEmpty()) {
                StringBuilder summary = new StringBuilder();
                getLogger().warning("[SimpPay-Audit] Shutting down with " + paymentService.getPollingPayments().size()
                        + " active pending payment(s) still being polled:");
                paymentService.getPollingPayments().forEach((id, payment) -> {
                    String line = "paymentID=" + id
                            + ", player=" + payment.getPlayerUUID()
                            + ", type=" + payment.getPaymentType()
                            + ", amount=" + (payment.getDetail() != null ? payment.getDetail().getAmount() : 0)
                            + ", refID=" + (payment.getDetail() != null ? payment.getDetail().getRefID() : "null");
                    getLogger().warning("[SimpPay-Audit] Pending at shutdown: " + line);
                    summary.append("- ").append(line).append("\n");
                });
                if (discordWebhookService != null) {
                    discordWebhookService.sendAuditWarning(
                            "Server tắt khi còn " + paymentService.getPollingPayments().size() + " đơn đang chờ duyệt",
                            summary.toString()
                    );
                }
            }
            paymentService.getPollingTasks().values().forEach(task -> {
                if (task != null) {
                    task.cancel();
                }
            });
            paymentService.getPollingTasks().clear();
            paymentService.getPollingPayments().clear();
        }
        if (networkSyncService != null) {
            networkSyncService.shutdown();
        }
        if (discordWebhookService != null) {
            discordWebhookService.shutdown();
        }
        CacheDataService.shutdown();
        if (foliaLib != null) {
            foliaLib.getScheduler().cancelAllTasks();
        }
        if (PacketEvents.getAPI() != null) {
            PacketEvents.getAPI().terminate();
        }
        if (database != null) {
            database.close();
        }
        if (commandHandler != null) {
            commandHandler.onDisable();
        }
        OrderIDService.saveCurrent();
        instance = null;
    }

    private void registerListener() {
        Set<Class<? extends Listener>> listeners = Set.of(
                PaymentHandlingListener.class,
                BankPromptListener.class,
                SuccessHandlingListener.class,
                SuccessDatabaseHandlingListener.class,
                CacheUpdaterListener.class,
                MilestoneListener.class,
                NaplandauListener.class
        );

        for (Class<? extends Listener> listener : listeners) {
            try {
                listener.getConstructor(SPPlugin.class).newInstance(this);
            } catch (Exception e) {
                getLogger().warning("Failed to register listener: " + listener.getSimpleName());
                e.printStackTrace();
            }
        }
    }

    private void registerInventoryFramework() {
        viewFrame = ViewFrame.create(this)
                .with(
                        new org.simpmc.simppay.menu.bank.BankMenuView(),
                        new org.simpmc.simppay.menu.bank.BundleMenuView(),
                        new CardListView(),
                        new CardPriceView(),
                        new PaymentHistoryView(),
                        new ServerPaymentHistoryView()
                )
                .disableMetrics()
                .register();
    }

    private void registerMetrics() {
        Metrics metrics = new Metrics(this, 25693);
        // check competitors stuff
        File dotManFolder = new File(getDataFolder().getParent(), "DotMan");
        File hmtopupFolder = new File(getDataFolder().getParent(), "HMTopUp");
        metrics.addCustomChart(new Metrics.SimplePie("had_dotman", () -> String.valueOf(dotManFolder.exists())));
        metrics.addCustomChart(new Metrics.SimplePie("had_hmtopup", () -> String.valueOf(hmtopupFolder.exists())));
    }

}
