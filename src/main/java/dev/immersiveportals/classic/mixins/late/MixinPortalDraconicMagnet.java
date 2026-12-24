package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.brandon3055.draconicevolution.common.CommonProxy;
import com.brandon3055.draconicevolution.common.items.tools.Magnet;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.travel.PortalMagnet;

@Mixin(value = Magnet.class, remap = false)
public abstract class MixinPortalDraconicMagnet {

    @WrapOperation(
        method = { "onUpdate", "func_77663_a" },
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getEntitiesWithinAABB(Ljava/lang/Class;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"),
        require = 2)
    private List<?> ipclassic$nearby(World world, Class<?> type, AxisAlignedBB box, Operation<List<?>> original,
        @Local(argsOnly = true) ItemStack tool, @Local(argsOnly = true) Entity holder,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var local = original.call(world, type, box);
        if (!(holder instanceof EntityPlayerMP player) || world.isRemote) return local;
        var magnet = PortalMagnet.project(player, type, box, tool, local, true);
        if (magnet == null) return local;
        if (type == EntityXPOrb.class) {
            magnet.collectAll(true, entity -> true, hit -> PortalMagnet.carried(hit) && Magnet.isEnabled(tool));
            return local;
        }
        if (type != EntityItem.class) return local;
        active.set(magnet);
        // Keep the native AE2 exclusion, inhibitor checks, blacklists and self-pickup profile.
        return magnet.entries();
    }

    @WrapOperation(
        method = { "onUpdate", "func_77663_a" },
        at = @At(
            value = "INVOKE",
            target = "Lcom/brandon3055/draconicevolution/common/CommonProxy;isBlockedByInhibitor(Lnet/minecraft/world/World;Lnet/minecraft/entity/item/EntityItem;)Z"),
        require = 1)
    private boolean ipclassic$inhibitor(CommonProxy proxy, World world, EntityItem item, Operation<Boolean> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active, @Share("ipclassic$remote") LocalRef<World> remote) {
        var path = PortalMagnet.route(active.get(), item);
        remote.set(path == null ? null : path.world());
        return path != null && !path.current() || original.call(proxy, path == null ? world : path.world(), item);
    }

    @WrapOperation(
        method = { "onUpdate", "func_77663_a" },
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getBlock(III)Lnet/minecraft/block/Block;"),
        require = 1)
    private Block ipclassic$block(World world, int x, int y, int z, Operation<Block> original,
        @Share("ipclassic$remote") LocalRef<World> remote) {
        var target = remote.get();
        return original.call(target == null ? world : target, x, y, z);
    }

    @WrapOperation(
        method = { "onUpdate", "func_77663_a" },
        at = @At(value = "INVOKE", remap = true, target = "Lnet/minecraft/world/World;getBlockMetadata(III)I"),
        require = 1)
    private int ipclassic$meta(World world, int x, int y, int z, Operation<Integer> original,
        @Share("ipclassic$remote") LocalRef<World> remote) {
        var target = remote.get();
        return original.call(target == null ? world : target, x, y, z);
    }

    @WrapOperation(
        method = { "onUpdate", "func_77663_a" },
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getClosestPlayerToEntity(Lnet/minecraft/entity/Entity;D)Lnet/minecraft/entity/player/EntityPlayer;"),
        require = 1)
    private EntityPlayer ipclassic$nearest(World world, Entity item, double range, Operation<EntityPlayer> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var path = PortalMagnet.route(active.get(), item);
        if (path == null) return original.call(world, item, range);
        return path.current() ? path.search()
            .player() : null;
    }

    @WrapWithCondition(
        method = { "onUpdate", "func_77663_a" },
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/item/EntityItem;delayBeforeCanPickup:I",
            opcode = Opcodes.PUTFIELD),
        require = 1)
    private boolean ipclassic$keepDelay(EntityItem item, int delay,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        return PortalMagnet.route(active.get(), item) == null;
    }

    @WrapWithCondition(
        method = { "onUpdate", "func_77663_a" },
        at = {
            @At(
                value = "FIELD",
                remap = true,
                target = "Lnet/minecraft/entity/item/EntityItem;motionX:D",
                opcode = Opcodes.PUTFIELD),
            @At(
                value = "FIELD",
                remap = true,
                target = "Lnet/minecraft/entity/item/EntityItem;motionY:D",
                opcode = Opcodes.PUTFIELD),
            @At(
                value = "FIELD",
                remap = true,
                target = "Lnet/minecraft/entity/item/EntityItem;motionZ:D",
                opcode = Opcodes.PUTFIELD) },
        require = 3)
    private boolean ipclassic$keepMotion(EntityItem item, double speed,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        return PortalMagnet.route(active.get(), item) == null;
    }

    @WrapOperation(
        method = { "onUpdate", "func_77663_a" },
        at = @At(value = "INVOKE", remap = true, target = "Lnet/minecraft/entity/item/EntityItem;setPosition(DDD)V"),
        require = 1)
    private void ipclassic$collect(EntityItem item, double x, double y, double z, Operation<Void> original,
        @Share("ipclassic$magnet") LocalRef<PortalMagnet> active) {
        var path = PortalMagnet.route(active.get(), item);
        if (path == null) original.call(item, x, y, z);
        else PortalMagnet.collect(
            path,
            hit -> PortalMagnet.carried(hit) && Magnet.isEnabled(
                hit.search()
                    .tool()));
    }
}
