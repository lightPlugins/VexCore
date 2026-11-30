package dev.vexsoft.core.api.service.reward;

import dev.vexsoft.core.api.configuration.ConfigurationSection;
import dev.vexsoft.core.api.service.registry.VexService;
import dev.vexsoft.core.currency.CurrencyKey;
import dev.vexsoft.core.execution.PlayerExecutionContext;
import dev.vexsoft.core.execution.TypedExecutionDescription;
import dev.vexsoft.core.number.WholeAmount;
import dev.vexsoft.core.reward.CompiledRewards;
import dev.vexsoft.core.reward.PreparedRewards;
import dev.vexsoft.core.reward.RewardExecutionReport;
import dev.vexsoft.core.reward.contribution.RewardContributions;
import dev.vexsoft.core.reward.notification.RewardDeliveryObserver;
import java.util.Collection;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;

/** Compiles, executes, evaluates, and presents extensible reward sections. */
public interface RewardService extends VexService {

    /** Subscribes to committed grants; close the handle when the presentation owner shuts down. */
    default AutoCloseable observeDeliveries(RewardDeliveryObserver observer) {
        return () -> {
        };
    }

    /**
     * Records a successfully routed prepared selection, such as rewards stored in a pet inventory.
     * Call inside its transaction, once, instead of grantPrepared; this method does not grant anything.
     */
    default void notifyDelivered(PreparedRewards rewards, PlayerExecutionContext context) {
    }

    /**
     * Records a currency credit granted outside the reward compiler. Call once after the wallet accepts the credit
     * and inside its transaction so the receipt is discarded on rollback.
     */
    default void notifyCurrencyDelivered(CurrencyKey currency, WholeAmount amount, PlayerExecutionContext context) {
    }

    /** Compiles every direct key in a reward section. */
    CompiledRewards compile(ConfigurationSection section);

    /** Selects action rewards once and freezes their randomly generated values. */
    PreparedRewards prepareActions(CompiledRewards rewards, PlayerExecutionContext context);

    /** Grants a prepared selection without evaluating its chances again. */
    RewardExecutionReport grantPrepared(PreparedRewards rewards, PlayerExecutionContext context);

    /** Executes only action rewards and leaves reconstructable contributions untouched. */
    RewardExecutionReport grantActions(CompiledRewards rewards, PlayerExecutionContext context);

    /**
     * Executes an economic operation with rollback of the player's persistent data on false/throw.
     */
    default boolean executeAtomically(final PlayerExecutionContext context, final BooleanSupplier operation) {
        throw new UnsupportedOperationException("Atomic player rewards are unavailable");
    }

    /** Aggregates contribution rewards from multiple progression rule invocations. */
    RewardContributions calculateContributions(Collection<RewardInvocation> invocations);

    /** Renders every configured reward using its owning plugin's presentation. */
    List<Component> describe(CompiledRewards rewards, PlayerExecutionContext context);

    /** Returns typed localization-ready reward lines. */
    List<TypedExecutionDescription> present(CompiledRewards rewards, PlayerExecutionContext context);

    /** Associates one compiled section with the variables of the progression point it represents. */
    record RewardInvocation(CompiledRewards rewards, PlayerExecutionContext context) {

    }
}
