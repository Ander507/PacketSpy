package org.ander507.packetspy.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import org.ander507.packetspy.client.compat.Compat;

/** Where NeoForge starts the mod. Client only: on a server the jar does nothing. */
@Mod(value = PacketspyClient.MOD_ID, dist = Dist.CLIENT)
public final class PacketspyNeoForge {
    public PacketspyNeoForge(IEventBus modBus) {
        PacketspyClient.init();
        modBus.addListener(Compat::registerKeys);
    }
}
