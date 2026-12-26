package fr.oreo.customizerNetworkVelocity;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.PlayerChannelRegisterEvent;
import com.velocitypowered.api.event.player.PlayerClientBrandEvent;
import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.UUID;

public class PackListener {

    private final PackManager packManager;
    private final Logger logger;

    public PackListener(PackManager packManager, Logger logger) {
        this.packManager = packManager;
        this.logger = logger;
    }

    /** The pack is offered once per session, shortly after login. */
    @Subscribe
    public void onPostLogin(PostLoginEvent event) {
        packManager.offerAfterLogin(event.getPlayer());
    }

    /** Normally a no-op: switching servers keeps the pack the player already has. */
    @Subscribe
    public void onServerSwitch(ServerPostConnectEvent event) {
        packManager.sendPackIfNeeded(event.getPlayer());
    }

    /** Feather registers feather:client, Lunar the Apollo channels, as CustomiZer detects them on the backend. */
    @Subscribe
    public void onChannels(PlayerChannelRegisterEvent event) {
        for (var channel : event.getChannels()) {
            String id = channel.getId().toLowerCase(Locale.ROOT);
            if (id.equals("feather:client")) packManager.clientDetected(event.getPlayer(), "feather");
            else if (id.startsWith("lunar:") || id.startsWith("lunarclient:")) packManager.clientDetected(event.getPlayer(), "lunar");
        }
    }

    @Subscribe
    public void onBrand(PlayerClientBrandEvent event) {
        String brand = event.getBrand() == null ? "" : event.getBrand().toLowerCase(Locale.ROOT);
        if (brand.contains("feather")) packManager.clientDetected(event.getPlayer(), "feather");
        else if (brand.contains("lunar")) packManager.clientDetected(event.getPlayer(), "lunar");
    }

    @Subscribe
    public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        String name = event.getPlayer().getUsername();
        switch (event.getStatus()) {
            case SUCCESSFUL -> {
                packManager.markApplied(uuid);
                logger.info("[Pack] {} loaded the resource pack.", name);
            }
            case DECLINED -> {
                packManager.markDeclined(uuid);
                logger.info("[Pack] {} declined the resource pack.", name);
            }
            case FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD -> {
                packManager.markFailed(uuid);
                logger.warn("[Pack] {} could not load the resource pack ({}).", name, event.getStatus());
            }
            default -> { }
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        packManager.cleanup(event.getPlayer().getUniqueId());
    }
}
