package fr.oreo.customizerNetworkVelocity;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteStreams;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.ServerConnection;

import java.util.ArrayList;
import java.util.List;

/**
 * Messages from backend CustomiZer servers on "customizer:network" (strings as DataOutput UTF):
 * <ul>
 *   <li>PACK_INFO | url | hash [| key | url | hash ...]: the current pack and its variants, see {@link PackSet}</li>
 *   <li>FORCE_APPLY: /zpack apply, offer the pack again to everyone</li>
 *   <li>BEDROCK_INFO | folder URL | SHA-256 of the export index: install the Bedrock export into Geyser</li>
 * </ul>
 * Messages from players are never trusted: only a backend connection may send them.
 */
public class PluginMessageHandler {

    private final PackManager packManager;
    private final BedrockSync bedrock;

    public PluginMessageHandler(PackManager packManager, BedrockSync bedrock) {
        this.packManager = packManager;
        this.bedrock = bedrock;
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CustomizerNetworkVelocity.CHANNEL)) return;
        // Never forward this channel, whichever side sent it: a client must not reach the backend with it.
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection connection)) return;
        String backend = connection.getServerInfo().getName();

        ByteArrayDataInput in = ByteStreams.newDataInput(event.getData());
        String action;
        try {
            action = in.readUTF();
        } catch (IllegalStateException e) {
            return;
        }
        switch (action) {
            case "PACK_INFO" -> {
                PackSet packs = readPacks(in);
                if (packs != null) packManager.updatePacks(backend, packs);
            }
            case "FORCE_APPLY" -> { if (packManager.accepts(backend)) packManager.forceApplyAll(); }
            case "BEDROCK_INFO" -> {
                if (bedrock == null || !packManager.accepts(backend)) return;
                try {
                    bedrock.offer(in.readUTF(), in.readUTF());
                } catch (IllegalStateException ignored) {}
            }
            default -> { }
        }
    }

    static PackSet readPacks(ByteArrayDataInput in) {
        List<PackSet.Entry> entries = new ArrayList<>();
        try {
            entries.add(new PackSet.Entry("full", in.readUTF(), in.readUTF()));
        } catch (IllegalStateException e) {
            return null;
        }
        while (entries.size() < 64) {
            try {
                entries.add(new PackSet.Entry(in.readUTF(), in.readUTF(), in.readUTF()));
            } catch (IllegalStateException end) {
                break;
            }
        }
        return new PackSet(List.copyOf(entries));
    }
}
