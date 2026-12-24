package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.immersiveportals.classic.compat.MachineMenus.Host;
import gregtech.api.metatileentity.BaseMetaTileEntity;

@Mixin(value = BaseMetaTileEntity.class, remap = false)
public abstract class MixinPortalMachineHost implements Host {

    @Shadow
    private ForgeDirection mFacing;

    @Override
    public void ipclassic$initialize(int variant, ForgeDirection facing) {
        var tile = (BaseMetaTileEntity) (Object) this;
        if (!tile.getWorldObj().isRemote || tile.getMetaTileID() != 0)
            throw new IllegalStateException("Expected a fresh client machine");
        // Calling setFrontFacing would schedule energy, cable and neighbour updates.
        mFacing = facing;
        tile.setInitialValuesAsNBT(null, (short) variant);
    }
}
