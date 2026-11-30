package dev.vexsoft.core.paper.packets.service.v26_3;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

final class VexWorldEffectIsolationTest {

    @Test
    void filtersSharedWorldEffectsByRecipientAndPreservesOtherPacketsInBundles() {
        var adapter = new VexPacketTransportAdapterService(null);
        UUID viewer = UUID.randomUUID();
        Player player = Player.class.cast(Proxy.newProxyInstance(Player.class.getClassLoader(),
            new Class<?>[]{Player.class}, (object, method, arguments) -> switch (method.getName()) {
                case "getUniqueId" -> viewer;
                case "getEntityId" -> 42;
                default -> throw new AssertionError(method.getName());
            }));
        var sound = new ClientboundSoundPacket(Holder.direct(SoundEvent.createVariableRangeEvent(
            Identifier.withDefaultNamespace("entity.player.attack.sweep"))), SoundSource.PLAYERS, 0, 0, 0, 1, 1, 0);
        var levelEvent = new ClientboundLevelEventPacket(2002, BlockPos.ZERO, 0, false);
        var chat = new ClientboundSystemChatPacket(Component.literal("chat"), false);
        var mixed = new ClientboundBundlePacket(List.of(sound, chat, levelEvent));

        assertSame(mixed, adapter.filterWorldEffects(viewer, mixed));
        adapter.setWorldEffectsIsolated(player, true);
        assertNull(adapter.filterWorldEffects(viewer, sound));
        assertNull(adapter.filterWorldEffects(viewer, new ClientboundBundlePacket(List.of(sound, levelEvent))));
        var kept = assertInstanceOf(ClientboundBundlePacket.class, adapter.filterWorldEffects(viewer, mixed));
        assertEquals(List.of(chat), StreamSupport.stream(kept.subPackets().spliterator(), false).toList());
        assertSame(mixed, adapter.filterWorldEffects(UUID.randomUUID(), mixed));
        adapter.setWorldEffectsIsolated(player, false);
        assertSame(mixed, adapter.filterWorldEffects(viewer, mixed));
    }
}
