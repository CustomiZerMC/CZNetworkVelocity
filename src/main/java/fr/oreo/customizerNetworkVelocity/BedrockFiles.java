package fr.oreo.customizerNetworkVelocity;

import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.ZipFile;

/**
 * Installs CustomiZer's Bedrock packs and mappings into a Geyser data folder the way CustomiZer does
 * for a local Geyser-Spigot: only CustomiZer's own file names, tracked in {@value #INDEX}, every file
 * checked before anything is replaced, and a file someone edited by hand kept in {@value #REPLACED}.
 * Mirrors CustomiZer's ManagedBedrockFiles (customizer-api), so both write the same index format.
 */
final class BedrockFiles {
    private BedrockFiles() {}
    static final String INDEX = ".customizer-managed.properties";
    static final String REPLACED = ".customizer-replaced";

    static boolean mapping(String name) {
        return name.equals("customizer_blocks_combined.json") || name.matches("customizer_items_[a-z0-9_]+[.]json");
    }

    static boolean pack(String name) {
        return name.equals("mergedpacks.mcpack") || name.equals("customizer_entities.mcpack")
                || name.matches("customizer_bedrock_[a-z0-9_]+[.]mcpack");
    }

    static boolean managed(String name) { return pack(name) || mapping(name); }

    private static Path target(Path root, String name) throws IOException {
        if (!managed(name)) throw new IOException("Unexpected file name: " + name);
        Path dir = root.resolve(pack(name) ? "packs" : "custom_mappings");
        if (Files.isSymbolicLink(dir)) throw new IOException("Refusing linked directory " + dir);
        Files.createDirectories(dir);
        return dir.resolve(name);
    }

    /** Index of what this plugin installed last time, empty when nothing was. */
    static Properties installed(Path root) throws IOException {
        Properties p = new Properties();
        Path index = root.resolve(INDEX);
        if (Files.isRegularFile(index, LinkOption.NOFOLLOW_LINKS)) try (var in = Files.newInputStream(index)) { p.load(in); }
        return p;
    }

    /**
     * Replaces the installed set with the verified files in {@code stage}, rolling back on an I/O failure.
     * Returns the number of files that changed.
     */
    static int publish(Path stage, Path root, java.util.function.Consumer<String> notice) throws IOException {
        if (Files.isSymbolicLink(root)) throw new IOException("Refusing linked directory " + root);
        Files.createDirectories(root);
        Path index = root.resolve(INDEX);
        if (Files.isSymbolicLink(index)) throw new IOException("Refusing linked index " + index);
        Properties previous = installed(root), next = new Properties();
        Map<Path, Path> changes = new LinkedHashMap<>();
        try (var files = Files.list(stage)) {
            for (Path file : files.sorted().toList()) {
                String name = file.getFileName().toString();
                if (!managed(name)) continue;
                if (pack(name)) try (var zip = new ZipFile(file.toFile())) {
                    if (zip.getEntry("manifest.json") == null) throw new IOException("Missing manifest in " + name);
                }
                String sha = digest(file);
                next.setProperty(name, sha);
                Path dest = target(root, name);
                if (sha.equals(previous.getProperty(name)) && Files.isRegularFile(dest, LinkOption.NOFOLLOW_LINKS)
                        && sha.equals(digest(dest))) continue;
                changes.put(dest, file);
            }
        }
        if (next.stringPropertyNames().stream().noneMatch(BedrockFiles::pack)) throw new IOException("No Bedrock packs received");
        for (String name : previous.stringPropertyNames()) if (!next.containsKey(name) && managed(name)) changes.put(target(root, name), null);
        for (String dir : List.of("packs", "custom_mappings")) {
            Path folder = root.resolve(dir);
            if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) continue;
            try (var listed = Files.list(folder)) {
                for (Path old : listed.toList()) {
                    String name = old.getFileName().toString();
                    boolean ours = dir.equals("packs") ? pack(name) : mapping(name);
                    if (ours && !next.containsKey(name)) changes.putIfAbsent(old, null);
                }
            }
        }
        List<Path> foreign = new ArrayList<>();
        for (Path dest : changes.keySet()) {
            if (!Files.exists(dest, LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isRegularFile(dest, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Keeping existing non-file " + dest);
            if (!digest(dest).equals(previous.getProperty(dest.getFileName().toString()))) foreign.add(dest);
        }
        if (!foreign.isEmpty()) {
            Path kept = root.resolve(REPLACED);
            if (Files.isSymbolicLink(kept)) throw new IOException("Refusing linked directory " + kept);
            Files.createDirectories(kept);
            for (Path dest : foreign) {
                Path copy = kept.resolve(dest.getFileName());
                Files.copy(dest, copy, StandardCopyOption.REPLACE_EXISTING);
                notice.accept((changes.get(dest) == null ? "Retired " : "Replaced ") + dest + ", which CustomiZer did not write; the old file is kept in " + copy);
            }
        }
        if (changes.isEmpty() && Files.exists(index)) return 0;
        int changed = changes.size();
        Path work = Files.createTempDirectory(root, ".cz-update-");
        Map<Path, Path> backups = new LinkedHashMap<>();
        boolean keepBackup = false;
        try {
            Path manifest = work.resolve("next");
            try (var out = Files.newOutputStream(manifest)) { next.store(out, "CustomiZer generated files"); }
            changes.put(index, manifest);
            for (var entry : changes.entrySet()) {
                Path dest = entry.getKey(), source = entry.getValue(), incoming = work.resolve("incoming");
                if (source != null) Files.copy(source, incoming, StandardCopyOption.REPLACE_EXISTING);
                Path backup = null;
                if (Files.exists(dest, LinkOption.NOFOLLOW_LINKS)) {
                    backup = work.resolve("old-" + backups.size());
                    Files.move(dest, backup);
                }
                backups.put(dest, backup);
                if (source != null) Files.move(incoming, dest);
            }
            return changed;
        } catch (IOException | RuntimeException failure) {
            for (var entry : backups.entrySet()) {
                try {
                    if (entry.getValue() == null) Files.deleteIfExists(entry.getKey());
                    else Files.move(entry.getValue(), entry.getKey(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException rollback) {
                    keepBackup = true;
                    failure.addSuppressed(rollback);
                }
            }
            throw failure;
        } finally {
            if (!keepBackup) {
                try (var files = Files.list(work)) { for (Path file : files.toList()) Files.deleteIfExists(file); }
                Files.delete(work);
            }
        }
    }

    static String digest(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) { return digest(in); }
    }

    static String digest(java.io.InputStream in) throws IOException {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            try (var digesting = new DigestInputStream(in, hash)) { digesting.transferTo(java.io.OutputStream.nullOutputStream()); }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
