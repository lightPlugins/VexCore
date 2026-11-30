package dev.vexsoft.core.paper.packets.service.display;

import dev.vexsoft.core.api.service.registry.Dependencies;
import dev.vexsoft.core.api.service.registry.ServiceOwner;
import dev.vexsoft.core.api.service.registry.VexServiceRegistry;
import dev.vexsoft.core.paper.packets.display.FakeDisplayHandle;
import dev.vexsoft.core.paper.packets.display.FakePassengerMount;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/** Updates viewer-side passenger relationships through the active display packet adapter. */
@Dependencies(DisplayPacketAdapterService.class)
public final class VexDisplayPassengerPacketService implements DisplayPassengerPacketService {

    private final ServiceOwner owner;
    private final DisplayPacketAdapterService adapter;
    private final Map<String, List<FakePassengerMount>> mounts = new ConcurrentHashMap<>();

    public VexDisplayPassengerPacketService(final VexServiceRegistry services) {
        this.owner = services.getOwner();
        this.adapter = services.require(DisplayPacketAdapterService.class);
    }

    @Override
    public void setFakePassengersWithOffset(
        final Player viewer,
        final Entity vehicle,
        final List<FakePassengerMount> passengers
    ) {
        List<FakePassengerMount> checked = List.copyOf(passengers);

        checked.forEach(passenger -> applyOffset(viewer, passenger));
        if (checked.isEmpty()) {
            mounts.remove(key(viewer, vehicle.getEntityId()));
        } else {
            mounts.put(key(viewer, vehicle.getEntityId()), checked);
        }
        sendMounts(viewer, vehicle, checked);
    }

    @Override
    public void setFakePassengersWithOffset(
        final Player viewer,
        final int vehicleEntityId,
        final List<FakePassengerMount> passengers
    ) {
        List<FakePassengerMount> checked = List.copyOf(passengers);

        checked.forEach(passenger -> applyOffset(viewer, passenger));
        if (checked.isEmpty()) {
            mounts.remove(key(viewer, vehicleEntityId));
        } else {
            mounts.put(key(viewer, vehicleEntityId), checked);
        }
        sendMounts(viewer, vehicleEntityId, checked);
    }

    @Override
    public void addFakePassenger(final Player viewer, final Entity vehicle, final FakePassengerMount passenger) {
        String key = key(viewer, vehicle.getEntityId());
        List<FakePassengerMount> updated = new ArrayList<>(mounts.getOrDefault(key, List.of()));

        updated.removeIf(existing -> existing.getHandle().equals(passenger.getHandle()));
        updated.add(passenger);
        setFakePassengersWithOffset(viewer, vehicle, updated);
    }

    @Override
    public void addFakePassenger(final Player viewer, final int vehicleEntityId, final FakePassengerMount passenger) {
        String key = key(viewer, vehicleEntityId);
        List<FakePassengerMount> updated = new ArrayList<>(mounts.getOrDefault(key, List.of()));

        updated.removeIf(existing -> existing.getHandle().equals(passenger.getHandle()));
        updated.add(passenger);
        setFakePassengersWithOffset(viewer, vehicleEntityId, updated);
    }

    @Override
    public void removeFakePassenger(final Player viewer, final Entity vehicle, final FakeDisplayHandle passenger) {
        String key = key(viewer, vehicle.getEntityId());
        List<FakePassengerMount> updated = new ArrayList<>(mounts.getOrDefault(key, List.of()));

        updated.removeIf(existing -> existing.getHandle().equals(passenger));
        setFakePassengersWithOffset(viewer, vehicle, updated);
    }

    @Override
    public void removeFakePassenger(final Player viewer, final int vehicleEntityId, final FakeDisplayHandle passenger) {
        String key = key(viewer, vehicleEntityId);
        List<FakePassengerMount> updated = new ArrayList<>(mounts.getOrDefault(key, List.of()));

        updated.removeIf(existing -> existing.getHandle().equals(passenger));
        setFakePassengersWithOffset(viewer, vehicleEntityId, updated);
    }

    @Override
    public void clearFakePassengers(final Player viewer, final Entity vehicle) {
        mounts.remove(key(viewer, vehicle.getEntityId()));
        adapter.setPassengers(
            viewer,
            vehicle.getEntityId(),
            vehicle.getPassengers().stream().map(Entity::getEntityId).toList()
        );
    }

    @Override
    public void clearFakePassengers(final Player viewer, final int vehicleEntityId) {
        mounts.remove(key(viewer, vehicleEntityId));
        adapter.setPassengers(viewer, vehicleEntityId, List.of());
    }

    private void sendMounts(final Player viewer, final int vehicleEntityId, final List<FakePassengerMount> passengers) {
        adapter.setPassengers(
            viewer,
            vehicleEntityId,
            passengers.stream().map(FakePassengerMount::getHandle).map(FakeDisplayHandle::getEntityId).toList()
        );
    }

    private void sendMounts(final Player viewer, final Entity vehicle, final List<FakePassengerMount> passengers) {
        List<Integer> passengerIds = new ArrayList<>();

        vehicle.getPassengers().stream().map(Entity::getEntityId).forEach(passengerIds::add);
        passengers.stream()
            .map(FakePassengerMount::getHandle)
            .map(FakeDisplayHandle::getEntityId)
            .forEach(passengerIds::add);
        adapter.setPassengers(viewer, vehicle.getEntityId(), passengerIds);
    }

    private void applyOffset(final Player viewer, final FakePassengerMount passenger) {
        FakeDisplayHandle handle = passenger.getHandle();

        if (!handle.getOwner().equals(owner)) {
            throw new IllegalArgumentException("Passenger display belongs to another plugin");
        }

        adapter.setTranslation(viewer, handle, passenger.getOffsetX(), passenger.getOffsetY(), passenger.getOffsetZ());
    }

    private static String key(final Player viewer, final int vehicleEntityId) {
        return viewer.getUniqueId() + ":" + vehicleEntityId;
    }
}
