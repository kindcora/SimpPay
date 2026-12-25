package org.simpmc.simppay.handler.coins;

import org.black_ixx.playerpoints.PlayerPoints;
import org.black_ixx.playerpoints.PlayerPointsAPI;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.handler.CoinsHandler;

import java.util.UUID;

public class PlayerPointsHandler implements CoinsHandler {
    private PlayerPointsAPI ppApi;

    public PlayerPointsHandler() {
        PlayerPoints instance = PlayerPoints.getInstance();
        this.ppApi = instance != null ? instance.getAPI() : null;
    }

    private PlayerPointsAPI resolveApi() {
        if (ppApi == null) {
            PlayerPoints instance = PlayerPoints.getInstance();
            if (instance != null) {
                ppApi = instance.getAPI();
            }
        }
        return ppApi;
    }

    @Override
    public void take(UUID uuid, int amount) {
        PlayerPointsAPI api = resolveApi();
        if (api == null) {
            logSevere("PlayerPointsAPI is null when attempting take(player=" + uuid + ", amount=" + amount + ")");
            return;
        }
        if (!api.take(uuid, amount)) {
            logSevere("PlayerPoints.take returned false for player=" + uuid + ", amount=" + amount);
        }
    }

    @Override
    public int look(UUID uuid) {
        PlayerPointsAPI api = resolveApi();
        if (api == null) {
            return 0;
        }
        return api.look(uuid);
    }

    @Override
    public void give(UUID uuid, int amount) {
        PlayerPointsAPI api = resolveApi();
        if (api == null) {
            logSevere("PlayerPointsAPI is null when attempting give(player=" + uuid + ", amount=" + amount + ")!");
            return;
        }
        boolean success = api.give(uuid, amount);
        if (!success) {
            logSevere("PlayerPoints.give FAILED (returned false) for player=" + uuid + ", amount=" + amount + "!");
        }
    }

    @Override
    public void set(UUID uuid, int amount) {
        PlayerPointsAPI api = resolveApi();
        if (api == null) {
            logSevere("PlayerPointsAPI is null when attempting set(player=" + uuid + ", amount=" + amount + ")");
            return;
        }
        if (!api.set(uuid, amount)) {
            logSevere("PlayerPoints.set returned false for player=" + uuid + ", amount=" + amount);
        }
    }

    private static void logSevere(String message) {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null) {
            plugin.getLogger().severe("[SimpPay-Audit] " + message);
            if (plugin.getDiscordWebhookService() != null) {
                plugin.getDiscordWebhookService().sendAuditError("PlayerPoints thất bại", message);
            }
        } else {
            System.err.println("[SimpPay-Audit] " + message);
        }
    }
}
