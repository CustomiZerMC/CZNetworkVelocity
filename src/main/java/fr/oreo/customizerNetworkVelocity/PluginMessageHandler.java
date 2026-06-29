package fr.oreo.customizerNetworkVelocity;

import com.google.common.io.ByteArrayDataInput;
import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;

import java.util.UUID;

/**
 * Handles plugin messages from backend CustomiZer servers on the "customizer:network" channel.
 *
 * Protocol (all strings as DataOutput UTF):
 *   Backend → Proxy :  "CHECK_PACK" | "<playerUUID>"
 *   Proxy   → Backend:  "PACK_STATUS" | "<playerUUID>" | <boolean hasPack>
 *
 * In your backend CustomiZer plugin, before sending a pack, send CHECK_PACK and wait for
 * PACK_STATUS. If hasPack == true, skip sending — the player already has it from the proxy.
 */
public class PluginMessageHandler {

    private final PackManager packManager;

    public PluginMessageHandler(PackManager packManager) {
        this.packManager = packManager;
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CustomizerNetworkVelocity.CHANNEL)) return;
        // Only handle messages coming FROM a backend server
        if (!(event.getSource() instanceof ServerConnection connection)) return;

        // Mark as handled so it doesn't get forwarded to the client
        event.setResult(PluginMessageEvent.ForwardResult.handled());

        ByteArrayDataInput in = ByteStreams.newDataInput(event.getData());
        String action;
        try {
            action = in.readUTF();
        } catch (IllegalStateException e) {
            return;
        }

        // Backend auto-sync: "PACK_INFO" | <url> | <hash>  → use this pack from now on.
        if ("PACK_INFO".equals(action)) {
            try {
                String url = in.readUTF();
                String hash = in.readUTF();
                packManager.updatePackInfo(url, hash);
            } catch (IllegalStateException ignored) {}
            return;
        }

        // Backend /zpack apply: force re-offer to all currently online players.
        if ("FORCE_APPLY".equals(action)) {
            packManager.forceApplyAll();
            return;
        }

        if (!"CHECK_PACK".equals(action)) return;

        UUID playerUuid;
        try {
            playerUuid = UUID.fromString(in.readUTF());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return;
        }

        boolean hasPack = packManager.hasApplied(playerUuid);

        ByteArrayDataOutput out = ByteStreams.newDataOutput();
        out.writeUTF("PACK_STATUS");
        out.writeUTF(playerUuid.toString());
        out.writeBoolean(hasPack);

        connection.sendPluginMessage(CustomizerNetworkVelocity.CHANNEL, out.toByteArray());
    }
}
