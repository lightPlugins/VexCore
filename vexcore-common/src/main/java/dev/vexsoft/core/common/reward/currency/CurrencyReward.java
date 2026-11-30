package dev.vexsoft.core.common.reward.currency;

import dev.vexsoft.core.api.configuration.ConfigurationSection;
import dev.vexsoft.core.api.service.currency.CurrencyLocalizationService;
import dev.vexsoft.core.api.service.currency.CurrencyRegistry;
import dev.vexsoft.core.api.service.expression.ExpressionService;
import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.currency.Currency;
import dev.vexsoft.core.currency.CurrencyBatchTransaction;
import dev.vexsoft.core.currency.CurrencyContainer;
import dev.vexsoft.core.currency.CurrencyKey;
import dev.vexsoft.core.execution.ExecutionDescription;
import dev.vexsoft.core.execution.PlayerExecutionContext;
import dev.vexsoft.core.expression.CompiledExpression;
import dev.vexsoft.core.expression.ConstantExpression;
import dev.vexsoft.core.expression.EvaluationContext;
import dev.vexsoft.core.number.WholeAmount;
import dev.vexsoft.core.reward.CompiledReward;
import dev.vexsoft.core.reward.QuantifiedReward;
import dev.vexsoft.core.reward.Reward;
import dev.vexsoft.core.reward.RewardBehavior;
import dev.vexsoft.core.reward.RewardResult;
import dev.vexsoft.core.reward.notification.RewardNotification;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;

/** Persistent {@code currencies} action reward backed by the player's currency container. */
@Dependencies({
    ExpressionService.class,
    CurrencyRegistry.class,
    CurrencyLocalizationService.class
})
public final class CurrencyReward implements Reward {

    private final ExpressionService expressions;
    private final CurrencyRegistry currencies;
    private final CurrencyLocalizationService localizations;

    /** Resolves expression, currency, and localization services. */
    public CurrencyReward(final VexServiceRegistry services) {
        VexServiceRegistry checked = Objects.requireNonNull(services, "services");

        expressions = checked.require(ExpressionService.class);
        currencies = checked.require(CurrencyRegistry.class);
        localizations = checked.require(CurrencyLocalizationService.class);
    }

    @Override
    public CompiledReward compile(final Object value) {
        Map<String, Object> configured = values(value);

        if (configured.isEmpty()) {
            throw new IllegalArgumentException("currencies reward must contain at least one currency");
        }

        Map<Currency, CompiledExpression> compiled = new LinkedHashMap<>();

        configured.forEach((key, amount) -> compiled.put(
            currencies.require(CurrencyKey.parse(key)),
            amount(amount)
        ));

        return new Compiled(Map.copyOf(compiled), localizations);
    }

    private CompiledExpression amount(final Object configured) {
        if (configured instanceof WholeAmount fixed) {
            return new ConstantExpression(new BigDecimal(fixed.toBigInteger()));
        }
        if (!(configured instanceof Map<?, ?>) && !(configured instanceof ConfigurationSection)) {
            return expressions.compile(Objects.toString(configured));
        }
        Map<String, Object> range = values(configured);
        if (!range.keySet().equals(Set.of("min", "max"))) {
            throw new IllegalArgumentException("Currency amount ranges require only min and max");
        }
        try {
            WholeAmount minimum = WholeAmount.parse(Objects.toString(range.get("min")));
            WholeAmount maximum = WholeAmount.parse(Objects.toString(range.get("max")));
            if (!minimum.isPositive() || maximum.compareTo(minimum) < 0) {
                throw new IllegalArgumentException("Currency amount ranges must be positive and ordered");
            }
            return new AmountRange(minimum.toBigInteger(), maximum.toBigInteger());
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid currency amount range", exception);
        }
    }

    /** Preparation freezes this inclusive whole-number selection before grant and receipt rendering. */
    private record AmountRange(BigInteger minimum, BigInteger maximum) implements CompiledExpression {

        @Override
        public BigDecimal evaluateDecimal(final EvaluationContext context) {
            BigInteger width = maximum.subtract(minimum).add(BigInteger.ONE);
            BigInteger selected;
            do {
                selected = new BigInteger(width.bitLength(), ThreadLocalRandom.current());
            } while (selected.compareTo(width) >= 0);
            return new BigDecimal(minimum.add(selected));
        }

        @Override
        public boolean evaluateBoolean(final EvaluationContext context) {
            return true;
        }

        @Override
        public String evaluateString(final EvaluationContext context) {
            return evaluateDecimal(context).toPlainString();
        }
    }

    private static Map<String, Object> values(final Object value) {
        if (value instanceof ConfigurationSection section) {
            return section.getValues(false);
        }

        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();

            map.forEach((key, entry) -> result.put(Objects.toString(key), entry));

            return result;
        }

        throw new IllegalArgumentException("currencies reward must be a map");
    }

    private record Compiled(Map<Currency, CompiledExpression> amounts,
                            CurrencyLocalizationService localizations) implements QuantifiedReward {

        @Override
        public Map<String, WholeAmount> quantities(final PlayerExecutionContext context) {
            Map<String, WholeAmount> result = new LinkedHashMap<>();

            evaluate(context).forEach((currency, amount) -> result.put(currency.getKey().toString(), amount));

            return Map.copyOf(result);
        }

        @Override
        public RewardBehavior getBehavior() {
            return RewardBehavior.ACTION;
        }

        @Override
        public boolean supportsPlayerRollback() {
            return true;
        }

        @Override
        public boolean changesInventory() {
            return false;
        }

        @Override
        public CompiledReward prepare(final PlayerExecutionContext context) {
            Map<Currency, CompiledExpression> fixed = new LinkedHashMap<>();
            evaluate(context).forEach((currency, value) -> fixed.put(currency,
                new ConstantExpression(new BigDecimal(value.toString()))));
            return new Compiled(Map.copyOf(fixed), localizations);
        }

        @Override
        public RewardResult grant(final PlayerExecutionContext context) {
            CurrencyBatchTransaction result =
                context.player().getContainer(CurrencyContainer.class).depositAll(evaluate(context));

            return result.successful() ? RewardResult.success() : RewardResult.failed(result.message());
        }

        @Override
        public Component describe(final PlayerExecutionContext context) {
            Component result = Component.empty();
            List<ExecutionDescription> entries = describeEntries(context);

            for (int index = 0; index < entries.size(); index++) {
                if (index > 0) {
                    result = result.append(Component.text(", "));
                }

                result = result.append(entries.get(index).fallback());
            }

            return result;
        }

        @Override
        public List<RewardNotification> notifications(final PlayerExecutionContext context) {
            return evaluate(context).entrySet().stream().map(entry -> new RewardNotification(
                "currency:" + entry.getKey().getKey(),
                localizations.getName(context.player(), entry.getKey().getKey()),
                entry.getKey().getDefinition().getRewardIcon(),
                new BigDecimal(entry.getValue().toBigInteger())
            )).toList();
        }

        @Override
        public List<ExecutionDescription> describeEntries(final PlayerExecutionContext context) {
            Map<Currency, WholeAmount> evaluated = evaluate(context);
            List<ExecutionDescription> result = new ArrayList<>();

            evaluated.forEach((currency, amount) -> {
                Component name = localizations.getName(context.player(), currency.getKey());
                Component formatted = localizations.format(context.player(), currency.getKey(), amount);

                result.add(new ExecutionDescription(
                    "",
                    Map.of(
                        "amount",
                        Component.text(amount.toString()),
                        "formatted_amount",
                        Component.text(localizations.formatCompact(amount)),
                        "currency",
                        name,
                        "currency_key",
                        Component.text(currency.getKey().toString())
                    ),
                    formatted
                ));
            });

            return List.copyOf(result);
        }

        private Map<Currency, WholeAmount> evaluate(final PlayerExecutionContext context) {
            Map<Currency, WholeAmount> result = new LinkedHashMap<>();

            amounts.forEach((currency, expression) -> {
                BigDecimal value = expression.evaluateDecimal(context);

                if (value.signum() <= 0) {
                    throw new IllegalStateException("Currency reward amount for " + currency.getKey()
                        + " must evaluate to a positive whole number");
                }

                try {
                    result.put(currency, WholeAmount.of(value.toBigIntegerExact()));
                } catch (ArithmeticException exception) {
                    throw new IllegalStateException(
                        "Currency reward amount for " + currency.getKey() + " must evaluate to a positive whole number",
                        exception
                    );
                }
            });

            return Map.copyOf(result);
        }
    }
}
