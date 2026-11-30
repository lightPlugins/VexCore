package dev.vexsoft.core.currency;

import dev.vexsoft.core.api.player.profile.PlayerDataScope;
import dev.vexsoft.core.number.WholeAmount;
import java.util.Objects;
import java.util.Optional;
import lombok.Getter;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.Nullable;

/** Immutable balance and localization rules for one virtual currency. */
public final class CurrencyDefinition {

    @Getter
    private final CurrencyKey key;
    @Getter
    private final WholeAmount defaultBalance;
    private final WholeAmount maximumBalance;
    @Getter
    private final String nameKey;
    @Getter
    private final String formatKey;
    @Getter
    private final String rewardIcon;
    @Getter
    private final @Nullable TextColor textColor;
    @Getter
    private final PlayerDataScope dataScope;
    @Getter
    private final boolean sharedProfile;

    private CurrencyDefinition(final Builder builder) {
        key = builder.key;
        dataScope = builder.dataScope;
        sharedProfile = builder.sharedProfile;
        if (sharedProfile && dataScope.isAccount()) {
            throw new IllegalArgumentException("Shared currencies require a profile domain");
        }
        defaultBalance = Objects.requireNonNull(builder.defaultBalance, "defaultBalance");
        maximumBalance = builder.maximumBalance;

        if (maximumBalance != null && defaultBalance.compareTo(maximumBalance) > 0) {
            throw new IllegalArgumentException("Currency default balance must not exceed its maximum");
        }

        nameKey = requireLocalizationKey(builder.nameKey, "nameKey");
        formatKey = requireLocalizationKey(builder.formatKey, "formatKey");
        rewardIcon = builder.rewardIcon;
        textColor = builder.textColor;
    }

    /** Starts building a definition for the supplied stable key. */
    public static Builder builder(final CurrencyKey key) {
        return new Builder(key);
    }

    public Optional<WholeAmount> getMaximumBalance() {
        return Optional.ofNullable(maximumBalance);
    }

    private static String requireLocalizationKey(final String value, final String name) {
        String checked = Objects.requireNonNull(value, name).trim();

        if (checked.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be empty");
        }

        return checked;
    }

    /** Mutable builder for a virtual-currency definition. */
    public static final class Builder {

        private final CurrencyKey key;
        private PlayerDataScope dataScope = PlayerDataScope.ACCOUNT;
        private boolean sharedProfile;
        private WholeAmount defaultBalance = WholeAmount.ZERO;
        private WholeAmount maximumBalance;
        private String nameKey;
        private String formatKey;
        private String rewardIcon = "minecraft:gold_nugget";
        private @Nullable TextColor textColor;

        private Builder(final CurrencyKey key) {
            this.key = Objects.requireNonNull(key, "key");
            nameKey = "currencies." + key.value() + ".name";
            formatKey = "currencies." + key.value() + ".format";
        }

        /** Sets the balance used when a player has no persisted entry yet. */
        public Builder dataScope(final PlayerDataScope scope) {
            dataScope = Objects.requireNonNull(scope, "scope");
            return this;
        }

        /** Stores this currency on the shared profile rather than on its individual members. */
        public Builder sharedProfile(final boolean shared) {
            sharedProfile = shared;
            return this;
        }

        /** Sets the balance used when a player has no persisted entry yet. */
        public Builder defaultBalance(final WholeAmount value) {
            defaultBalance = Objects.requireNonNull(value, "value");

            return this;
        }

        /** Sets the inclusive maximum persistent balance. */
        public Builder maximumBalance(final WholeAmount value) {
            maximumBalance = Objects.requireNonNull(value, "value");

            return this;
        }

        /** Overrides the default {@code currencies.<currency>.name} localization key. */
        public Builder nameKey(final String value) {
            nameKey = value;

            return this;
        }

        /**
         * Overrides the default {@code currencies.<currency>.format} localization key.
         * The localized value may use {@code %amount%} and {@code %formatted_amount%}.
         */
        public Builder formatKey(final String value) {
            formatKey = value;

            return this;
        }

        /** Sets the item model or vanilla item used for this currency's reward cards. */
        public Builder rewardIcon(final String value) {
            rewardIcon = Key.key(Objects.requireNonNull(value, "reward icon")).asString();
            return this;
        }

        /** Applies a configured fallback color to the localized currency name and amount. */
        public Builder textColor(final @Nullable TextColor value) {
            textColor = value;
            return this;
        }

        /** Creates the validated immutable definition. */
        public CurrencyDefinition build() {
            return new CurrencyDefinition(this);
        }
    }
}
