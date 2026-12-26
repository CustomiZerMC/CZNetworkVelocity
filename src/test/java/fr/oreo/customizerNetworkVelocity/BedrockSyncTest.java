package fr.oreo.customizerNetworkVelocity;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.slf4j.helpers.NOPLogger;

import java.io.*;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

import static org.junit.jupiter.api.Assertions.*;

class BedrockSyncTest {
    Path export, geyser;
    HttpServer http;
    URI base;

    @BeforeEach void serve() throws IOException {
        export = Files.createTempDirectory("cz-export");
        geyser = Files.createTempDirectory("cz-geyser");
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/bedrock/", exchange -> {
            Path file = export.resolve(exchange.getRequestURI().getPath().substring("/bedrock/".length()));
            byte[] body = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
            exchange.sendResponseHeaders(body == null ? 404 : 200, body == null ? -1 : body.length);
            if (body != null) try (var out = exchange.getResponseBody()) { out.write(body); }
            exchange.close();
        });
        http.start();
        base = URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/bedrock/");
    }

    @AfterEach void stop() { http.stop(0); }

    static byte[] mcpack(String marker) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(("{\"m\":\"" + marker + "\"}").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }

    /** Writes files into the export and its index, like CustomiZer; returns the index's SHA-256. */
    String publish(Map<String, byte[]> files) throws IOException {
        try (var old = Files.list(export)) { for (Path p : old.toList()) Files.delete(p); }
        Properties index = new Properties();
        for (var e : files.entrySet()) {
            Files.write(export.resolve(e.getKey()), e.getValue());
            index.setProperty(e.getKey(), BedrockFiles.digest(export.resolve(e.getKey())));
        }
        try (var out = Files.newOutputStream(export.resolve(BedrockFiles.INDEX))) { index.store(out, null); }
        return BedrockFiles.digest(export.resolve(BedrockFiles.INDEX));
    }

    BedrockSync sync() { return new BedrockSync(geyser, NOPLogger.NOP_LOGGER, HttpClient.newHttpClient()); }

    @Test void installsPacksAndMappingsLikeGeyserSpigotAndRetiresOldOnes() throws Exception {
        String first = publish(Map.of("customizer_bedrock_shop.mcpack", mcpack("1"),
                "customizer_items_shop.json", "{\"a\":1}".getBytes(), "customizer_blocks_combined.json", "{}".getBytes()));
        assertEquals(3, sync().install(base, first));
        assertTrue(Files.exists(geyser.resolve("packs/customizer_bedrock_shop.mcpack")));
        assertTrue(Files.exists(geyser.resolve("custom_mappings/customizer_items_shop.json")));
        assertTrue(Files.exists(geyser.resolve("custom_mappings/customizer_blocks_combined.json")));
        assertEquals(0, sync().install(base, first), "nothing changed, nothing rewritten");

        String second = publish(Map.of("customizer_bedrock_shop.mcpack", mcpack("2"), "customizer_blocks_combined.json", "{}".getBytes()));
        assertEquals(2, sync().install(base, second));
        assertFalse(Files.exists(geyser.resolve("custom_mappings/customizer_items_shop.json")), "a mapping the export dropped is removed");
        assertArrayEquals(mcpack("2"), Files.readAllBytes(geyser.resolve("packs/customizer_bedrock_shop.mcpack")));
    }

    @Test void keepsAHandEditedFileAside() throws Exception {
        String first = publish(Map.of("customizer_bedrock_shop.mcpack", mcpack("1")));
        sync().install(base, first);
        Files.write(geyser.resolve("packs/customizer_bedrock_shop.mcpack"), mcpack("edited"));
        sync().install(base, publish(Map.of("customizer_bedrock_shop.mcpack", mcpack("2"))));
        assertArrayEquals(mcpack("edited"), Files.readAllBytes(geyser.resolve(".customizer-replaced/customizer_bedrock_shop.mcpack")));
        assertArrayEquals(mcpack("2"), Files.readAllBytes(geyser.resolve("packs/customizer_bedrock_shop.mcpack")));
    }

    @Test void refusesATamperedFileOrIndexAndInstallsNothing() throws Exception {
        String hash = publish(Map.of("customizer_bedrock_shop.mcpack", mcpack("1")));
        Files.write(export.resolve("customizer_bedrock_shop.mcpack"), mcpack("evil"));
        assertThrows(IOException.class, () -> sync().install(base, hash));
        assertFalse(Files.exists(geyser.resolve("packs")));
        assertThrows(IOException.class, () -> sync().install(base, "0".repeat(64)), "index must match the hash the backend sent");
    }

    @Test void ignoresNamesThatAreNotCustomiZerFiles() throws Exception {
        String hash = publish(Map.of("customizer_bedrock_shop.mcpack", mcpack("1"), "../../evil.mcpack", new byte[]{1}));
        sync().install(base, hash);
        assertTrue(Files.exists(geyser.resolve("packs/customizer_bedrock_shop.mcpack")));
        try (var all = Files.walk(geyser.getParent(), 1)) { assertTrue(all.noneMatch(p -> p.getFileName().toString().equals("evil.mcpack"))); }
    }
}
