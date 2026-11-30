package dev.vexsoft.core.paper.listener;

import dev.vexsoft.core.api.player.VexPlayer;
import dev.vexsoft.core.api.service.player.PlayerIdentityService;
import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.common.player.service.data.PlayerDataCoordinatorService;
import dev.vexsoft.core.common.player.service.data.PlayerDataStoreService;
import dev.vexsoft.core.common.stats.service.contribution.StatContributionCoordinatorService;
import dev.vexsoft.core.paper.service.profile.ProfileSessionService;
import dev.vexsoft.core.paper.service.signals.SignalService;
import dev.vexsoft.core.paper.signals.core.PlayerDataLoadedSignal;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

@Dependencies({
    PlayerDataCoordinatorService.class,
    PlayerDataStoreService.class,
    PlayerIdentityService.class,
    SignalService.class,
    StatContributionCoordinatorService.class,
    ProfileSessionService.class
})
public final class VexPlayerLifecycleListener implements Listener {

    private final PlayerDataCoordinatorService players;
    private final SignalService signals;
    private final PlayerIdentityService identities;
    private final PlayerDataStoreService dataStore;
    private final StatContributionCoordinatorService statContributions;
    private final ProfileSessionService profiles;
    private final Plugin plugin;
    private final Logger logger;
    private final ConcurrentHashMap<UUID, AsyncPlayerPreLoginEvent> attempts = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, VexPlayer> ready = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CompletableFuture<Void>> retiring = new ConcurrentHashMap<>();

    public VexPlayerLifecycleListener(final VexServiceRegistry services) {
        VexServiceRegistry checkedServices = Objects.requireNonNull(services, "services");

        players = checkedServices.require(PlayerDataCoordinatorService.class);
        dataStore = checkedServices.require(PlayerDataStoreService.class);
        identities = checkedServices.require(PlayerIdentityService.class);
        signals = checkedServices.require(SignalService.class);
        statContributions = checkedServices.require(StatContributionCoordinatorService.class);
        profiles = checkedServices.require(ProfileSessionService.class);

        if (!(checkedServices.getOwner() instanceof Plugin owner)) {
            throw new IllegalArgumentException("Player lifecycle listener owner must be a Bukkit plugin");
        }

        plugin = owner;
        logger = plugin.getLogger();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerPreLogin(final AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }

        UUID uniqueId = event.getUniqueId();
        CompletableFuture<Void> previous;
        synchronized (this) {
            if (attempts.containsKey(uniqueId) || players.find(uniqueId)
                .flatMap(player -> player.findPlatformPlayer(Player.class)).isPresent()) {
                deny(event);
                return;
            }
            attempts.put(uniqueId, event);
            previous = retiring.getOrDefault(uniqueId, CompletableFuture.completedFuture(null));
        }
        var loading = previous.thenCompose(ignored -> identities.record(uniqueId, event.getName()))
            .thenCompose(ignored -> players.load(uniqueId, event.getName()));
        long timeout = dataStore.getLoginTimeout().toMillis();
        try {
            VexPlayer player = loading.copy().orTimeout(timeout, TimeUnit.MILLISECONDS).join();
            synchronized (this) {
                ready.put(uniqueId, player);
            }
            CompletableFuture.runAsync(() -> abandon(event), CompletableFuture.delayedExecutor(timeout, TimeUnit.MILLISECONDS));
        } catch (RuntimeException exception) {
            abandon(event);
            loading.thenAccept(this::releaseIfOffline);
            logger.log(Level.SEVERE, "Unable to load VexPlayer " + uniqueId, exception);
            deny(event);
        }
    }

    private void deny(final AsyncPlayerPreLoginEvent event) {
        event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text(dataStore.getLoginKickMessage()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerPreLoginComplete(final AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            abandon(event);
        }
    }

    @EventHandler
    public void onPlayerJoin(final PlayerJoinEvent event) {
        UUID uniqueId = event.getPlayer().getUniqueId();
        VexPlayer player;
        synchronized (this) {
            var attempt = attempts.get(uniqueId);
            player = ready.get(uniqueId);
            if (attempt == null || player == null
                || !attempt.getRawSocketAddress().equals(event.getPlayer().getConnection().getAddress())) {
                event.getPlayer().kick(Component.text(dataStore.getLoginKickMessage()));
                return;
            }
            ready.remove(uniqueId);
            attempts.remove(uniqueId);
            player.bindPlatformPlayer(event.getPlayer());
        }
        profiles.initialize(player).whenComplete((ignored, failure) -> {
            // Activation can kick before its future settles; diagnostics must survive entity retirement.
            if (failure != null) {
                logger.log(Level.SEVERE, "Unable to restore player profiles " + uniqueId, failure);
            }
            event.getPlayer().getScheduler().run(
                plugin,
                task -> {
                    if (players.find(uniqueId).orElse(null) != player || player.findPlatformPlayer(Player.class).orElse(null) != event.getPlayer()
                        || !event.getPlayer().isConnected()) {
                        return;
                    }
                    if (failure != null) {
                        event.getPlayer().kick(Component.text(dataStore.getLoginKickMessage()));
                        return;
                    }
                    statContributions.refreshPlayer(player);
                    signals.publish(new PlayerDataLoadedSignal(player));
                }, null);
        });
    }

    @EventHandler
    public synchronized void onPlayerQuit(final PlayerQuitEvent event) {
        var id = event.getPlayer().getUniqueId();
        var owner = players.find(id).orElse(null);
        if (owner == null || owner.findPlatformPlayer(Player.class).orElse(null) != event.getPlayer()) {
            return;
        }
        var saved = new CompletableFuture<Void>();
        retiring.put(id, saved);
        try {
            var captured = profiles.retire(owner);
            statContributions.removePlayer(owner);
            owner.unbindPlatformPlayer();
            profiles.disconnected(owner);
            captured.thenCompose(ignored -> players.saveAndRemove(id)).whenComplete((ignored, failure) -> {
                if (failure == null) {
                    saved.complete(null);
                } else {
                    logger.log(Level.SEVERE, "Unable to save VexPlayer " + id, failure);
                    saved.completeExceptionally(failure);
                }
                retiring.remove(id, saved);
            });
        } catch (RuntimeException failure) {
            saved.completeExceptionally(failure);
            retiring.remove(id, saved);
            throw failure;
        }
    }

    private synchronized void abandon(final AsyncPlayerPreLoginEvent event) {
        var id = event.getUniqueId();
        if (attempts.remove(id, event)) {
            var player = ready.remove(id);
            if (player != null) {
                releaseIfOffline(player);
            }
        }
    }

    private synchronized void releaseIfOffline(final VexPlayer player) {
        UUID id = player.getUniqueId();
        if (!attempts.containsKey(id) && !retiring.containsKey(id)
            && player.findPlatformPlayer(Player.class).isEmpty() && players.find(id).orElse(null) == player) {
            players.saveAndRemove(id).exceptionally(failure -> {
                logger.log(Level.SEVERE, "Unable to release login data for " + id, failure);
                return null;
            });
        }
    }
}
