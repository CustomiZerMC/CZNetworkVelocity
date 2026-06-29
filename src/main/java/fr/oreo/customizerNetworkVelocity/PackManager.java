package fr.oreo.customizerNetworkVelocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.player.ResourcePackInfo;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PackManager {

    private final ProxyServer server;
    private final PackConfig config;
    private final Logger logger;

    // Players who have successfully applied the pack this session
    private final Set<UUID> applied  = ConcurrentHashMap.newKeySet();
    // Players whose download is in-flight (ACCEPTED but not SUCCESSFUL yet)
    private final Set<UUID> pending  = ConcurrentHashMap.newKeySet();
    // Players whose download failed — don't retry until next session
    private final Set<UUID> failed   = ConcurrentHashMap.newKeySet();

    // Auto-synced url+hash from the backend CustomiZer plugin (PACK_INFO message).
    // When set, these override config.yml so the proxy always serves the current pack.
    private volatile String runtimeUrl  = null;
    private volatile String runtimeHash = null;

    public PackManager(ProxyServer server, PackConfig config, Logger logger) {
        this.server = server;
        this.config = config;
        this.logger = logger;
    }

    private String effectiveUrl()  { return runtimeUrl  != null ? runtimeUrl  : config.url();  }
    private String effectiveHash() { return runtimeHash != null ? runtimeHash : config.hash(); }

    /**
     * Updates the pack URL+hash from the backend (auto-sync). If they changed, forgets the
     * "applied" state and re-offers the new pack to everyone currently online so a /zpack zip
     * on the backend updates players live — no manual config edit needed.
     */
    public void updatePackInfo(String url, String hash) {
        if (url == null || url.isBlank()) return;
        boolean changed = !url.equals(runtimeUrl) || (hash != null && !hash.equals(runtimeHash));
        runtimeUrl  = url;
        runtimeHash = (hash == null) ? "" : hash;
        logger.info("[Pack] Auto-synced pack from backend: " + url + " (hash " + runtimeHash + ")");
        if (changed) {
            applied.clear();
            pending.clear();
            failed.clear();
            for (Player p : server.getAllPlayers()) sendPackIfNeeded(p);
        }
    }

    /**
     * Sends the resource pack to the player.
     * No-op if the pack is already applied or pending for this player.
     */
    public void sendPackIfNeeded(Player player) {
        UUID uuid = player.getUniqueId();
        if (applied.contains(uuid) || pending.contains(uuid) || failed.contains(uuid)) return;

        // Floodgate (Bedrock via Geyser) players have UUIDs where the most significant bits are 0.
        // Bedrock clients cannot use Java resource packs — skip them entirely.
        if (uuid.getMostSignificantBits() == 0L) return;

        String url = effectiveUrl();
        if (url == null || url.isBlank()) return; // no pack known yet (backend hasn't synced)

        pending.add(uuid);

        ResourcePackInfo.Builder builder = server.createResourcePackBuilder(url)
                .setShouldForce(config.required())
                .setPrompt(Component.text(config.prompt()))
                .setId(UUID.randomUUID());

        // SHA-1 hash is required for client-side caching — without it the client re-downloads every time
        String hash = effectiveHash();
        if (hash != null && !hash.isBlank()) {
            builder.setHash(hexToBytes(hash));
        }

        player.sendResourcePackOffer(builder.build());
    }

    public void markApplied(UUID uuid) {
        pending.remove(uuid);
        applied.add(uuid);
    }

    public void markDeclined(UUID uuid) {
        pending.remove(uuid);
    }

    public void markFailed(UUID uuid) {
        pending.remove(uuid);
        applied.remove(uuid);
        failed.add(uuid);
    }

    public void cleanup(UUID uuid) {
        applied.remove(uuid);
        pending.remove(uuid);
        failed.remove(uuid);
    }

    public boolean hasApplied(UUID uuid) {
        return applied.contains(uuid);
    }

    // Converts a 40-char hex SHA-1 string to 20 bytes
    private static byte[] hexToBytes(String hex) {
        int len = hex.length();
        byte[] data = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            data[i / 2] = (byte) ((Character.digit(hex.charAt(i), 16) << 4)
                    + Character.digit(hex.charAt(i + 1), 16));
        }
        return data;
    }
}
