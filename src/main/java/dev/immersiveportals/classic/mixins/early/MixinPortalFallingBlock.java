package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.travel.PortalFallingBlocks;
import dev.immersiveportals.classic.travel.PortalTravel;

@Mixin(EntityFallingBlock.class)
public abstract class MixinPortalFallingBlock extends Entity implements PortalFallingBlocks.State {

    @Shadow
    private boolean field_145808_f;

    @Shadow
    public int field_145812_b;

    @Shadow
    public int field_145814_a;

    @Unique
    private boolean ipclassic$travelled;

    @Unique
    private boolean ipclassic$deferred;

    protected MixinPortalFallingBlock(World world) {
        super(world);
    }

    @Override
    public boolean ipclassic$broken() {
        return field_145808_f;
    }

    @Override
    public void ipclassic$crossed() {
        ipclassic$deferred = false;
        ipclassic$travelled = true;
    }

    @Override
    public void ipclassic$restoreBody(float width, float height, float offset) {
        setSize(width, height);
        yOffset = offset;
        preventEntitySpawning = true;
        setPosition(posX, posY, posZ);
    }

    @ModifyExpressionValue(
        method = "onUpdate",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/item/EntityFallingBlock;onGround:Z",
            opcode = Opcodes.GETFIELD,
            ordinal = 0),
        require = 0)
    private boolean ipclassic$beforeLanding(boolean grounded) {
        if (!grounded || ipclassic$deferred) {
            ipclassic$deferred = false;
            return grounded;
        }
        ipclassic$deferred = PortalTravel.deferLanding((EntityFallingBlock) (Object) this);
        return !ipclassic$deferred;
    }

    @WrapOperation(
        method = "onUpdate",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;setBlock(IIILnet/minecraft/block/Block;II)Z"),
        require = 0)
    private boolean ipclassic$land(World world, int x, int y, int z, Block block, int metadata, int flags,
        Operation<Boolean> original) {
        if (ipclassic$travelled && world instanceof WorldServer server
            && !PortalFallingBlocks.land(server, x, y, z, block, metadata)) return false;
        return original.call(world, x, y, z, block, metadata, flags);
    }

    @Inject(method = "writeEntityToNBT", at = @At("RETURN"))
    private void ipclassic$writeFlight(NBTTagCompound tag, CallbackInfo callback) {
        if (!ipclassic$travelled) return;
        tag.setInteger("ipclassic:fallTicks", field_145812_b);
        tag.setInteger("ipclassic:fallData", field_145814_a);
        tag.setFloat("ipclassic:fallWidth", width);
        tag.setFloat("ipclassic:fallHeight", height);
        tag.setFloat("ipclassic:fallOffset", yOffset);
    }

    @Inject(method = "readEntityFromNBT", at = @At("RETURN"))
    private void ipclassic$readFlight(NBTTagCompound tag, CallbackInfo callback) {
        ipclassic$travelled = tag.hasKey("ipclassic:fallTicks", 3);
        if (!ipclassic$travelled) return;
        field_145812_b = Math.max(1, tag.getInteger("ipclassic:fallTicks"));
        field_145814_a = tag.getInteger("ipclassic:fallData");
        float w = tag.getFloat("ipclassic:fallWidth"), h = tag.getFloat("ipclassic:fallHeight");
        float offset = tag.getFloat("ipclassic:fallOffset");
        if (w > 0 && w <= 32 && h > 0 && h <= 64 && Math.abs(offset) <= 64) ipclassic$restoreBody(w, h, offset);
    }
}
