package fr.oreo.customizerNetworkVelocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import org.slf4j.Logger;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

public class CustomizerNetworkVelocity {

    /**
     * Plugin messaging channel.
     * Backend servers send "CHECK_PACK|<uuid>" and receive "PACK_STATUS|<uuid>|<true/false>".
     */
    public static final MinecraftChannelIdentifier CHANNEL =
            MinecraftChannelIdentifier.from("customizer:network");

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private PackManager packManager;

    @Inject
    public CustomizerNetworkVelocity(ProxyServer server, Logger logger,
                                     @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {
        PackConfig config = loadConfig();

        packManager = new PackManager(server, config, logger, dataDirectory.resolve("config.yml"));

        // Always register the channel + listeners, even with no URL configured: the
        // backend CustomiZer server auto-syncs the pack URL+hash over this channel
        // (PACK_INFO). If we bailed out here, that message would never be received and
        // auto-sync could never work. A blank URL is a safe no-op until the sync arrives.
        server.getEventManager().register(this, new PackListener(packManager, logger));
        server.getChannelRegistrar().register(CHANNEL);
        server.getEventManager().register(this, new PluginMessageHandler(packManager));

        if (config.url().isBlank()) {
            logger.info("CustomizerNetworkVelocity enabled | no fallback URL set — "
                    + "waiting for a backend (network.velocity: true) to auto-sync the pack.");
        } else {
            logger.info("CustomizerNetworkVelocity enabled | fallback URL: {}", config.url());
            logger.info("Required: {} | Hash set: {}", config.required(), !config.hash().isBlank());
        }
    }

    private PackConfig loadConfig() {
        try {
            if (!Files.exists(dataDirectory)) {
                Files.createDirectories(dataDirectory);
            }
            Path configPath = dataDirectory.resolve("config.yml");
            if (!Files.exists(configPath)) {
                try (InputStream in = getClass().getResourceAsStream("/config.yml")) {
                    if (in != null) Files.copy(in, configPath);
                }
            }
            YamlConfigurationLoader loader = YamlConfigurationLoader.builder()
                    .path(configPath).build();
            ConfigurationNode root = loader.load();

            String url     = root.node("pack", "url").getString("");
            String hash    = root.node("pack", "hash").getString("");
            boolean req    = root.node("pack", "required").getBoolean(false);
            String prompt  = root.node("pack", "prompt").getString("Please accept the resource pack!");

            // A blank url is valid: it means "no fallback, rely on backend auto-sync".
            return new PackConfig(url, hash, req, prompt);
        } catch (IOException e) {
            logger.error("Failed to load config.yml — continuing with defaults (auto-sync only)", e);
            return new PackConfig("", "", false, "Please accept the resource pack!");
        }
    }
}
