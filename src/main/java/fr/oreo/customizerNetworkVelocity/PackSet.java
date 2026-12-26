package fr.oreo.customizerNetworkVelocity;

import java.util.*;

/**
 * Every pack a backend offers: the main one plus optional client and version variants.
 * Keys are "full", "feather", "lunar", and "&lt;pack&gt;@&lt;min&gt;-&lt;max&gt;" for client protocols min..max.
 */
record PackSet(List<Entry> entries) {
    record Entry(String key, String url, String hash) {}

    static PackSet of(String url, String hash) { return new PackSet(List.of(new Entry("full", url, hash))); }

    Entry main() { return entries.get(0); }

    /** The pack for a client: its Feather/Lunar pack when it has one, then the first version variant that fits. */
    Entry choose(String client, int protocol) {
        String base = client != null && find(client) != null ? client : "full";
        for (Entry e : entries) {
            if (!e.key.startsWith(base + "@")) continue;
            String[] range = e.key.substring(base.length() + 1).split("-", 2);
            try {
                if (range.length == 2 && protocol >= Integer.parseInt(range[0]) && protocol <= Integer.parseInt(range[1])) return e;
            } catch (NumberFormatException ignored) {}
        }
        Entry chosen = find(base);
        return chosen != null ? chosen : main();
    }

    private Entry find(String key) {
        for (Entry e : entries) if (e.key.equals(key)) return e;
        return null;
    }

    boolean hasClientPacks() { return find("feather") != null || find("lunar") != null; }
}
