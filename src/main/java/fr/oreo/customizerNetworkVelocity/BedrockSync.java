package fr.oreo.customizerNetworkVelocity;

import org.slf4j.Logger;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

/**
 * Installs the Bedrock export of the backend into Geyser-Velocity (BEDROCK_INFO). The backend serves its
 * export at {@code <pack URL>/bedrock/} and sends the SHA-256 of the export's index: the index must match
 * that hash and every file must match the index, so a file changed on the way is never installed.
 */
final class BedrockSync {
    private static final long MAX_TOTAL = 1024L * 1024 * 1024, MAX_INDEX = 512 * 1024;
    private final Path geyser;
    private final Logger logger;
    private final HttpClient http;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CZNetwork-bedrock-sync"); t.setDaemon(true); return t;
    });
    private volatile String installedIndex;
    private volatile String wanted;

    BedrockSync(Path geyser, Logger logger) {
        this(geyser, logger, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    BedrockSync(Path geyser, Logger logger, HttpClient http) {
        this.geyser = geyser;
        this.logger = logger;
        this.http = http;
    }

    /** Queues an install of the export at {@code base} whose index has the SHA-256 {@code indexHash}. */
    void offer(String base, String indexHash) {
        if (!indexHash.matches("[a-f0-9]{64}") || indexHash.equals(installedIndex) || indexHash.equals(wanted)) return;
        URI root;
        try {
            root = URI.create(base.endsWith("/") ? base : base + "/");
        } catch (IllegalArgumentException e) {
            logger.warn("[Bedrock] Ignoring an invalid export URL from the backend.");
            return;
        }
        if (!("http".equalsIgnoreCase(root.getScheme()) || "https".equalsIgnoreCase(root.getScheme()))
                || root.getHost() == null || root.getUserInfo() != null || root.getQuery() != null) {
            logger.warn("[Bedrock] Ignoring an export URL that is not a plain http(s) folder.");
            return;
        }
        wanted = indexHash;
        worker.execute(() -> {
            try {
                int changed = install(root, indexHash);
                installedIndex = indexHash;
                if (changed > 0) logger.info("[Bedrock] Installed {} changed Bedrock file(s) into {}. Restart the proxy so Geyser loads new"
                        + " mappings; texture-only changes apply when Bedrock players reconnect.", changed, geyser);
                else logger.info("[Bedrock] Geyser already has the current Bedrock packs and mappings.");
            } catch (Exception e) {
                logger.warn("[Bedrock] Could not install the Bedrock export from the backend: {}", e.getMessage());
            } finally {
                if (indexHash.equals(wanted)) wanted = null;
            }
        });
    }

    int install(URI root, String indexHash) throws IOException, InterruptedException {
        byte[] indexBytes = fetch(root.resolve(BedrockFiles.INDEX), MAX_INDEX);
        if (!indexHash.equals(BedrockFiles.digest(new ByteArrayInputStream(indexBytes))))
            throw new IOException("the export changed while it was being read; it will be installed after the next export");
        Properties index = new Properties();
        index.load(new InputStreamReader(new ByteArrayInputStream(indexBytes), StandardCharsets.ISO_8859_1));
        List<String> names = new ArrayList<>(new TreeSet<>(index.stringPropertyNames()));
        names.removeIf(name -> !BedrockFiles.managed(name));
        if (names.size() > 2048 || names.stream().noneMatch(BedrockFiles::pack)) throw new IOException("the export lists no Bedrock packs");
        for (String name : names) if (!index.getProperty(name).matches("[a-f0-9]{64}")) throw new IOException("invalid checksum for " + name);
        Files.createDirectories(geyser);
        Path stage = Files.createTempDirectory(geyser, ".cz-remote-");
        try {
            long remaining = MAX_TOTAL;
            for (String name : names) {
                String sha = index.getProperty(name);
                Path target = stage.resolve(name);
                Path installed = geyser.resolve(BedrockFiles.pack(name) ? "packs" : "custom_mappings").resolve(name);
                if (Files.isRegularFile(installed, LinkOption.NOFOLLOW_LINKS) && sha.equals(BedrockFiles.digest(installed))) {
                    Files.copy(installed, target);
                    continue;
                }
                remaining -= download(root.resolve(name), target, remaining);
                if (!sha.equals(BedrockFiles.digest(target))) throw new IOException("checksum mismatch for " + name);
            }
            return BedrockFiles.publish(stage, geyser, notice -> logger.warn("[Bedrock] {}", notice));
        } finally {
            try (var files = Files.list(stage)) { for (Path file : files.toList()) Files.deleteIfExists(file); }
            Files.deleteIfExists(stage);
        }
    }

    private byte[] fetch(URI uri, long limit) throws IOException, InterruptedException {
        var response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode() + " for " + uri.getPath());
            byte[] data = in.readNBytes((int) limit + 1);
            if (data.length > limit) throw new IOException("index too large");
            return data;
        }
    }

    private long download(URI uri, Path target, long remaining) throws IOException, InterruptedException {
        var response = http.send(HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(5)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(target)) {
            if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode() + " for " + uri.getPath());
            byte[] buffer = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > remaining) throw new IOException("the Bedrock export is larger than 1 GiB");
                out.write(buffer, 0, n);
            }
            return total;
        }
    }

    void shutdown() { worker.shutdownNow(); }
}
