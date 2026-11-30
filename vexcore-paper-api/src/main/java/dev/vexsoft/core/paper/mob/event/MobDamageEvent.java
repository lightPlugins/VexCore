package dev.vexsoft.core.paper.mob.event;

import dev.vexsoft.core.paper.mob.MobSnapshot;
import java.util.Objects;
import java.util.Optional;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.entity.Entity;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** Mutable custom-health damage boundary, dispatched before a mob is changed or removed. */
public final class MobDamageEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    /** Mob snapshot captured before damage is applied. */
    @Getter
    private final MobSnapshot mob;
    private final Entity attacker;
    /** Pre-reset melee charge; non-melee and programmatic hits use one. */
    @Getter
    private final double attackCharge;
    /** Whether this hit came directly from a player melee attack. */
    @Getter
    private final boolean playerMelee;
    @Getter
    private double damage;
    @Getter(onMethod_ = @Override)
    @Setter(onMethod_ = @Override)
    private boolean cancelled;

    /** Creates an event with the resolved causing entity, or null for environmental damage. */
    public MobDamageEvent(final MobSnapshot mob, final Entity attacker, final double damage) {
        this(mob, attacker, damage, 1.0D, false);
    }

    /** Creates an event with melee charge captured before the native attack reset. */
    public MobDamageEvent(
        final MobSnapshot mob,
        final Entity attacker,
        final double damage,
        final double attackCharge
    ) {
        this(mob, attacker, damage, attackCharge, true);
    }

    /** Creates an event retaining both the source kind and any sampled charge. */
    public MobDamageEvent(
        final MobSnapshot mob,
        final Entity attacker,
        final double damage,
        final double attackCharge,
        final boolean playerMelee
    ) {
        this.mob = Objects.requireNonNull(mob, "mob");
        this.attacker = attacker;

        if (!Double.isFinite(attackCharge) || attackCharge < 0 || attackCharge > 1) {
            throw new IllegalArgumentException("attackCharge must be between zero and one");
        }

        this.attackCharge = attackCharge;
        this.playerMelee = playerMelee;
        setDamage(damage);
    }

    /** Returns vanilla melee charge scaling for a replacement custom base damage value. */
    public double getAttackChargeMultiplier() {
        return 0.2D + 0.8D * attackCharge * attackCharge;
    }

    /** Returns the causing entity (projectile shooters are resolved by the runtime). */
    public Optional<Entity> getAttacker() {
        return Optional.ofNullable(attacker);
    }

    /** Changes damage; zero is allowed and produces no health mutation. */
    public void setDamage(final double damage) {
        if (!Double.isFinite(damage) || damage < 0) {
            throw new IllegalArgumentException("damage must be finite and non-negative");
        }

        this.damage = damage;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    /** Returns Bukkit's event handler registry. */
    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
