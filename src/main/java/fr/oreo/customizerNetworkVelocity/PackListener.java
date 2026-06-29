package fr.oreo.customizerNetworkVelocity;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import org.slf4j.Logger;

import java.util.UUID;

public class PackListener {

    private final PackManager packManager;
    private final Logger logger;

    public PackListener(PackManager packManager, Logger logger) {
        this.packManager = packManager;
        this.logger = logger;
    }

    /**
     * Send the pack when the player first connects to the proxy.
     * This fires once per session — before they reach any backend server.
     */
    @Subscribe
    public void onPostLogin(PostLoginEvent event) {
        packManager.sendPackIfNeeded(event.getPlayer());
    }

    /**
     * When a player switches servers, re-send only if somehow they don't have it yet.
     * In normal flow this is a no-op because the pack is already applied from onPostLogin.
     */
    @Subscribe
    public void onServerSwitch(ServerPostConnectEvent event) {
        packManager.sendPackIfNeeded(event.getPlayer());
    }

    /**
     * Track the result of the resource pack offer.
     */
    @Subscribe
    public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        String name = event.getPlayer().getUsername();

        switch (event.getStatus()) {
            case SUCCESSFUL:
                packManager.markApplied(uuid);
                logger.info("[Pack] {} applied the resource pack.", name);
                break;
            case DECLINED:
                packManager.markDeclined(uuid);
                logger.info("[Pack] {} declined the resource pack.", name);
                break;
            case FAILED_DOWNLOAD:
                packManager.markFailed(uuid);
                logger.warn("[Pack] {} failed to download the resource pack.", name);
                break;
            default:
                // ACCEPTED = download started, no action needed yet
                break;
        }
    }

    /**
     * Clean up when the player disconnects so the next session starts fresh.
     */
    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        packManager.cleanup(event.getPlayer().getUniqueId());
    }
}
