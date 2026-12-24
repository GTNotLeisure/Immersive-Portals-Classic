package dev.immersiveportals.classic.travel;

import net.minecraft.block.BlockRailBase;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityMinecartFurnace;
import net.minecraft.entity.item.EntityMinecartHopper;
import net.minecraft.util.MathHelper;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.mixins.early.AccessorPortalBoat;
import dev.immersiveportals.classic.mixins.early.AccessorPortalFurnaceCart;
import dev.immersiveportals.classic.mixins.early.AccessorPortalHopperCart;
import dev.immersiveportals.classic.mixins.early.AccessorPortalMinecart;
import dev.immersiveportals.classic.mixins.early.AccessorPortalTntCart;

public class PortalVehicles {

    private PortalVehicles() {}

    public static boolean onRail(EntityMinecart cart) {
        if (!cart.canUseRail()) return false;
        int x = MathHelper.floor_double(cart.posX);
        int y = MathHelper.floor_double(cart.posY);
        int z = MathHelper.floor_double(cart.posZ);
        return BlockRailBase.func_150049_b_(cart.worldObj, x, y - 1, z)
            || BlockRailBase.func_150049_b_(cart.worldObj, x, y, z);
    }

    public static void transfer(Entity source, Entity target, PortalSnapshot portal) {
        if (source != target) {
            if (source instanceof EntityBoat boat && target instanceof EntityBoat moved) {
                moved.setTimeSinceHit(boat.getTimeSinceHit());
                moved.setForwardDirection(boat.getForwardDirection());
                moved.setDamageTaken(boat.getDamageTaken());
                ((AccessorPortalBoat) moved)
                    .ipclassic$setSpeedMultiplier(((AccessorPortalBoat) boat).ipclassic$getSpeedMultiplier());
            }
            if (source instanceof EntityMinecart cart && target instanceof EntityMinecart moved) {
                moved.setDamage(cart.getDamage());
                moved.setRollingDirection(cart.getRollingDirection());
                moved.setRollingAmplitude(cart.getRollingAmplitude());
                moved.setCanUseRail(cart.canUseRail());
                moved.setCurrentCartSpeedCapOnRail(cart.getCurrentCartSpeedCapOnRail());
                moved.setMaxSpeedAirLateral(cart.getMaxSpeedAirLateral());
                moved.setMaxSpeedAirVertical(cart.getMaxSpeedAirVertical());
                moved.setDragAir(cart.getDragAir());
                ((AccessorPortalMinecart) moved)
                    .ipclassic$setReverse(((AccessorPortalMinecart) cart).ipclassic$getReverse());
            }
            if (source instanceof EntityMinecartHopper hopper && target instanceof EntityMinecartHopper moved)
                moved.setBlocked(hopper.getBlocked());
            if (source instanceof AccessorPortalFurnaceCart furnace
                && target instanceof AccessorPortalFurnaceCart moved) {
                // NBT writes Fuel as a signed short, even though the live field is an int.
                moved.ipclassic$setFuel(furnace.ipclassic$getFuel());
                moved.ipclassic$setPowered(furnace.ipclassic$isPowered());
            }
        }
        if (source instanceof EntityMinecartFurnace furnace && target instanceof EntityMinecartFurnace moved) {
            // Propulsion always acts along the track's horizontal heading, also for in-place turns.
            var push = push(furnace, portal);
            moved.pushX = push.x();
            moved.pushZ = push.z();
        }
    }

    private static Vec3D push(EntityMinecartFurnace furnace, PortalSnapshot portal) {
        var heading = portal.warp()
            .applyDirection(new Vec3D(furnace.pushX, 0, furnace.pushZ));
        return heading.x() * heading.x() + heading.z() * heading.z() < 1e-24 ? Vec3D.ZERO : heading;
    }

    public static boolean matches(Entity source, Entity target, PortalSnapshot portal) {
        if (source instanceof EntityBoat boat && target instanceof EntityBoat moved) {
            return boat.getTimeSinceHit() == moved.getTimeSinceHit()
                && boat.getForwardDirection() == moved.getForwardDirection()
                && boat.getDamageTaken() == moved.getDamageTaken()
                && ((AccessorPortalBoat) boat).ipclassic$getSpeedMultiplier()
                    == ((AccessorPortalBoat) moved).ipclassic$getSpeedMultiplier();
        }
        if (!(source instanceof EntityMinecart cart)) return true;
        if (!(target instanceof EntityMinecart moved) || cart.getDamage() != moved.getDamage()
            || cart.getRollingDirection() != moved.getRollingDirection()
            || cart.getRollingAmplitude() != moved.getRollingAmplitude()
            || cart.canUseRail() != moved.canUseRail()
            || cart.getCurrentCartSpeedCapOnRail() != moved.getCurrentCartSpeedCapOnRail()
            || cart.getMaxSpeedAirLateral() != moved.getMaxSpeedAirLateral()
            || cart.getMaxSpeedAirVertical() != moved.getMaxSpeedAirVertical()
            || cart.getDragAir() != moved.getDragAir()
            || ((AccessorPortalMinecart) cart).ipclassic$getReverse()
                != ((AccessorPortalMinecart) moved).ipclassic$getReverse())
            return false;
        if (cart instanceof EntityMinecartFurnace furnace && moved instanceof EntityMinecartFurnace copy) {
            var push = push(furnace, portal);
            var before = (AccessorPortalFurnaceCart) furnace;
            var after = (AccessorPortalFurnaceCart) copy;
            return push.isFinite() && push.x() == copy.pushX
                && push.z() == copy.pushZ
                && before.ipclassic$getFuel() == after.ipclassic$getFuel()
                && before.ipclassic$isPowered() == after.ipclassic$isPowered();
        }
        if (cart instanceof EntityMinecartHopper hopper && moved instanceof EntityMinecartHopper copy) {
            return hopper.getBlocked() == copy.getBlocked()
                && ((AccessorPortalHopperCart) hopper).ipclassic$getTransferTicker()
                    == ((AccessorPortalHopperCart) copy).ipclassic$getTransferTicker();
        }
        return !(cart instanceof AccessorPortalTntCart tnt)
            || moved instanceof AccessorPortalTntCart copy && tnt.ipclassic$getFuse() == copy.ipclassic$getFuse();
    }
}
