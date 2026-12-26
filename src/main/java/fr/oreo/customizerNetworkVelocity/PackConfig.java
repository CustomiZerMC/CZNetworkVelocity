package fr.oreo.customizerNetworkVelocity;

/**
 * @param sourceServer backend whose pack the proxy serves; blank means the first backend that syncs
 * @param offerDelayMs wait after login so Feather and Lunar can announce themselves before the offer
 * @param geyserFolder Geyser-Velocity's data folder, relative to the proxy's plugins folder
 */
public record PackConfig(String url, String hash, boolean required, String prompt, String sourceServer,
                         long offerDelayMs, boolean bedrockSync, String geyserFolder) {}
