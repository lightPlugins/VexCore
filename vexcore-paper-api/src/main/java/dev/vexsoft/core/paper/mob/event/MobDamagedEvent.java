package dev.vexsoft.core.paper.mob.event;

import dev.vexsoft.core.paper.mob.MobDamageResult;
import dev.vexsoft.core.paper.mob.MobSnapshot;
import java.util.Objects;
import java.util.Optional;
import lombok.Getter;
import org.bukkit.entity.Entity;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jspecify.annotations.Nullable;

/** Synchronous notification once a runtime mob has lost health, including on a lethal hit. */
public final class MobDamagedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    /** Snapshot containing the struck mob's location and visibility scope. */
    @Getter
    private final MobSnapshot mob;
    @Getter
    private final MobDamageResult result;
    @Getter
    private final double width;
    @Getter
    private final double height;
    private final double hitDamage;
    // Event consumers receive the actual attacking Bukkit entity.
    private final @Nullable Entity attacker;

    /** Creates a hit notification using the health lost as the available damage value. */
    public MobDamagedEvent(
        final MobSnapshot mob,
        final @Nullable Entity attacker,
        final MobDamageResult result,
        final double width,
        final double height
    ) {
        this(mob, attacker, result, width, height, healthLost(result));
    }

    /** Creates a hit notification with the resolved damage before the remaining-health cap. */
    public MobDamagedEvent(
        final MobSnapshot mob,
        final @Nullable Entity attacker,
        final MobDamageResult result,
        final double width,
        final double height,
        final double hitDamage
    ) {
        this.mob = Objects.requireNonNull(mob, "mob");
        this.attacker = attacker;
        this.result = Objects.requireNonNull(result, "result");
        this.width = width;
        this.height = height;
        this.hitDamage = hitDamage;
    }

    /** Returns the entity responsible for the applied hit, when present. */
    public Optional<Entity> getAttacker() {
        return Optional.ofNullable(attacker);
    }

    /** Returns the actual HP removed by the hit, bounded by the mob's remaining health. */
    public double getDamage() {
        return healthLost(result);
    }

    /** Returns the full resolved hit damage before it is capped by remaining health. */
    public double getHitDamage() {
        return hitDamage;
    }

    private static double healthLost(final MobDamageResult result) {
        return Math.max(0, result.previousHealth() - result.currentHealth());
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
