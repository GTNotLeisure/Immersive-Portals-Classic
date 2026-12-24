package dev.immersiveportals.classic.mixins.late;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import chylex.hee.entity.block.EntityBlockEnhancedTNTPrimed;

@Mixin(value = EntityBlockEnhancedTNTPrimed.class, remap = false)
public interface AccessorPortalEnhancedTnt {

    @Accessor("tntEnhancements")
    public List<?> ipclassic$enhancements();

    @Accessor("wentIntoWall")
    public boolean ipclassic$enteredWall();

    @Accessor("wentIntoWall")
    public void ipclassic$enteredWall(boolean entered);
}
