package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityLivingBase.class)
public interface AccessorPortalLiving {

    @Accessor("entityAge")
    public void ipclassic$setEntityAge(int age);

    @Accessor("lastDamage")
    public float ipclassic$lastDamage();

    @Accessor("lastDamage")
    public void ipclassic$setLastDamage(float damage);

    @Accessor("recentlyHit")
    public int ipclassic$recentlyHit();

    @Accessor("recentlyHit")
    public void ipclassic$setRecentlyHit(int ticks);

    @Accessor("attackingPlayer")
    public EntityPlayer ipclassic$attackingPlayer();

    @Accessor("attackingPlayer")
    public void ipclassic$setAttackingPlayer(EntityPlayer player);

    @Accessor("jumpTicks")
    public int ipclassic$jumpTicks();

    @Accessor("jumpTicks")
    public void ipclassic$setJumpTicks(int ticks);
}
