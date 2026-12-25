package org.simpmc.simppay.handler;

import lombok.Getter;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BankingConfig;
import org.simpmc.simppay.config.types.CardConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.handler.data.BankAPI;
import org.simpmc.simppay.handler.data.CardAPI;
import org.simpmc.simppay.handler.data.CoinsAPI;

import java.lang.reflect.InvocationTargetException;

@Getter
public class HandlerRegistry {

    private volatile PaymentHandler cardHandler;
    private volatile PaymentHandler bankHandler;
    private volatile CoinsHandler coinHandler;

    private volatile CardAPI activeCardApi;
    private volatile BankAPI activeBankApi;
    private volatile CoinsAPI activeCoinsApi;

    public HandlerRegistry() {
        try {
            init();
        } catch (NoSuchMethodException | InvocationTargetException | InstantiationException |
                 IllegalAccessException e) {
            throw new RuntimeException(e);
        }
    }

    public HandlerRegistry(PaymentHandler cardHandler, PaymentHandler bankHandler, CoinsHandler coinHandler) {
        this.cardHandler = cardHandler;
        this.bankHandler = bankHandler;
        this.coinHandler = coinHandler;
    }

    private synchronized void init() throws NoSuchMethodException, InvocationTargetException, InstantiationException, IllegalAccessException {
        CardConfig cardConfig = ConfigManager.getInstance().getConfig(CardConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);

        this.activeCardApi = cardConfig.cardApi;
        this.activeBankApi = bankingConfig.bankApi;
        this.activeCoinsApi = coinsConfig.pointsProvider;

        this.cardHandler = (PaymentHandler) this.activeCardApi.handlerClass.getDeclaredConstructor().newInstance();
        this.bankHandler = (PaymentHandler) this.activeBankApi.handlerClass.getDeclaredConstructor().newInstance();
        this.coinHandler = (CoinsHandler) this.activeCoinsApi.handlerClass.getDeclaredConstructor().newInstance();
    }

    /**
     * Reloads handlers whose configured provider enum changed.
     * Refuses to swap a payment handler while active polling sessions exist so live orders are never orphaned.
     *
     * @return {@code true} if all configured providers are active; {@code false} if a provider swap was deferred due to active sessions.
     */
    public synchronized boolean reload(boolean hasActivePolling) {
        CardConfig cardConfig = ConfigManager.getInstance().getConfig(CardConfig.class);
        BankingConfig bankingConfig = ConfigManager.getInstance().getConfig(BankingConfig.class);
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);

        boolean bankChanged = bankingConfig != null && bankingConfig.bankApi != null && bankingConfig.bankApi != activeBankApi;
        boolean cardChanged = cardConfig != null && cardConfig.cardApi != null && cardConfig.cardApi != activeCardApi;
        boolean coinChanged = coinsConfig != null && coinsConfig.pointsProvider != null && coinsConfig.pointsProvider != activeCoinsApi;

        boolean deferred = false;
        try {
            if (bankChanged) {
                if (hasActivePolling) {
                    deferred = true;
                } else {
                    this.bankHandler = (PaymentHandler) bankingConfig.bankApi.handlerClass.getDeclaredConstructor().newInstance();
                    this.activeBankApi = bankingConfig.bankApi;
                }
            }
            if (cardChanged) {
                if (hasActivePolling) {
                    deferred = true;
                } else {
                    this.cardHandler = (PaymentHandler) cardConfig.cardApi.handlerClass.getDeclaredConstructor().newInstance();
                    this.activeCardApi = cardConfig.cardApi;
                }
            }
            if (coinChanged) {
                this.coinHandler = (CoinsHandler) coinsConfig.pointsProvider.handlerClass.getDeclaredConstructor().newInstance();
                this.activeCoinsApi = coinsConfig.pointsProvider;
            }
        } catch (NoSuchMethodException | InvocationTargetException | InstantiationException | IllegalAccessException e) {
            throw new RuntimeException("Failed to reload payment handlers", e);
        }
        return !deferred;
    }

}
