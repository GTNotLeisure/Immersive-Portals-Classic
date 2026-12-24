package dev.immersiveportals.classic.compat;

import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.travel.PortalCargo;
import ganymedes01.etfuturum.entities.EntityNewBoat;
import ganymedes01.etfuturum.entities.EntityNewBoatSeat;

public class EfrBoats {

    private static final boolean AVAILABLE = Mods.etFuturumBlocks();

    private EfrBoats() {}

    public static boolean available() {
        return AVAILABLE;
    }

    public static boolean unsupported(String name) {
        return !AVAILABLE && ("etfuturum.new_boat".equals(name) || "etfuturum.chest_boat".equals(name)
            || "etfuturum.new_boat_seat".equals(name));
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static boolean boat(Entity entity) {
        return entity instanceof EntityNewBoat;
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static boolean seat(Entity entity) {
        return entity instanceof EntityNewBoatSeat;
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static void clearInterpolation(Entity entity) {
        if (entity instanceof EntityNewBoat boat) boat.lerpSteps = 0;
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static Entity passengerSeat(Entity entity) {
        return entity instanceof EntityNewBoat boat && boat.hasSeat() ? boat.getSeat() : null;
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static Entity hull(Entity entity) {
        return entity instanceof EntityNewBoatSeat seat ? seat.getBoat() : null;
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static String material(Entity entity) {
        var boat = (EntityNewBoat) entity;
        return boat.getResourceLocation()
            .getResourceDomain() + ":"
            + boat.getBoatType();
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static void applyMaterial(Entity entity, String material) {
        int split = material.indexOf(':');
        if (split > 0 && entity instanceof EntityNewBoat boat)
            boat.setBoatType(material.substring(0, split), material.substring(split + 1));
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static void attach(Entity vehicle, Entity passengerSeat) {
        var boat = (EntityNewBoat) vehicle;
        var seat = (EntityNewBoatSeat) passengerSeat;
        seat.setBoat(boat);
        boat.setSeat(seat);
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    public static void copyHull(Entity original, Entity target) {
        // The seat is copied and joined independently. Reading it twice queues a second seat on the hull.
        var data = new NBTTagCompound();
        original.writeToNBT(data);
        data = PortalCargo.detached(target, data);
        data.removeTag("Seat");
        target.readFromNBT(data);
        ((EntityNewBoat) target).setBoatName(((EntityNewBoat) original).getBoatName());
    }
}
