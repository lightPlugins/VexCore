package dev.vexsoft.core.paper.service.effect;

import dev.vexsoft.core.api.service.registry.VexService;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

/** Controls delivery of shared world effects to individual players. */
public interface PlayerWorldEffectsService extends VexService {

    /** Mutes shared world effects for this connection until the setting is cleared. */
    void setIsolated(Player player, boolean isolated);

    boolean isIsolated(Player player);

    /** Shows one explicitly addressed particle of a type that does not need extra data. */
    void spawnParticle(Player player, Particle particle, Location location);

    /** Plays a private positional sound for a player in the location's world. */
    void playSound(Player player, Location location, Sound sound, SoundCategory category, float volume, float pitch);
}
