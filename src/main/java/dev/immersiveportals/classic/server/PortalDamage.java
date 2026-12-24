package dev.immersiveportals.classic.server;

import net.minecraft.entity.Entity;
import net.minecraft.util.DamageSource;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;

public class PortalDamage {

    private static final ThreadLocal<Attack> ATTACK = new ThreadLocal<>();

    private static class Attack {

        private final Entity entity;
        private final DamageSource source;
        private LivingAttackEvent attack;
        private LivingHurtEvent hurt;

        private Attack(Entity entity, DamageSource source) {
            this.entity = entity;
            this.source = source;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void attacking(LivingAttackEvent event) {
        if (event.source == null || !event.source.isExplosion() && !event.source.isProjectile()) return;
        var current = ATTACK.get();
        if (current != null && current.entity == event.entityLiving && current.source == event.source)
            current.attack = event;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void hurting(LivingHurtEvent event) {
        if (event.source == null || !event.source.isExplosion() && !event.source.isProjectile()) return;
        var current = ATTACK.get();
        if (current != null && current.entity == event.entityLiving && current.source == event.source)
            current.hurt = event;
    }

    /**
     * An explicit Forge cancellation suppresses the effect. Vanilla can also return false for a zero-damage
     * hit, a creative player or a hurt cooldown without cancelling the underlying action.
     */
    public static boolean attack(Entity entity, DamageSource source, int damage) {
        var previous = ATTACK.get();
        var current = new Attack(entity, source);
        ATTACK.set(current);
        try {
            entity.attackEntityFrom(source, damage);
            return (current.attack == null || !current.attack.isCanceled())
                && (current.hurt == null || !current.hurt.isCanceled());
        } finally {
            if (previous == null) ATTACK.remove();
            else ATTACK.set(previous);
        }
    }
}
