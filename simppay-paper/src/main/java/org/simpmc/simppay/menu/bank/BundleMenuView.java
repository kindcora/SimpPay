package org.simpmc.simppay.menu.bank;

import me.devnatan.inventoryframework.View;
import me.devnatan.inventoryframework.ViewConfigBuilder;
import me.devnatan.inventoryframework.component.Pagination;
import me.devnatan.inventoryframework.context.OpenContext;
import me.devnatan.inventoryframework.context.RenderContext;
import me.devnatan.inventoryframework.state.State;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.simpmc.simppay.SPPlugin;
import org.simpmc.simppay.commands.root.BankingCommand;
import org.simpmc.simppay.config.ConfigManager;
import org.simpmc.simppay.config.types.BundlesConfig;
import org.simpmc.simppay.config.types.CoinsConfig;
import org.simpmc.simppay.config.types.data.menu.DisplayItem;
import org.simpmc.simppay.service.BundleService;
import org.simpmc.simppay.util.MessageUtil;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Classic Chest Inventory GUI displaying direct-purchase VietQR Bundles/Packages.
 */
public class BundleMenuView extends View {
    private final State<Pagination> paginationState = buildLazyPaginationState(context -> {
        SPPlugin plugin = SPPlugin.getInstance();
        if (plugin != null && plugin.getBundleService() != null) {
            return new ArrayList<>(plugin.getBundleService().getEnabledBundles().entrySet());
        }
        return List.<Map.Entry<String, BundlesConfig.BundleEntry>>of();
    }).elementFactory((ctx, builder, index, entry) -> {
        Player player = ctx.getPlayer();
        String bundleId = entry.getKey();
        BundlesConfig.BundleEntry bundle = entry.getValue();
        SPPlugin plugin = SPPlugin.getInstance();
        CoinsConfig coinsConfig = ConfigManager.getInstance().getConfig(CoinsConfig.class);

        long baseCoins = (bundle.isGiveBaseCoins() && coinsConfig != null)
                ? coinsConfig.calculateBankCoins(bundle.getPriceVnd())
                : 0L;
        long totalCoins = baseCoins + Math.max(0L, bundle.getBonusCoins());

        List<String> lores = new ArrayList<>();
        lores.add("<gray>Giá gói: <green><bold>" + String.format("%,dđ", bundle.getPriceVnd()));
        if (totalCoins > 0L) {
            lores.add("<gray>Xu đi kèm: <yellow><bold>+" + String.format("%,d xu", totalCoins));
        }
        if (bundle.getDescription() != null && !bundle.getDescription().isEmpty()) {
            lores.add("");
            lores.addAll(bundle.getDescription());
        }
        if (bundle.getMaxPurchasesPerPlayer() > 0 && plugin != null && plugin.getBundleService() != null) {
            long used = plugin.getBundleService().getCachedPlayerPurchaseCount(
                    player.getUniqueId(), bundleId, bundle.getCooldownDays(), System.currentTimeMillis());
            long rem = Math.max(0L, bundle.getMaxPurchasesPerPlayer() - used);
            lores.add("");
            if (rem > 0) {
                lores.add("<gray>Lượt mua còn lại: <aqua>" + rem + "/" + bundle.getMaxPurchasesPerPlayer());
            } else {
                lores.add("<red>Bạn đã hết lượt mua gói này!");
            }
        }
        lores.add("");
        lores.add("<dark_green>➜ <green>Click để thanh toán VietQR ngay!");

        Material mat = bundle.getMaterial() != null ? bundle.getMaterial() : Material.CHEST;
        ItemStack stack = DisplayItem.builder()
                .material(mat)
                .amount(1)
                .name(bundle.getDisplayName() != null ? bundle.getDisplayName() : "<gold><bold>" + bundleId)
                .lores(lores)
                .build()
                .getItemStack(player);

        builder.withItem(stack).onClick(click -> {
            click.closeForPlayer();
            BankingCommand.initiateBundlePurchase(click.getPlayer(), bundleId);
        });
    }).build();

    @Override
    public void onInit(ViewConfigBuilder config) {
        config.cancelInteractions();
        config.layout(
                "#########",
                "#OOOOOOO#",
                "#OOOOOOO#",
                "###P#B#N#"
        );
    }

    @Override
    public void onOpen(@NotNull OpenContext open) {
        BundlesConfig cfg = ConfigManager.getInstance().getConfig(BundlesConfig.class);
        String title = (cfg != null && cfg.menuTitle != null && !cfg.menuTitle.isBlank())
                ? cfg.menuTitle
                : "<gradient:#F59E0B:#EF4444><bold>SimpPay</bold> <white>Gói Nạp Đặc Biệt";
        paginationState.get(open);
        open.modifyConfig().title(MessageUtil.getComponentParsed(title, open.getPlayer()));
    }

    @Override
    public void onFirstRender(@NotNull RenderContext render) {
        Player player = render.getPlayer();
        ItemStack filler = DisplayItem.builder()
                .material(Material.GRAY_STAINED_GLASS_PANE)
                .amount(1)
                .name(" ")
                .build()
                .getItemStack(player);
        render.layoutSlot('#', filler);

        ItemStack prev = DisplayItem.builder()
                .material(Material.ARROW)
                .amount(1)
                .name("<yellow>← Trang trước")
                .build()
                .getItemStack(player);
        render.layoutSlot('P', prev)
                .updateOnStateChange(paginationState)
                .onClick(ctx -> paginationState.get(ctx).back());

        ItemStack back = DisplayItem.builder()
                .material(Material.BARRIER)
                .amount(1)
                .name("<red>Quay lại Nạp Xu")
                .build()
                .getItemStack(player);
        render.layoutSlot('B', back).onClick(click -> {
            click.closeForPlayer();
            SPPlugin.getInstance().getViewFrame().open(BankMenuView.class, click.getPlayer());
        });

        ItemStack next = DisplayItem.builder()
                .material(Material.ARROW)
                .amount(1)
                .name("<yellow>Trang sau →")
                .build()
                .getItemStack(player);
        render.layoutSlot('N', next)
                .updateOnStateChange(paginationState)
                .onClick(ctx -> paginationState.get(ctx).advance());
    }
}
