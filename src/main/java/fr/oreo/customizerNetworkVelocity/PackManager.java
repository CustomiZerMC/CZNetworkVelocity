package fr.oreo.customizerNetworkVelocity;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.player.ResourcePackInfo;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Sends each player the right CustomiZer pack once per session, from the proxy. */
public class PackManager {

    private final ProxyServer server;
    /** The plugin instance: Velocity's scheduler only accepts tasks owned by a plugin. */
    private final Object plugin;
    private final PackConfig config;
    private final Logger logger;
    private final Path configPath;

    /** Hash of the pack each player loaded, or is downloading. */
    private final Map<UUID, String> offered = new ConcurrentHashMap<>();
    private final Set<UUID> applied = ConcurrentHashMap.newKeySet();
    /** Players whose download failed: not retried this session unless the pack changes. */
    private final Set<UUID> failed = ConcurrentHashMap.newKeySet();
    /** "feather" or "lunar" for players whose client announced itself. */
    private final Map<UUID, String> clients = new ConcurrentHashMap<>();
    private final Set<String> warnedServers = ConcurrentHashMap.newKeySet();

    private volatile PackSet packs;
    /** Backend the current packs came from; later syncs from other backends are ignored. */
    private volatile String source;

    public PackManager(Object plugin, ProxyServer server, PackConfig config, Logger logger, Path configPath) {
        this.plugin = plugin;
        this.server = server;
        this.config = config;
        this.logger = logger;
        this.configPath = configPath;
        PackSet cached = configPath == null ? null : readCache(configPath.resolveSibling(CACHE));
        this.packs = cached != null && cached.main().url().equals(config.url()) ? cached
                : config.url().isBlank() ? null : PackSet.of(config.url(), config.hash());
        this.source = config.sourceServer().isBlank() ? null : config.sourceServer();
    }

    /** Whether a message from this backend may change the packs. */
    public boolean accepts(String backend) {
        if (!config.sourceServer().isBlank()) return config.sourceServer().equalsIgnoreCase(backend);
        return source == null || source.equalsIgnoreCase(backend);
    }

    /** PACK_INFO from a backend. Changed packs are offered again to everyone online. */
    public synchronized void updatePacks(String backend, PackSet next) {
        if (next == null || next.main().url().isBlank()) return;
        if (!accepts(backend)) {
            if (warnedServers.add(backend.toLowerCase(Locale.ROOT)) && packs != null && !packs.equals(next))
                logger.warn("[Pack] Backend '{}' builds a different pack than '{}'. The proxy keeps serving the pack of '{}'."
                        + " Set pack.source-server in config.yml to choose which backend's pack is used.", backend, source, source);
            return;
        }
        source = backend;
        boolean changed = !next.equals(packs);
        packs = next;
        if (!changed) return;
        logger.info("[Pack] Synced {} pack(s) from backend '{}' (main hash {}).", next.entries().size(), backend, next.main().hash());
        persistConfig(next.main().url(), next.main().hash());
        writeCache(next);
        failed.clear();
        for (Player p : server.getAllPlayers()) sendPackIfNeeded(p);
    }

    /** Writes the main pack back to config.yml as the fallback for the next proxy start. */
    private void persistConfig(String url, String hash) {
        if (configPath == null) return;
        try {
            YamlConfigurationLoader loader = YamlConfigurationLoader.builder().path(configPath).nodeStyle(NodeStyle.BLOCK).build();
            ConfigurationNode root = loader.load();
            root.node("pack", "url").set(url);
            root.node("pack", "hash").set(hash);
            loader.save(root);
        } catch (IOException e) {
            logger.warn("[Pack] Could not save the pack URL to config.yml: {}", e.getMessage());
        }
    }

    /** Every synced pack, so the first players after a proxy restart get their version's pack in one download. */
    static final String CACHE = "packs.cache";

    private void writeCache(PackSet set) {
        if (configPath == null) return;
        StringBuilder text = new StringBuilder();
        for (PackSet.Entry e : set.entries()) text.append(e.key()).append('\t').append(e.url()).append('\t').append(e.hash()).append('\n');
        try {
            java.nio.file.Files.writeString(configPath.resolveSibling(CACHE), text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            logger.warn("[Pack] Could not save {}: {}", CACHE, e.getMessage());
        }
    }

    static PackSet readCache(Path file) {
        try {
            if (!java.nio.file.Files.isRegularFile(file)) return null;
            List<PackSet.Entry> entries = new ArrayList<>();
            for (String line : java.nio.file.Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String[] f = line.split("\t", -1);
                if (f.length == 3 && !f[1].isBlank()) entries.add(new PackSet.Entry(f[0], f[1], f[2]));
            }
            return entries.isEmpty() || !entries.get(0).key().equals("full") ? null : new PackSet(List.copyOf(entries));
        } catch (IOException e) {
            return null;
        }
    }

    /** After login, waits briefly so Feather and Lunar can announce themselves before the offer. */
    public void offerAfterLogin(Player player) {
        long delay = config.offerDelayMs();
        if (delay <= 0) { sendPackIfNeeded(player); return; }
        server.getScheduler().buildTask(plugin, () -> { if (player.isActive()) sendPackIfNeeded(player); })
                .delay(delay, TimeUnit.MILLISECONDS).schedule();
    }

    /** Remembers a Feather or Lunar client; offers its pack if it already got the normal one. */
    public void clientDetected(Player player, String client) {
        if (clients.put(player.getUniqueId(), client) == null && offered.containsKey(player.getUniqueId())) sendPackIfNeeded(player);
    }

    static boolean bedrock(UUID uuid) { return uuid.getMostSignificantBits() == 0L; }

    /** Offers the player's pack unless they already have exactly that one. */
    public void sendPackIfNeeded(Player player) {
        UUID uuid = player.getUniqueId();
        // Floodgate gives Bedrock players UUIDs whose top half is 0; Geyser serves them the Bedrock packs instead.
        if (bedrock(uuid)) return;
        PackSet current = packs;
        if (current == null) return;
        PackSet.Entry pack = current.choose(clients.get(uuid), player.getProtocolVersion().getProtocol());
        if (pack.hash().equalsIgnoreCase(offered.get(uuid)) || failed.contains(uuid)) return;
        String previous = offered.put(uuid, pack.hash());
        applied.remove(uuid);

        ResourcePackInfo.Builder builder = server.createResourcePackBuilder(pack.url())
                .setShouldForce(config.required())
                .setPrompt(Component.text(config.prompt()))
                // One id per pack content, so a client never stacks two copies of the same pack.
                .setId(UUID.nameUUIDFromBytes(("customizer:" + pack.hash()).getBytes(StandardCharsets.UTF_8)));
        if (pack.hash().matches("[0-9a-fA-F]{40}")) builder.setHash(HexFormat.of().parseHex(pack.hash()));
        logger.info("[Pack] Offering {} the {} pack ({}).", player.getUsername(), pack.key(), pack.hash());
        if (previous != null) player.clearResourcePacks();
        player.sendResourcePackOffer(builder.build());
    }

    public void markApplied(UUID uuid) { applied.add(uuid); }

    public void markDeclined(UUID uuid) { offered.remove(uuid); applied.remove(uuid); }

    public void markFailed(UUID uuid) {
        offered.remove(uuid);
        applied.remove(uuid);
        failed.add(uuid);
    }

    public void cleanup(UUID uuid) {
        offered.remove(uuid);
        applied.remove(uuid);
        failed.remove(uuid);
        clients.remove(uuid);
    }

    public boolean hasApplied(UUID uuid) { return applied.contains(uuid); }

    /** /zpack apply on the backend: offers the pack again to everyone online. */
    public void forceApplyAll() {
        if (packs == null) {
            logger.warn("[Pack] FORCE_APPLY received but no pack is known yet.");
            return;
        }
        offered.clear();
        applied.clear();
        failed.clear();
        int count = 0;
        for (Player p : server.getAllPlayers()) {
            if (bedrock(p.getUniqueId())) continue;
            p.clearResourcePacks();
            sendPackIfNeeded(p);
            count++;
        }
        logger.info("[Pack] Offered the pack again to {} player(s).", count);
    }

    PackSet packs() { return packs; }
}
