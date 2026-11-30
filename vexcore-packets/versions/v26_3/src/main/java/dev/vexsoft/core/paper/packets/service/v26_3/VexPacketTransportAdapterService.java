package dev.vexsoft.core.paper.packets.service.v26_3;

import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.packets.service.connection.PacketTransportAdapterService;
import dev.vexsoft.core.paper.packets.v26_3.item.V26_3InventorySynchronization;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.sounds.SoundSource;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.craftbukkit.CraftParticle;
import org.bukkit.craftbukkit.CraftSound;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;

/** Sends individual packets and packet bundles to Minecraft 26.3 players. */
@Dependencies
public final class VexPacketTransportAdapterService implements PacketTransportAdapterService {

    private final V26_3InventorySynchronization inventories = new V26_3InventorySynchronization();
    private final ConcurrentHashMap<UUID, Integer> isolatedViewers = new ConcurrentHashMap<>();

    public VexPacketTransportAdapterService(final VexServiceRegistry services) {
    }

    @Override
    public Runnable deferInventorySynchronization(final Player player) {
        var handle = ((CraftPlayer) player).getHandle();
        int containerId = handle.containerMenu.containerId;
        return inventories.hold(player.getUniqueId(), containerId, () -> {
            if (player.isOnline() && Bukkit.isOwnedByCurrentRegion(player)
                && handle.containerMenu.containerId == containerId) {
                player.updateInventory();
            }
        });
    }

    @Override
    public Object filterInventorySynchronization(final UUID viewerId, final Object packet) {
        return inventories.filter(viewerId, packet);
    }

    @Override
    public Object suppressActionBar(final Object packet) {
        if (!(packet instanceof ClientboundBundlePacket bundle)) {
            return showsActionBarText(packet) ? null : packet;
        }
        List<Packet<? super ClientGamePacketListener>> kept = new ArrayList<>();
        boolean removed = false;
        for (var entry : bundle.subPackets()) {
            if (showsActionBarText(entry)) {
                removed = true;
            } else {
                kept.add(entry);
            }
        }
        return removed ? (kept.isEmpty() ? null : new ClientboundBundlePacket(kept)) : bundle;
    }

    @Override
    public void setWorldEffectsIsolated(final Player player, final boolean isolated) {
        if (isolated) {
            isolatedViewers.put(player.getUniqueId(), player.getEntityId());
        } else {
            isolatedViewers.remove(player.getUniqueId());
        }
    }

    @Override
    public boolean isWorldEffectsIsolated(final UUID viewerId) {
        return isolatedViewers.containsKey(viewerId);
    }

    @Override
    public Object filterWorldEffects(final UUID viewerId, final Object packet) {
        Integer viewerEntityId = isolatedViewers.get(viewerId);
        if (viewerEntityId == null || packet instanceof PrivateEffectsPacket) {
            return packet;
        }
        if (!(packet instanceof ClientboundBundlePacket bundle)) {
            return isSharedWorldEffect(packet, viewerEntityId) ? null : packet;
        }
        List<Packet<? super ClientGamePacketListener>> kept = null;
        for (var entry : bundle.subPackets()) {
            if (isSharedWorldEffect(entry, viewerEntityId)) {
                kept = new ArrayList<>();
                break;
            }
        }
        if (kept == null) {
            return bundle;
        }
        for (var entry : bundle.subPackets()) {
            if (!isSharedWorldEffect(entry, viewerEntityId)) {
                kept.add(entry);
            }
        }
        return kept.isEmpty() ? null : new ClientboundBundlePacket(kept);
    }

    @Override
    public void spawnPrivateParticle(final Player player, final Particle particle, final Location location) {
        if (player.getWorld() == location.getWorld()) {
            var packet = new ClientboundLevelParticlesPacket(CraftParticle.createParticleParam(particle, null),
                false, false, location.getX(), location.getY(), location.getZ(), 0, 0, 0, 0, 1);
            send(player, new PrivateEffectsPacket(List.of(packet)));
        }
    }

    @Override
    public void playPrivateSound(
        final Player player,
        final Location location,
        final Sound sound,
        final SoundCategory category,
        final float volume,
        final float pitch
    ) {
        if (player.getWorld() == location.getWorld()) {
            var packet = new ClientboundSoundPacket(
                CraftSound.bukkitToMinecraftHolder(sound),
                SoundSource.valueOf(category.name()),
                location.getX(),
                location.getY(),
                location.getZ(),
                volume,
                pitch,
                ThreadLocalRandom.current().nextLong()
            );
            send(player, new PrivateEffectsPacket(List.of(packet)));
        }
    }

    private static boolean isSharedWorldEffect(final Object packet, final int viewerEntityId) {
        // Vanilla positional packets carry no actor, even when a player caused the effect.
        return packet instanceof ClientboundSoundPacket
            || packet instanceof ClientboundSoundEntityPacket sound && sound.getId() != viewerEntityId
            || packet instanceof ClientboundLevelParticlesPacket
            || packet instanceof ClientboundLevelEventPacket
            || packet instanceof ClientboundBlockEventPacket
            || packet instanceof ClientboundExplodePacket;
    }

    @Override
    public void clearInventorySynchronization(final UUID viewerId) {
        inventories.clear(viewerId);
    }

    @Override
    public void send(final Player player, final Object packet) {
        ((CraftPlayer) player).getHandle().connection.send(requirePacket(packet));
    }

    @Override
    public void sendBundle(final Player player, final List<Object> packets) {
        if (packets.isEmpty()) {
            return;
        }

        if (packets.size() == 1) {
            send(player, packets.getFirst());

            return;
        }

        List<Packet<? super ClientGamePacketListener>> checkedPackets = new ArrayList<>(packets.size());

        for (Object packet : packets) {
            checkedPackets.add(requireGamePacket(packet));
        }

        send(player, new ClientboundBundlePacket(checkedPackets));
    }

    private static Packet<?> requirePacket(final Object packet) {
        if (!(packet instanceof Packet<?> checkedPacket)) {
            throw new IllegalArgumentException("Packet adapter received a non-packet value");
        }

        return checkedPacket;
    }

    private static boolean showsActionBarText(final Object packet) {
        return packet instanceof ClientboundSetActionBarTextPacket bar && !bar.text().getString().isEmpty()
            || packet instanceof ClientboundSystemChatPacket chat && chat.overlay() && !chat.content().getString().isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static Packet<? super ClientGamePacketListener> requireGamePacket(final Object packet) {
        return (Packet<? super ClientGamePacketListener>) requirePacket(packet);
    }

    /** Marks native effects already addressed to a single connection before the bundle is encoded. */
    private static final class PrivateEffectsPacket extends ClientboundBundlePacket {

        private PrivateEffectsPacket(final List<Packet<? super ClientGamePacketListener>> packets) {
            super(packets);
        }
    }
}
