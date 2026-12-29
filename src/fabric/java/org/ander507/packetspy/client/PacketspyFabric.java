package org.ander507.packetspy.client;

import net.fabricmc.api.ClientModInitializer;

/** Where Fabric starts the mod. */
public final class PacketspyFabric implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        PacketspyClient.init();
    }
}
