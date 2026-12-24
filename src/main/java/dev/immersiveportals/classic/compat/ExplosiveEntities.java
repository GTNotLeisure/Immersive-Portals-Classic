package dev.immersiveportals.classic.compat;

import java.util.Objects;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityTNTPrimed;

import com.arc.bloodarsenal.common.entity.EntityBloodTNT;

import appeng.entity.EntityTinyTNTPrimed;
import chylex.hee.entity.block.EntityBlockEnhancedTNTPrimed;
import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalExplosive;
import dev.immersiveportals.classic.mixins.early.MixinPortalTnt;
import dev.immersiveportals.classic.mixins.late.AccessorPortalBloodTnt;
import dev.immersiveportals.classic.mixins.late.AccessorPortalDynamite;
import dev.immersiveportals.classic.mixins.late.AccessorPortalEnhancedTnt;
import dev.immersiveportals.classic.mixins.late.AccessorPortalMiningCharge;
import dev.immersiveportals.classic.travel.PortalProjectiles;
import gtPlusPlus.core.entity.EntityPrimedMiningExplosive;
import ic2.core.block.EntityDynamite;
import ic2.core.block.EntityIC2Explosive;
import ic2.core.block.EntityItnt;
import ic2.core.block.EntityNuke;
import ic2.core.block.EntityStickyDynamite;

public class ExplosiveEntities {

    public static final String MINING_VERSION = "5.09.54.277";
    public static final String BLOOD_VERSION = "1.5.12";
    public static final String ENHANCED_VERSION = "1.12.32-GTNH";
    public static final String IC2_VERSION = "2.2.828-experimental";

    private ExplosiveEntities() {}

    public static void register() {
        bind(Mods.GTPlusPlus, Mods.GTPlusPlus.isVersion(MINING_VERSION), "miscutils.MiningCharge");
        bind(Mods.BloodArsenal, Mods.BloodArsenal.isVersion(BLOOD_VERSION), "bloodTNT");
        bind(Mods.AppliedEnergistics, Mods.aeSupported(), "appliedenergistics2.EntityTinyTNTPrimed");
        bind(
            Mods.HardcoreEnderExpansion,
            Mods.HardcoreEnderExpansion.isVersion(ENHANCED_VERSION),
            "HardcoreEnderExpansion.EnhancedTNT");
        bind(
            Mods.IndustrialCraft,
            Mods.IndustrialCraft.isVersion(IC2_VERSION),
            "IC2.Itnt",
            "IC2.Nuke",
            "IC2.Dynamite",
            "IC2.StickyDynamite");
    }

    private static void bind(Mods mod, boolean supported, String... names) {
        if (!mod.isModLoaded()) return;
        // Unknown layouts must not fall through to ordinary NBT transfer and lose live explosive state.
        for (String name : names) {
            Class<? extends Entity> type = EntityList.stringToClassMapping.get(name);
            if (type != null) PortalProjectiles.requireProvider(type);
        }
        if (!supported) return;
        try {
            switch (mod) {
                case GTPlusPlus -> mining();
                case BloodArsenal -> blood();
                case AppliedEnergistics -> tiny();
                case HardcoreEnderExpansion -> enhanced();
                case IndustrialCraft -> industrial();
                default -> throw new IllegalArgumentException(mod.getID());
            }
        } catch (RuntimeException | LinkageError incompatible) {
            ImmersivePortals.LOG.warn("Could not register portal explosives for {}", mod.getID(), incompatible);
        }
    }

    @Optional.Method(modid = Mods.Id.GT_PLUS_PLUS)
    private static void mining() {
        PortalExplosive.register(EntityPrimedMiningExplosive.class, new MiningCharge());
    }

    @Optional.Method(modid = Mods.Id.BLOOD_ARSENAL)
    private static void blood() {
        PortalExplosive.register(EntityBloodTNT.class, new BloodTnt());
    }

    @Optional.Method(modid = Mods.Id.AE2)
    private static void tiny() {
        PortalExplosive.register(EntityTinyTNTPrimed.class, new Primed());
    }

    @Optional.Method(modid = Mods.Id.HARDCORE_ENDER_EXPANSION)
    private static void enhanced() {
        PortalExplosive.register(EntityBlockEnhancedTNTPrimed.class, new Enhanced());
    }

    @Optional.Method(modid = Mods.Id.INDUSTRIAL_CRAFT)
    private static void industrial() {
        var charges = new Industrial();
        PortalExplosive.register(EntityItnt.class, charges);
        PortalExplosive.register(EntityNuke.class, charges);
        var dynamite = new Dynamite();
        PortalExplosive.register(EntityDynamite.class, dynamite);
        PortalExplosive.register(EntityStickyDynamite.class, dynamite);
    }

    private static class Primed implements PortalExplosive<EntityTNTPrimed> {

        @Override
        public boolean copy(EntityTNTPrimed source, EntityTNTPrimed target) {
            // PortalProjectiles already restores and checks the full vanilla fuse.
            return true;
        }

        @Override
        public boolean matches(EntityTNTPrimed source, EntityTNTPrimed target) {
            return true;
        }

        @Override
        public EntityLivingBase igniter(EntityTNTPrimed entity) {
            return entity.getTntPlacedBy();
        }

        @Override
        public void setIgniter(EntityTNTPrimed entity, EntityLivingBase igniter) {
            ((MixinPortalTnt) entity).ipclassic$setIgniter(igniter);
        }
    }

    private static class MiningCharge extends Primed {

        @Override
        public void setIgniter(EntityTNTPrimed entity, EntityLivingBase igniter) {
            ((AccessorPortalMiningCharge) entity).ipclassic$setMiningIgniter(igniter);
        }
    }

    private static class BloodTnt extends Primed {

        @Override
        public void setIgniter(EntityTNTPrimed entity, EntityLivingBase igniter) {
            ((AccessorPortalBloodTnt) entity).ipclassic$setBloodIgniter(igniter);
        }
    }

    private static class Enhanced extends Primed {

        @Override
        public boolean copy(EntityTNTPrimed source, EntityTNTPrimed target) {
            // NBT restores the enhancement list. The client also reads the no-clip flag from the watcher.
            var from = source.getDataWatcher();
            if (from.getWatchableObjectByte(17) != 0) return false;
            ((AccessorPortalEnhancedTnt) target)
                .ipclassic$enteredWall(((AccessorPortalEnhancedTnt) source).ipclassic$enteredWall());
            target.noClip = source.noClip;
            target.getDataWatcher()
                .updateObject(16, from.getWatchableObjectByte(16));
            target.getDataWatcher()
                .updateObject(18, from.getWatchableObjectString(18));
            return true;
        }

        @Override
        public boolean matches(EntityTNTPrimed source, EntityTNTPrimed target) {
            var a = (AccessorPortalEnhancedTnt) source;
            var b = (AccessorPortalEnhancedTnt) target;
            var from = source.getDataWatcher();
            var to = target.getDataWatcher();
            return source.noClip == target.noClip && a.ipclassic$enteredWall() == b.ipclassic$enteredWall()
                && from.getWatchableObjectByte(17) == 0
                && to.getWatchableObjectByte(17) == 0
                && from.getWatchableObjectByte(16) == to.getWatchableObjectByte(16)
                && from.getWatchableObjectString(18)
                    .equals(to.getWatchableObjectString(18))
                && a.ipclassic$enhancements() != b.ipclassic$enhancements()
                && Objects.equals(a.ipclassic$enhancements(), b.ipclassic$enhancements());
        }
    }

    private static class Industrial implements PortalExplosive<EntityIC2Explosive> {

        @Override
        public boolean copy(EntityIC2Explosive source, EntityIC2Explosive target) {
            target.fuse = source.fuse;
            target.explosivePower = source.explosivePower;
            target.radiationRange = source.radiationRange;
            target.dropRate = source.dropRate;
            target.damageVsEntitys = source.damageVsEntitys;
            target.renderBlock = source.renderBlock;
            target.damageSource = source.damageSource;
            return true;
        }

        @Override
        public boolean matches(EntityIC2Explosive source, EntityIC2Explosive target) {
            return source.fuse == target.fuse && source.explosivePower == target.explosivePower
                && source.radiationRange == target.radiationRange
                && source.dropRate == target.dropRate
                && source.damageVsEntitys == target.damageVsEntitys
                && source.renderBlock == target.renderBlock
                && source.damageSource == target.damageSource;
        }

        @Override
        public EntityLivingBase igniter(EntityIC2Explosive entity) {
            return entity.igniter;
        }

        @Override
        public void setIgniter(EntityIC2Explosive entity, EntityLivingBase igniter) {
            entity.igniter = igniter;
        }
    }

    private static class Dynamite implements PortalExplosive<EntityDynamite> {

        @Override
        public boolean copy(EntityDynamite source, EntityDynamite target) {
            // An embedded charge belongs to its original block coordinates.
            var from = (AccessorPortalDynamite) source;
            if (from.ipclassic$embedded()) return false;
            ((AccessorPortalDynamite) target).ipclassic$groundTicks(from.ipclassic$groundTicks());
            target.fuse = source.fuse;
            target.sticky = source.sticky;
            return true;
        }

        @Override
        public boolean matches(EntityDynamite source, EntityDynamite target) {
            var from = (AccessorPortalDynamite) source;
            var to = (AccessorPortalDynamite) target;
            return !from.ipclassic$embedded() && !to.ipclassic$embedded()
                && from.ipclassic$groundTicks() == to.ipclassic$groundTicks()
                && source.fuse == target.fuse
                && source.sticky == target.sticky;
        }

        @Override
        public EntityLivingBase igniter(EntityDynamite entity) {
            return entity.owner;
        }

        @Override
        public void setIgniter(EntityDynamite entity, EntityLivingBase igniter) {
            entity.owner = igniter;
        }
    }
}
