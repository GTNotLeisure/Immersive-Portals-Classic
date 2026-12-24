package dev.immersiveportals.classic.client.render;

import java.util.Random;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.net.BlockEffectMessage.Effect;
import dev.immersiveportals.classic.net.BlockEffectMessage.Kind;

public class PortalBlockEffects {

    private static final boolean DEBUG = Boolean.getBoolean("ipclassic.debugInteractions");
    private static final Random RANDOM = new Random();

    private PortalBlockEffects() {}

    public static void clear() {
        SceneEffects.observe(ViewPlanner.Plan.EMPTY);
        PortalFragments.clear();
    }

    public static boolean has(int dimension) {
        return PortalFragments.has(dimension);
    }

    public static void receive(Effect effect) {
        var mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null || mc.thePlayer.dimension != effect.source()) return;
        var block = Block.getBlockById(effect.blockId());
        if (block == null || block == Blocks.air || block == Blocks.portal) return;
        var point = effect.sound();
        if (point == null) {
            var center = new Vec3D(effect.x() + .5, effect.y() + .5, effect.z() + .5);
            /*
             * Part removal has no native 2001 broadcast. A nearby player may see the block directly.
             */
            boolean local = effect.kind() == Kind.BREAK && effect.contact() != null
                && effect.dimension() == effect.source()
                && mc.thePlayer.getDistanceSq(center.x(), center.y(), center.z()) < 4096;
            if (!local && !SceneEffects.visible(effect.dimension(), center, 64)) return;
            if (local && mc.thePlayer.getDistanceSq(center.x(), center.y(), center.z()) <= 256) point = center;
            else if (effect.kind() != Kind.CHIP) point = SceneEffects.sound(mc, effect.dimension(), center, 16);
        }
        if (effect.kind() != Kind.CHIP && point != null) sound(mc, effect, block, point);
        int count = switch (effect.kind()) {
            case HIT, CHIP, BREAK, EXTINGUISH -> {
                var world = ClientPortals.terrain()
                    .loadedWorld(mc, effect.dimension(), effect.x(), effect.y(), effect.z());
                yield world == null ? 0 : PortalFragments.emit(mc, world, effect, block);
            }
            default -> 0;
        };
        if (DEBUG) ImmersivePortals.LOG.info(
            "Portal block effect {} dim={} at {},{},{} particles={} part={}",
            effect.kind(),
            effect.dimension(),
            effect.x(),
            effect.y(),
            effect.z(),
            count,
            effect.contact() == null ? null
                : effect.contact()
                    .part());
    }

    private static void sound(Minecraft mc, Effect effect, Block block, Vec3D point) {
        if (mc.thePlayer.getDistanceSq(point.x(), point.y(), point.z()) > 16 * 16) return;
        // Nearby native placement and auxiliary sounds already reach the listener in the same dimension.
        if (effect.kind() != Kind.HIT && effect.kind() != Kind.BREAK
            && effect.source() == effect.dimension()
            && mc.thePlayer.getDistanceSq(effect.x() + 0.5, effect.y() + 0.5, effect.z() + 0.5) <= 16 * 16) return;
        var step = block.stepSound;
        if (step == null) return;
        String sound = switch (effect.kind()) {
            case HIT -> step.getStepResourcePath();
            case CHIP -> null;
            case BREAK -> step.getBreakSound();
            case PLACE -> step.func_150496_b();
            case SWITCH_ON, SWITCH_OFF -> "random.click";
            case OPEN -> "random.door_open";
            case CLOSE -> "random.door_close";
            case EXTINGUISH -> "random.fizz";
        };
        if (sound == null || sound.isEmpty()) return;
        float volume = switch (effect.kind()) {
            case HIT -> (step.getVolume() + 1) / 8;
            case BREAK, PLACE -> (step.getVolume() + 1) / 2;
            case SWITCH_ON, SWITCH_OFF -> 0.3f;
            default -> 0.6f;
        };
        float pitch = switch (effect.kind()) {
            case HIT -> step.getPitch() * 0.5f;
            case BREAK, PLACE -> step.getPitch() * 0.8f;
            case SWITCH_ON -> 0.6f;
            case SWITCH_OFF -> 0.5f;
            case EXTINGUISH -> 2.6f;
            default -> 0.9f + RANDOM.nextFloat() * 0.1f;
        };
        mc.getSoundHandler()
            .playSound(
                new PositionedSoundRecord(
                    new ResourceLocation(sound),
                    volume,
                    pitch,
                    (float) point.x(),
                    (float) point.y(),
                    (float) point.z()));
    }

    public static void tick(Minecraft mc) {
        if (mc.theWorld == null || mc.thePlayer == null) clear();
        else {
            SceneEffects.tick();
            PortalFragments.tick(mc);
        }
    }

    public static void draw(Minecraft mc, PortalCamera camera, int dimension, float partialTicks) {
        PortalFragments.draw(mc, camera, dimension, partialTicks);
    }
}
