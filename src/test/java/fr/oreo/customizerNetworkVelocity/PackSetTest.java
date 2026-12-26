package fr.oreo.customizerNetworkVelocity;

import com.google.common.io.ByteStreams;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PackSetTest {
    static final String FULL = "a".repeat(40), LEGACY = "b".repeat(40), TEXT = "c".repeat(40),
            FEATHER = "d".repeat(40), FEATHER_LEGACY = "e".repeat(40);

    static byte[] packInfo(String... fields) {
        var out = ByteStreams.newDataOutput();
        out.writeUTF("PACK_INFO");
        for (String f : fields) out.writeUTF(f);
        return out.toByteArray();
    }

    static PackSet read(byte[] message) {
        var in = ByteStreams.newDataInput(message);
        assertEquals("PACK_INFO", in.readUTF());
        return PluginMessageHandler.readPacks(in);
    }

    @Test void oldBackendsSendOnlyTheMainPack() {
        PackSet packs = read(packInfo("http://h/" + FULL + ".zip", FULL));
        assertEquals(List.of(new PackSet.Entry("full", "http://h/" + FULL + ".zip", FULL)), packs.entries());
        assertEquals(FULL, packs.choose("feather", 700).hash());
    }

    @Test void choosesTheClientPackThenTheFirstFittingVersion() {
        PackSet packs = read(packInfo("u/full", FULL,
                "full@776-776", "u/text", TEXT,
                "full@1-774", "u/legacy", LEGACY,
                "feather", "u/feather", FEATHER,
                "feather@1-774", "u/feather-legacy", FEATHER_LEGACY));
        assertEquals(FULL, packs.choose(null, 777).hash());
        assertEquals(TEXT, packs.choose(null, 776).hash());
        assertEquals(LEGACY, packs.choose(null, 770).hash());
        assertEquals(FULL, packs.choose(null, -1).hash(), "unknown protocol keeps the full pack");
        assertEquals(FEATHER, packs.choose("feather", 777).hash());
        assertEquals(FEATHER_LEGACY, packs.choose("feather", 770).hash());
        assertEquals(TEXT, packs.choose("lunar", 776).hash(), "no Lunar pack: Lunar players get the normal one");
        assertTrue(packs.hasClientPacks());
    }

    @Test void aTruncatedVariantIsDroppedNotMisread() {
        PackSet packs = read(packInfo("u/full", FULL, "feather", "u/feather"));
        assertEquals(1, packs.entries().size());
    }

    @Test void cacheReadsBackEveryPack() throws Exception {
        var file = java.nio.file.Files.createTempFile("packs", ".cache");
        java.nio.file.Files.writeString(file, "full\tu/full\t" + FULL + "\nfull@769-770\tu/old\t" + LEGACY + "\nbroken line\n");
        PackSet packs = PackManager.readCache(file);
        assertEquals(2, packs.entries().size());
        assertEquals(LEGACY, packs.choose(null, 770).hash());
        java.nio.file.Files.writeString(file, "feather\tu/f\t" + FEATHER + "\n");
        assertNull(PackManager.readCache(file), "a cache must start with the main pack");
    }

    @Test void emptyMessageIsIgnored() {
        var out = ByteStreams.newDataOutput();
        out.writeUTF("PACK_INFO");
        var in = ByteStreams.newDataInput(out.toByteArray());
        in.readUTF();
        assertNull(PluginMessageHandler.readPacks(in));
    }
}
