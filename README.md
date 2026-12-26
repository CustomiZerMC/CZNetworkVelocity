# CustomiZerNetwork for Velocity

Velocity plugin for networks running [CustomiZer](https://oreostudios.fr/customizer.html) on their backend servers.
The proxy offers the CustomiZer resource pack once per session, so players never download it again when they switch servers,
and installs CustomiZer's Bedrock packs into Geyser-Velocity.

## Install

1. Put `customizernetworkvelocity-<version>.jar` in the proxy's `plugins/` folder and restart Velocity
   (Velocity 3.3 or newer on Java 21, or Velocity 4 on Java 25).
2. On every backend running CustomiZer, set in `plugins/CustomiZer/config.yml`:
   ```yaml
   resourcepack:
     network:
       velocity: true
   ```
   and make sure `resourcepack.url` (or the pack port) is reachable by players and by the proxy.
3. Run `/z reload` (or `/zpack zip`) on a backend. The proxy log shows `Synced N pack(s) from backend '<name>'`.

## What it does

- **Java pack, once:** the backend sends its pack URL and hash. The proxy offers it about a second after login and
  keeps it across server switches. After `/zpack zip` the new pack is offered to everyone online; `/zpack apply` offers it again.
- **The right pack per player:** Feather and Lunar players get CustomiZer's Feather or Lunar pack, and older clients
  (through ViaVersion) get the copy CustomiZer builds for their version, as on a single server.
- **Several backends:** the first backend that syncs is the source of the pack. If your backends build different packs,
  set `pack.source-server` to the backend (its name in `velocity.toml`) whose pack should be used.
- **Bedrock (Geyser-Velocity):** after each Bedrock export the backend tells the proxy where its packs and mappings are.
  The proxy downloads them, checks every file's SHA-256, and installs them into `plugins/Geyser-Velocity/packs` and
  `custom_mappings`, like CustomiZer does for Geyser-Spigot. Restart the proxy after new mappings; texture-only changes
  apply when Bedrock players reconnect. Native animated entities still need Geyser in the same server as CustomiZer.

## Configuration

See `config.yml` in the plugin folder: fallback `url`/`hash`, `source-server`, `offer-delay-ms`, `required`, `prompt`,
`bedrock.enabled` and `bedrock.geyser-folder`.

## Build

`mvn package` with JDK 25 (Velocity 4's annotation processor needs it). The jar targets Java 21.
