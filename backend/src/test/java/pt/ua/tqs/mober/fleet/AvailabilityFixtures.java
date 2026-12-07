package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;

/** Fixtures de teste para estados que dependem de telemetria e outros fluxos. */
public final class AvailabilityFixtures {
    private AvailabilityFixtures() {}
    public static Hub hub(String name, BigDecimal lat, BigDecimal lon, int capacity, boolean active) {
        Hub hub = new Hub("availability-" + name, name, lat, lon, capacity);
        if (!active) hub.deactivate();
        return hub;
    }
    public static Bicycle bike(String id, Hub hub, BicycleStatus status, BigDecimal battery, boolean fault) {
        Bicycle bike = new Bicycle(id, hub);
        bike.setStatus(status);
        bike.setBatteryPercent(battery);
        bike.setFaultBlocked(fault);
        return bike;
    }
}
