package dev.vexsoft.core.paper.vexui.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.vexsoft.core.api.service.configuration.ConfigurationService;
import dev.vexsoft.core.api.service.localization.LocalizationService;
import dev.vexsoft.core.api.service.player.PlayerService;
import dev.vexsoft.core.api.service.registry.ServiceOwner;
import dev.vexsoft.core.api.service.registry.VexClassFactory;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.common.service.registry.DefaultServiceRegistry;
import dev.vexsoft.core.paper.service.messages.SendMessageService;
import dev.vexsoft.core.paper.service.scheduler.ScheduleService;
import dev.vexsoft.core.paper.vexui.VexUIFrame;
import dev.vexsoft.core.paper.vexui.VexUIService;
import dev.vexsoft.core.paper.vexui.VexUISession;
import dev.vexsoft.core.paper.vexui.VexUIView;
import dev.vexsoft.core.paper.vexui.action.VexUIClickSound;
import dev.vexsoft.core.paper.vexui.component.VexUISearch;
import dev.vexsoft.core.paper.vexui.debug.VexUIDebugShop;
import dev.vexsoft.core.paper.vexui.debug.VexUIDebugShopService;
import dev.vexsoft.core.paper.vexui.dialog.VexUIDialogService;
import dev.vexsoft.core.paper.vexui.dialog.VexUIPaperDialogService;
import dev.vexsoft.core.paper.vexui.element.VexUIButton;
import dev.vexsoft.core.paper.vexui.element.VexUIEntrance;
import dev.vexsoft.core.paper.vexui.element.VexUISize;
import dev.vexsoft.core.paper.vexui.element.VexUIText;
import dev.vexsoft.core.paper.vexui.listener.VexUIListener;
import dev.vexsoft.core.paper.vexui.service.VexUIRegistration;
import dev.vexsoft.core.paper.vexui.service.VexUIRuntimeService;
import dev.vexsoft.core.paper.vexui.style.VexUITheme;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** Exercises production registrations, owner replacement, action generations and shutdown with a queued transport. */
public final class VexUISessionTest {

    @Test
    public void productionRegistrationsAndListenerUseRealFactoryAndDependencyOrder() {
        var services = new DefaultServiceRegistry().scoped(() -> "core");
        VexUIRegistration.core(services);
        services.register(ScheduleService.class, VexUITestScheduleService.class);
        services.register(ConfigurationService.class, VexUIDebugTestServices.class);
        services.register(LocalizationService.class, VexUIDebugTestServices.class);
        services.register(PlayerService.class, VexUIDebugTestServices.class);
        services.register(SendMessageService.class, VexUIDebugTestServices.class);
        services.registerQueuedServices();
        assertInstanceOf(VexUIRuntimeService.class, services.require(VexUIService.class));
        assertInstanceOf(VexUIPaperDialogService.class, services.require(VexUIDialogService.class));
        assertInstanceOf(VexUIDebugShop.class, services.require(VexUIDebugShopService.class));
        assertInstanceOf(VexUIListener.class, VexClassFactory.create(VexUIListener.class, services, "listener"));
        services.unregisterOwnedServices();
    }

    @Test
    public void coalescesRefreshAndRejectsDuplicateOldAndForeignActions() {
        var fixture = new Fixture();
        AtomicInteger clicks = new AtomicInteger();
        var session = fixture.ui.open(fixture.player, view(clicks));
        session.refresh();
        session.refresh();
        fixture.flush();
        assertEquals(1, fixture.dialogs.shown.size());
        Key original = action(fixture.dialogs.shown.getLast().body());
        fixture.coordinator.dispatch(fixture.player, Key.key("vexcore:vexui/forged"), null);
        fixture.coordinator.dispatch(fixture.player, original, null);
        fixture.coordinator.dispatch(fixture.player, original, null);
        fixture.flush();
        assertEquals(1, clicks.get());
        assertEquals(List.of(VexUIClickSound.defaults().asSound()), fixture.sounds);
        assertEquals(2, fixture.dialogs.shown.size());
        assertNotEquals(original, action(fixture.dialogs.shown.getLast().body()));
        fixture.coordinator.dispatch(fixture.player, original, null);
        fixture.flush();
        assertEquals(1, clicks.get());
        assertEquals(1, fixture.sounds.size());
        session.refresh();
        fixture.flush();
        assertEquals(2, fixture.dialogs.shown.size());
        session.close();
        fixture.flush();
        assertEquals(1, fixture.dialogs.closed);
        assertTrue(session.isClosed());
    }

    @Test
    public void successfulPackLoadRedrawsTheDisplayedFrameOnceOnTheEntityThread() {
        var fixture = new Fixture();
        var listener = new VexUIListener(fixture.services);
        var pack = UUID.randomUUID();
        var loaded = new PlayerResourcePackStatusEvent(fixture.player, pack, Status.SUCCESSFULLY_LOADED);
        var session = fixture.ui.open(fixture.player, ignored -> frame());
        listener.resourcePackStatus(loaded);
        fixture.flush();
        assertEquals(1, fixture.dialogs.shown.size());
        for (var status : Status.values()) {
            if (status != Status.SUCCESSFULLY_LOADED) {
                listener.resourcePackStatus(new PlayerResourcePackStatusEvent(fixture.player, pack, status));
            }
        }
        var oldConnection = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (proxy, method, args) -> method.getName().equals("getUniqueId") ? fixture.player.getUniqueId() : null);
        listener.resourcePackStatus(new PlayerResourcePackStatusEvent(oldConnection, pack, Status.SUCCESSFULLY_LOADED));
        assertEquals(0, fixture.scheduler.queuedTaskCount());

        session.refresh();
        listener.resourcePackStatus(loaded);
        listener.resourcePackStatus(loaded);
        assertEquals(1, fixture.scheduler.queuedTaskCount());
        assertEquals(1, fixture.dialogs.shown.size());
        fixture.flush();
        assertEquals(2, fixture.dialogs.shown.size());
        session.refresh();
        fixture.flush();
        assertEquals(2, fixture.dialogs.shown.size());
    }

    @Test
    public void packRefreshPreservesSearchAndNeverReopensAClosedOrReplacedSession() {
        var fixture = new Fixture();
        var session = fixture.ui.open(fixture.player, ignored -> frame());
        fixture.flush();
        var label = Component.text("Search");
        var queries = new ArrayList<String>();
        session.search(new VexUISearch(label, label, label, label, "", queries::add));
        fixture.flush();
        var submit = fixture.dialogs.searchSubmit;
        fixture.coordinator.resourcePackLoaded(fixture.player);
        fixture.flush();
        assertEquals(1, fixture.dialogs.shown.size());
        fixture.coordinator.dispatch(fixture.player, submit, "in progress");
        fixture.flush();
        assertEquals(List.of("in progress"), queries);

        fixture.coordinator.resourcePackLoaded(fixture.player);
        var replacement = fixture.ui.open(fixture.player, ignored -> frame());
        fixture.flush();
        assertEquals(3, fixture.dialogs.shown.size());
        fixture.coordinator.resourcePackLoaded(fixture.player);
        replacement.close();
        fixture.flush();
        assertEquals(3, fixture.dialogs.shown.size());
        assertTrue(session.isClosed());
        assertTrue(replacement.isClosed());
    }

    @Test
    public void packRefreshToleratesDisableBeforeAndDuringTaskRegistration() {
        var enabled = new AtomicBoolean(true);
        var fixture = new Fixture(pluginOwner(enabled));
        fixture.ui.open(fixture.player, ignored -> frame());
        fixture.flush();
        fixture.scheduler.beforeNextTask = () -> enabled.set(false);
        fixture.coordinator.resourcePackLoaded(fixture.player);
        fixture.scheduler.beforeNextTask = () -> {
            throw new AssertionError("Attempted another registration for a disabled plugin");
        };
        fixture.coordinator.resourcePackLoaded(fixture.player);
        fixture.services.unregisterOwnedServices();
        fixture.flush();
        assertEquals(1, fixture.dialogs.shown.size());
    }

    @Test
    public void dialogArtClockWrapsWithClientTimeAndKeepsASeparateSettledColor() {
        for (int start = 23000; start < 25000; start++) {
            int clock = (start + 3) % 2000;
            var entering = VexUIEntrance.color(start, 3);
            var exiting = VexUIEntrance.exitColor(start, 3);
            assertEquals(clock, (entering.red() & 15) << 8 | (entering.green() & 15) << 4 | entering.blue() & 15);
            assertEquals(2000 + clock, (exiting.red() & 15) << 8 | (exiting.green() & 15) << 4 | exiting.blue() & 15);
            assertTrue(entering.red() >= 240 && entering.green() >= 240 && entering.blue() >= 240);
            assertNotEquals(VexUIEntrance.SETTLED, entering);
            assertNotEquals(VexUIEntrance.SETTLED, exiting);
        }
    }

    @Test
    public void jobTabTintsTransportBothEdgesAcrossTheClientClockWrap() {
        for (int start = 23970; start < 24034; start++) {
            for (int widthDelta : new int[]{-62, 0, 62}) {
                for (int offset : new int[]{-64, -62, -31, -1, 0, 1, 31, 62, 63}) {
                    var tint = VexUIEntrance.jobTabColor(start, offset, widthDelta);
                    assertTrue(tint.red() >= 224 && tint.red() < 240);
                    assertTrue(tint.green() >= 224 && tint.blue() >= 208);
                    int motion = (tint.blue() - 208) << 9 | (tint.green() - 224) << 4 | (tint.red() - 224);
                    int decodedOffset = ((motion >> 6) & 127) - 64;
                    assertEquals(offset, decodedOffset);
                    assertEquals(offset + widthDelta, decodedOffset + ((motion >> 13) - 1) * 62);
                    assertEquals((start % 24000) % 64, motion & 63);
                }
            }
        }
    }

    @Test
    public void delayedSceneRefreshReplacesThePreviousDeadlineAndRetiresWithTheSession() {
        var fixture = new Fixture();
        var renders = new AtomicInteger();
        var session = fixture.ui.open(fixture.player, ignored -> {
            renders.incrementAndGet();
            return frame();
        });
        fixture.flush();
        session.refreshAfter(40);
        session.refreshAfter(30);
        fixture.flush();
        assertEquals(2, renders.get());
        session.refreshAfter(30);
        session.close();
        fixture.flush();
        assertEquals(2, renders.get());
    }

    @Test
    public void delayedMutationSharesTheRefreshDeadlineAndCanScheduleItsSuccessor() {
        var fixture = new Fixture();
        var changes = new ArrayList<String>();
        var rendered = new ArrayList<List<String>>();
        var session = fixture.ui.open(fixture.player, ignored -> {
            rendered.add(List.copyOf(changes));
            return frame();
        });
        fixture.flush();
        session.updateAfter(5, () -> changes.add("cancelled"));
        session.refreshAfter(31);
        fixture.flush();
        assertEquals(List.of(List.of(), List.of()), rendered);

        session.refreshAfter(31);
        session.updateAfter(5, () -> {
            changes.add("name");
            session.updateAfter(31, () -> changes.add("settled"));
        });
        assertTrue(changes.isEmpty());
        fixture.flush();
        assertEquals(List.of("name", "settled"), changes);
        assertEquals(changes, rendered.getLast());
    }

    @Test
    public void delayedMutationRetiresOnNavigationReplacementAndClose() {
        var fixture = new Fixture();
        var calls = new AtomicInteger();
        var session = fixture.ui.open(fixture.player, ignored -> frame());
        fixture.flush();
        session.navigate(ignored -> frame());
        session.updateAfter(5, calls::incrementAndGet);
        fixture.flush();
        assertEquals(0, calls.get());

        session.updateAfter(5, calls::incrementAndGet);
        var replacement = fixture.ui.open(fixture.player, ignored -> frame());
        fixture.flush();
        replacement.updateAfter(5, calls::incrementAndGet);
        replacement.close();
        fixture.flush();
        assertEquals(0, calls.get());
    }

    @Test
    public void rejectsInvalidAndDuplicateClicksBeforeTheyReachTheScheduler() {
        var fixture = new Fixture();
        AtomicInteger clicks = new AtomicInteger();
        fixture.ui.open(fixture.player, view(clicks));
        fixture.flush();
        Key original = action(fixture.dialogs.shown.getLast().body());
        for (int i = 0; i < 10_000; i++) {
            fixture.coordinator.dispatch(fixture.player, Key.key("vexcore", "vexui/forged/" + i), null);
        }
        assertEquals(0, fixture.scheduler.queuedTaskCount());
        for (int i = 0; i < 10_000; i++) {
            fixture.coordinator.dispatch(fixture.player, original, null);
        }
        assertEquals(1, fixture.scheduler.queuedTaskCount());
        fixture.flush();
        assertEquals(1, clicks.get());
        assertEquals(1, fixture.sounds.size());
        for (int i = 0; i < 10_000; i++) {
            fixture.coordinator.dispatch(fixture.player, original, null);
        }
        assertEquals(0, fixture.scheduler.queuedTaskCount());
        fixture.click();
        assertEquals(2, clicks.get());
    }

    @Test
    public void bodyOnlyFrameRoutesItsButtonsWithoutRegisteringANativeClose() {
        var fixture = new Fixture();
        var clicks = new AtomicInteger();
        var body = view(clicks);
        var session = fixture.ui.open(fixture.player, current -> body.render(current).withBodyActionsOnly());
        fixture.flush();

        assertNull(fixture.dialogs.closeAction);
        var action = action(fixture.dialogs.shown.getLast().body());
        String path = action.value();
        var absentClose = Key.key(action.namespace(), path.substring(0, path.lastIndexOf('/') + 1) + "close");
        fixture.coordinator.dispatch(fixture.player, absentClose, null);
        assertEquals(0, fixture.scheduler.queuedTaskCount());

        fixture.click();
        assertEquals(1, clicks.get());
        assertFalse(session.isClosed());
    }

    @Test
    public void closeIsNotBlockedByAnAlreadyQueuedButtonClick() {
        var fixture = new Fixture();
        AtomicInteger clicks = new AtomicInteger();
        var session = fixture.ui.open(fixture.player, view(clicks));
        fixture.flush();
        Key original = action(fixture.dialogs.shown.getLast().body());
        Key close = fixture.dialogs.closeAction;
        for (int i = 0; i < 100; i++) {
            fixture.coordinator.dispatch(fixture.player, original, null);
            fixture.coordinator.dispatch(fixture.player, close, null);
        }
        assertEquals(2, fixture.scheduler.queuedTaskCount());
        fixture.flush();
        assertEquals(1, clicks.get());
        assertTrue(session.isClosed());
        assertEquals(1, fixture.dialogs.closed);
        assertEquals(1, fixture.dialogs.shown.size());
        fixture.coordinator.dispatch(fixture.player, close, null);
        assertEquals(0, fixture.scheduler.queuedTaskCount());
    }

    @Test
    public void handledNativeCloseRefreshesTheFrameAndConsumesItsOldActions() {
        var fixture = new Fixture();
        var clicks = new AtomicInteger();
        var closes = new AtomicInteger();
        VexUIView body = view(clicks);
        var session = fixture.ui.open(fixture.player, new VexUIView() {
            @Override
            public VexUIFrame render(final VexUISession session) {
                return body.render(session);
            }

            @Override
            public void closeRequested(final VexUISession session) {
                if (closes.incrementAndGet() > 1) {
                    session.close();
                }
            }
        });
        fixture.flush();
        var oldClose = fixture.dialogs.closeAction;
        var oldClick = action(fixture.dialogs.shown.getLast().body());
        fixture.coordinator.dispatch(fixture.player, oldClose, null);
        fixture.coordinator.dispatch(fixture.player, oldClick, null);
        fixture.flush();
        assertFalse(session.isClosed());
        assertNotEquals(oldClose, fixture.dialogs.closeAction);
        fixture.coordinator.dispatch(fixture.player, oldClose, null);
        fixture.flush();
        assertEquals(1, closes.get());
        assertEquals(0, clicks.get());
        fixture.coordinator.dispatch(fixture.player, fixture.dialogs.closeAction, null);
        fixture.flush();
        assertTrue(session.isClosed());
        assertEquals(2, closes.get());
    }

    @Test
    public void finalValidationRejectsQueuedClicksAfterFrameOrSessionReplacement() {
        var fixture = new Fixture();
        AtomicInteger clicks = new AtomicInteger();
        var session = fixture.ui.open(fixture.player, view(clicks));
        fixture.flush();
        Key original = action(fixture.dialogs.shown.getLast().body());
        // Queue a frame transition before admitting a click that is still valid at dispatch time.
        session.search(new VexUISearch(Component.text("Search"), Component.text("Query"),
            Component.text("Apply"), Component.text("Back"), "", ignored -> { }));
        fixture.coordinator.dispatch(fixture.player, original, null);
        fixture.flush();
        assertEquals(0, clicks.get());
        assertTrue(fixture.sounds.isEmpty());
        fixture.coordinator.dispatch(fixture.player, fixture.dialogs.searchCancel, null);
        fixture.flush();
        fixture.coordinator.dispatch(fixture.player, action(fixture.dialogs.shown.getLast().body()), null);
        fixture.ui.open(fixture.player, view(clicks));
        fixture.flush();
        assertTrue(session.isClosed());
        assertEquals(0, clicks.get());
        assertTrue(fixture.sounds.isEmpty());
        fixture.click();
        assertEquals(1, clicks.get());
    }

    @Test
    public void ownerReplacementAndOwnerShutdownDoNotCloseAnotherOwnersView() {
        var fixture = new Fixture();
        AtomicInteger retired = new AtomicInteger();
        var first = fixture.ui.open(fixture.player, new VexUIView() {
            @Override
            public VexUIFrame render(final VexUISession session) {
                return frame();
            }

            @Override
            public void closed() {
                retired.incrementAndGet();
            }
        });
        fixture.flush();
        var secondOwner = fixture.services.scoped(() -> "plugin");
        VexUIRegistration.owner(secondOwner);
        secondOwner.registerQueuedServices();
        fixture.ui.setClickSound(VexUIClickSound.disabled());
        assertEquals(VexUIClickSound.defaults(), secondOwner.require(VexUIService.class).getClickSound());
        var second = secondOwner.require(VexUIService.class).open(fixture.player, ignored -> frame());
        fixture.services.require(VexUIService.class).find(fixture.player).ifPresent(value -> value.close());
        fixture.flush();
        assertTrue(first.isClosed());
        assertFalse(second.isClosed());
        assertEquals(1, retired.get());
        assertEquals(0, fixture.dialogs.closed);
        secondOwner.unregisterOwnedServices();
        fixture.flush();
        assertTrue(second.isClosed());
        assertEquals(1, fixture.dialogs.closed);
    }

    @Test
    public void navigationSearchCancelAndDisconnectRetireTheCorrectState() {
        var fixture = new Fixture();
        AtomicInteger closed = new AtomicInteger();
        var session = fixture.ui.open(fixture.player, ignored -> frame());
        fixture.flush();
        session.navigate(new VexUIView() {
            @Override
            public VexUIFrame render(final VexUISession viewer) {
                return frame();
            }

            @Override
            public void closed() {
                closed.incrementAndGet();
            }
        });
        fixture.flush();
        session.back();
        fixture.flush();
        assertEquals(1, closed.get());
        List<String> queries = new ArrayList<>();
        var label = Component.text("Search");
        session.search(new VexUISearch(label, label, label, label, "", queries::add));
        fixture.flush();
        fixture.coordinator.dispatch(fixture.player, fixture.dialogs.searchSubmit, "potato");
        fixture.flush();
        assertEquals(List.of("potato"), queries);
        assertTrue(fixture.sounds.isEmpty());
        session.search(new VexUISearch(label, label, label, label, "", queries::add));
        fixture.flush();
        fixture.coordinator.dispatch(fixture.player, fixture.dialogs.searchCancel, "discard");
        fixture.flush();
        assertEquals(List.of("potato"), queries);
        fixture.coordinator.disconnected(fixture.player.getUniqueId());
        fixture.flush();
        assertTrue(session.isClosed());
        assertEquals(0, fixture.dialogs.closed);
    }

    @Test
    public void ownerSoundChangesApplyToAlreadyOpenSessions() {
        var fixture = new Fixture();
        AtomicInteger clicks = new AtomicInteger();
        fixture.ui.setClickSound(VexUIClickSound.disabled());
        fixture.ui.open(fixture.player, view(clicks));
        fixture.flush();
        fixture.click();
        assertTrue(fixture.sounds.isEmpty());
        var custom = new VexUIClickSound(true, Key.key("minecraft:block.note_block.hat"), 0.2F, 1.5F);
        fixture.ui.setClickSound(custom);
        fixture.click();
        assertEquals(List.of(custom.asSound()), fixture.sounds);
        fixture.ui.setClickSound(VexUIClickSound.disabled());
        fixture.click();
        assertEquals(1, fixture.sounds.size());
        assertEquals(3, clicks.get());
    }

    @Test
    public void frameAndButtonOverridesRespectInheritanceAndDisabledButtonsStaySilent() {
        var fixture = new Fixture();
        AtomicReference<VexUIClickSound> menuSound = new AtomicReference<>();
        AtomicReference<VexUIClickSound> buttonSound = new AtomicReference<>();
        AtomicReference<Boolean> enabled = new AtomicReference<>(true);
        AtomicInteger clicks = new AtomicInteger();
        fixture.ui.setClickSound(VexUIClickSound.disabled());
        var session = fixture.ui.open(fixture.player, ignored -> new VexUIFrame(
            Component.text("Test"), Component.text("Close"), 150,
            new VexUIButton(VexUISize.content(), new VexUIText(Component.text("Test")),
                VexUITheme.BUTTON, enabled.get(), "test", Component.empty())
                .withClickSound(buttonSound.get()),
            Map.of("test", viewer -> clicks.incrementAndGet())
        ).withClickSound(menuSound.get()));
        fixture.flush();
        // A frame-only sound change must take effect even when the unchanged render skips the packet.
        menuSound.set(VexUIClickSound.defaults());
        session.refresh();
        fixture.flush();
        assertEquals(1, fixture.dialogs.shown.size());
        fixture.click();
        assertEquals(List.of(VexUIClickSound.defaults().asSound()), fixture.sounds);
        buttonSound.set(VexUIClickSound.disabled());
        session.refresh();
        fixture.flush();
        fixture.click();
        assertEquals(1, fixture.sounds.size());
        menuSound.set(VexUIClickSound.disabled());
        var custom = new VexUIClickSound(true, Key.key("example:button"), 0.3F, 1.6F);
        buttonSound.set(custom);
        session.refresh();
        fixture.flush();
        fixture.click();
        assertEquals(custom.asSound(), fixture.sounds.getLast());
        Key stale = action(fixture.dialogs.shown.getLast().body());
        enabled.set(false);
        session.refresh();
        fixture.flush();
        assertNull(action(fixture.dialogs.shown.getLast().body()));
        fixture.coordinator.dispatch(fixture.player, stale, null);
        fixture.flush();
        assertEquals(2, fixture.sounds.size());
        assertEquals(3, clicks.get());
    }

    @Test
    public void disabledPluginClosesSessionsAndOwnedServicesWithoutScheduling() {
        for (boolean closeSessionFirst : List.of(false, true)) {
            var enabled = new AtomicBoolean(true);
            var fixture = new Fixture(pluginOwner(enabled));
            var closed = new AtomicInteger();
            var cleanup = new AtomicInteger();
            var session = fixture.ui.open(fixture.player, new VexUIView() {
                @Override
                public VexUIFrame render(final VexUISession viewer) {
                    viewer.scope().onClose(cleanup::incrementAndGet);
                    return frame();
                }

                @Override
                public void closed() {
                    closed.incrementAndGet();
                }
            });
            fixture.flush();
            session.refresh();
            enabled.set(false);
            if (closeSessionFirst) {
                session.close();
            }
            fixture.services.unregisterOwnedServices();
            fixture.flush();
            session.close();
            assertTrue(session.isClosed());
            assertEquals(1, closed.get());
            assertEquals(1, cleanup.get());
            assertFalse(fixture.coordinator.occupied(fixture.player.getUniqueId()));
            assertEquals(0, fixture.scheduler.queuedTaskCount());
            assertEquals(0, fixture.dialogs.closed);
        }
    }

    @Test
    public void pluginDisabledDuringCloseSchedulingStillRetiresTheSession() {
        var enabled = new AtomicBoolean(true);
        var fixture = new Fixture(pluginOwner(enabled));
        var closed = new AtomicInteger();
        var session = fixture.ui.open(fixture.player, new VexUIView() {
            @Override
            public VexUIFrame render(final VexUISession viewer) {
                return frame();
            }

            @Override
            public void closed() {
                closed.incrementAndGet();
            }
        });
        fixture.flush();
        fixture.scheduler.beforeNextTask = () -> enabled.set(false);
        session.close();
        fixture.services.unregisterOwnedServices();
        fixture.flush();
        assertTrue(session.isClosed());
        assertEquals(1, closed.get());
        assertFalse(fixture.coordinator.occupied(fixture.player.getUniqueId()));
        assertEquals(0, fixture.dialogs.closed);
    }

    @Test
    public void lateClosePacketCannotCloseAReplacementWithAnotherOwner() {
        var fixture = new Fixture();
        var first = fixture.ui.open(fixture.player, ignored -> frame());
        fixture.flush();
        first.close();
        var plugin = fixture.services.scoped(() -> "plugin");
        VexUIRegistration.owner(plugin);
        plugin.registerQueuedServices();
        var second = plugin.require(VexUIService.class).open(fixture.player, ignored -> frame());
        fixture.flush();
        assertEquals(0, fixture.dialogs.closed);
        assertSame(second, plugin.require(VexUIService.class).find(fixture.player).orElseThrow());
    }

    private VexUIView view(final AtomicInteger clicks) {
        return ignored -> new VexUIFrame(Component.text("Test"), Component.text("Close"), 150,
            VexUIButton.text(Component.text("Buy"), "buy"), Map.of("buy", session -> clicks.incrementAndGet()));
    }

    private static ServiceOwner pluginOwner(final AtomicBoolean enabled) {
        return (ServiceOwner) Proxy.newProxyInstance(Plugin.class.getClassLoader(),
            new Class<?>[]{Plugin.class, ServiceOwner.class}, (proxy, method, args) -> switch (method.getName()) {
                case "getServiceOwnerName", "getName", "toString" -> "plugin";
                case "isEnabled" -> enabled.get();
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> null;
            });
    }

    private static VexUIFrame frame() {
        return new VexUIFrame(Component.text("Test"), Component.text("Close"), 150,
            VexUIButton.text(Component.text("Test"), "test"), Map.of("test", ignored -> { }));
    }

    private static Key action(final Component value) {
        var click = value.clickEvent();
        if (click != null && click.payload() instanceof ClickEvent.Payload.Custom custom) {
            return custom.key();
        }
        for (var child : value.children()) {
            Key found = action(child);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    static final class Fixture {
        final VexServiceRegistry services;
        final VexUITestScheduleService scheduler;
        final VexUITestDialogService dialogs;
        final VexUIService ui;
        final VexUICoordinatorService coordinator;
        final Player player;
        final List<Sound> sounds = new ArrayList<>();

        Fixture() {
            this(() -> "core");
        }

        Fixture(final ServiceOwner owner) {
            services = new DefaultServiceRegistry().scoped(owner);
            services.register(ScheduleService.class, VexUITestScheduleService.class);
            services.register(VexUICoordinatorService.class, VexUISessionCoordinator.class);
            services.register(VexUIDialogService.class, VexUITestDialogService.class);
            VexUIRegistration.owner(services);
            services.registerQueuedServices();
            scheduler = (VexUITestScheduleService) services.require(ScheduleService.class);
            dialogs = (VexUITestDialogService) services.require(VexUIDialogService.class);
            ui = services.require(VexUIService.class);
            coordinator = services.require(VexUICoordinatorService.class);
            UUID identity = UUID.randomUUID();
            player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> identity;
                    case "getWorld" -> Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
                        (world, getter, arguments) -> getter.getName().equals("getGameTime") ? 100L : null);
                    case "isOnline" -> true;
                    case "hashCode" -> identity.hashCode();
                    case "equals" -> proxy == args[0];
                    case "toString" -> identity.toString();
                    case "playSound" -> {
                        sounds.add((Sound) args[0]);
                        yield null;
                    }
                    default -> null;
                });
        }

        void click() {
            coordinator.dispatch(player, action(dialogs.shown.getLast().body()), null);
            flush();
        }

        void flush() {
            scheduler.flush();
        }

        void invoke(final VexUISession session, final String action) {
            var handler = dialogs.frames.getLast().actions().get(action);
            if (handler == null) {
                throw new AssertionError("Missing action " + action);
            }
            session.update(() -> handler.execute(session));
            flush();
        }
    }
}
