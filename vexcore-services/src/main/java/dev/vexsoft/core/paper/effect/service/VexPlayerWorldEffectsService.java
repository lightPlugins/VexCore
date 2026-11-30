package dev.vexsoft.core.paper.effect.service;

import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.packets.service.connection.PacketTransportAdapterService;
import dev.vexsoft.core.paper.service.effect.PlayerWorldEffectsService;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

/** Routes explicitly addressed effects through the selected packet adapter. */
@Dependencies(PacketTransportAdapterService.class)
public final class VexPlayerWorldEffectsService implements PlayerWorldEffectsService {

    private final PacketTransportAdapterService transport;

    public VexPlayerWorldEffectsService(final VexServiceRegistry services) {
        transport = services.require(PacketTransportAdapterService.class);
    }

    @Override
    public void setIsolated(final Player player, final boolean isolated) {
        transport.setWorldEffectsIsolated(player, isolated);
    }

    @Override
    public boolean isIsolated(final Player player) {
        return transport.isWorldEffectsIsolated(player.getUniqueId());
    }

    @Override
    public void spawnParticle(final Player player, final Particle particle, final Location location) {
        transport.spawnPrivateParticle(player, particle, location);
    }

    @Override
    public void playSound(
        final Player player,
        final Location location,
        final Sound sound,
        final SoundCategory category,
        final float volume,
        final float pitch
    ) {
        transport.playPrivateSound(player, location, sound, category, volume, pitch);
    }
}
