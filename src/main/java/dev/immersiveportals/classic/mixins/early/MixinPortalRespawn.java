package dev.immersiveportals.classic.mixins.early;

import java.lang.ref.WeakReference;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiDownloadTerrain;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.S07PacketRespawn;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.util.MathHelper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.client.PortalTravelGui;
import dev.immersiveportals.classic.client.PortalTravelGui.ActiveUse;
import dev.immersiveportals.classic.client.PortalTravelGui.MovementHistory;
import dev.immersiveportals.classic.client.render.PortalCameraTrace;
import dev.immersiveportals.classic.client.render.PortalPlayerPose;
import dev.immersiveportals.classic.client.render.PortalPlayerPose.Cape;
import dev.immersiveportals.classic.client.render.PortalPlayerStep;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.travel.PortalMotion;
import dev.immersiveportals.classic.travel.TravelMessage;

@Mixin(NetHandlerPlayClient.class)
public abstract class MixinPortalRespawn implements TravelMessage.Receiver {

    @Unique
    private TravelMessage ipclassic$travel;

    @Unique
    private Vec3D ipclassic$motion;

    @Unique
    private Vec3D ipclassic$advance;

    @Unique
    private Cape ipclassic$cape;

    @Unique
    private boolean ipclassic$carryPose;

    @Unique
    private boolean ipclassic$walking;

    @Unique
    private float ipclassic$sourceYaw;

    @Unique
    private float ipclassic$sourcePitch;

    @Unique
    private float ipclassic$sourceRoll;

    @Unique
    private Class<?> ipclassic$vehicleType;

    @Unique
    private TravelMessage ipclassic$respawning;

    @Unique
    private WeakReference<EntityClientPlayerMP> ipclassic$previewOwner;

    @Unique
    private WeakReference<GuiScreen> ipclassic$staleScreen;

    @Unique
    private PortalMotion ipclassic$placement;

    @Unique
    private WeakReference<EntityClientPlayerMP> ipclassic$placedPlayer;

    @Unique
    private long ipclassic$placedTick;

    @Override
    public void ipclassic$prepareTravel(TravelMessage message) {
        ipclassic$placement = null;
        ipclassic$previewOwner = null;
        ipclassic$staleScreen = null;
        EntityClientPlayerMP player = Minecraft.getMinecraft().thePlayer;
        if (player != null && player.sendQueue == (Object) this
            && player.dimension == message.source()
            && player.isEntityAlive()
            && player.deathTime == 0) {
            ipclassic$travel = message;
            PortalHandoff.prepare(message);
            ipclassic$motion = new Vec3D(player.motionX, player.motionY, player.motionZ);
            ipclassic$carryPose = message.seamless() && player.ridingEntity == null
                && player.riddenByEntity == null
                && !player.isPlayerSleeping();
            ipclassic$advance = ipclassic$carryPose ? PortalPlayerStep.capture(player, message) : null;
            ipclassic$cape = message.seamless() ? Cape.capture(player, message.rotation()) : null;
            ipclassic$walking = ipclassic$carryPose && player.onGround
                && !player.noClip
                && !player.capabilities.isFlying
                && player.fallDistance == 0
                && message.face() != null
                && ipclassic$level(message.rotation());
            ipclassic$sourceYaw = player.rotationYaw;
            ipclassic$sourcePitch = player.rotationPitch;
            ipclassic$sourceRoll = message.seamless() && Minecraft.getMinecraft().gameSettings.thirdPersonView != 0
                ? PortalCameraTrace.displayedRoll(Minecraft.getMinecraft())
                : 0;
            var vehicle = player.ridingEntity;
            ipclassic$vehicleType = message.seamless() && message.source() != message.destination()
                && vehicle != null
                && vehicle.riddenByEntity == player
                && vehicle.worldObj == player.worldObj
                && !vehicle.isDead ? vehicle.getClass() : null;
        } else {
            ipclassic$cancelTravel();
        }
    }

    @Unique
    private void ipclassic$cancelTravel() {
        PortalCameraTrace.resetTurn();
        ipclassic$travel = null;
        ipclassic$motion = null;
        ipclassic$advance = null;
        ipclassic$cape = null;
        ipclassic$carryPose = false;
        ipclassic$walking = false;
        ipclassic$vehicleType = null;
        ipclassic$previewOwner = null;
        ipclassic$staleScreen = null;
        PortalHandoff.reset();
    }

    @Override
    public TravelMessage ipclassic$portalRespawn() {
        return ipclassic$respawning;
    }

    // Include other mods' RETURN callbacks, notably CoreTweaks restoring the vanilla travel sound.
    @WrapMethod(method = "handleRespawn")
    private void ipclassic$respawn(S07PacketRespawn packet, Operation<Void> original) {
        var client = Minecraft.getMinecraft();
        var message = ipclassic$travel;
        ipclassic$placement = null;
        if (message == null) PortalCameraTrace.resetTurn();
        /*
         * A vanilla return can replace the world while the previous portal still retains terrain for the landing.
         */
        if (message == null && client.thePlayer != null
            && client.thePlayer.sendQueue == (Object) this
            && client.thePlayer.dimension != packet.func_149082_c()) PortalHandoff.reset();
        var departing = client.thePlayer;
        var gui = PortalTravelGui.capture(client, message);
        if (message != null
            && (message.destination() != packet.func_149082_c() || message.source() == message.destination()
                || client.thePlayer == null
                || client.thePlayer.sendQueue != (Object) this
                || client.thePlayer.dimension != message.source()
                || !client.thePlayer.isEntityAlive()
                || client.thePlayer.deathTime != 0
                || message.seamless() && (gui == null || !PortalHandoff.awaitingPosition(message.destination())))) {
            ipclassic$cancelTravel();
            message = null;
        }
        var previous = ipclassic$respawning;
        ipclassic$respawning = message;
        ipclassic$previewOwner = null;
        ipclassic$staleScreen = null;
        try {
            if (message != null) PortalHandoff.depart(client, message);
            original.call(packet);
            if (message != ipclassic$travel || !ipclassic$seamlessRespawn()) return;
            if (gui == null || !gui.matches(client)) {
                ipclassic$cancelTravel();
                return;
            }
            var player = client.thePlayer;
            PortalTargeting.travel(message);
            PortalHandoff.refreshHud();
            ipclassic$place(player, departing, message.initialView(player.yOffset), true, message);
            ipclassic$previewOwner = new WeakReference<>(player);
            PortalHandoff.corrected();
            if (!gui.restore(client) && client.currentScreen != null)
                ipclassic$staleScreen = new WeakReference<>(client.currentScreen);
        } finally {
            ipclassic$respawning = previous;
        }
    }

    @Unique
    private static float ipclassic$angle(float difference) {
        return Float.isFinite(difference) ? MathHelper.wrapAngleTo180_float(difference) : 0;
    }

    @Unique
    private static boolean ipclassic$level(Quat rotation) {
        return rotation.rotate(Vec3D.UNIT_Y)
            .approxEquals(Vec3D.UNIT_Y, 1e-9);
    }

    @Unique
    private static float ipclassic$bodyYaw(Quat rotation, float yaw, float fallback) {
        if (!Float.isFinite(yaw)) return fallback;
        return (float) LookAngles.yawOf(rotation.rotate(LookAngles.direction(yaw, 0)), fallback);
    }

    /**
     * Preserve torso and held item offsets relative to the server look during preview and acknowledgement.
     */
    @Unique
    private void ipclassic$place(EntityClientPlayerMP player, EntityClientPlayerMP previous, PortalMotion motion,
        boolean begin, TravelMessage message) {
        float body = previous.renderYawOffset;
        float lastBody = previous.prevRenderYawOffset;
        var pose = begin ? PortalPlayerPose.capture(previous, ipclassic$sourcePitch) : null;
        motion.apply(player, begin);
        if (begin) {
            if (ipclassic$cape != null) ipclassic$cape.place(player);
            if (message.seamless() && message.face() != null) PortalCameraTrace.arrive(
                Minecraft.getMinecraft(),
                ipclassic$sourceYaw,
                ipclassic$sourcePitch,
                ipclassic$sourceRoll,
                motion.roll(),
                message.rotation());
            else PortalCameraTrace.resetTurn();
        }
        if (!ipclassic$carryPose || player.ridingEntity != null
            || player.riddenByEntity != null
            || player.isPlayerSleeping()) return;
        /*
         * Tilt the torso independently of the pitched view once, even when S08 follows a preview.
         */
        float reference = ipclassic$sourceYaw;
        if (begin && !ipclassic$level(message.rotation())) {
            reference = player.rotationYaw;
            body = ipclassic$bodyYaw(message.rotation(), body, reference);
            lastBody = ipclassic$bodyYaw(message.rotation(), lastBody, body);
        }
        player.renderYawOffset = player.rotationYaw + ipclassic$angle(body - reference);
        player.prevRenderYawOffset = player.renderYawOffset + ipclassic$angle(lastBody - body);
        if (pose != null) pose.arrive(player, message.rotation());
        float arm = player.rotationYaw + ipclassic$angle(previous.renderArmYaw - ipclassic$sourceYaw);
        player.prevRenderArmYaw = arm + ipclassic$angle(previous.prevRenderArmYaw - previous.renderArmYaw);
        player.renderArmYaw = arm;
        float pitch = player.rotationPitch + ipclassic$angle(previous.renderArmPitch - ipclassic$sourcePitch);
        player.prevRenderArmPitch = pitch + ipclassic$angle(previous.prevRenderArmPitch - previous.renderArmPitch);
        player.renderArmPitch = pitch;
        ipclassic$sourceYaw = player.rotationYaw;
        ipclassic$sourcePitch = player.rotationPitch;
    }

    @WrapWithCondition(
        method = "handleRespawn",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;displayGuiScreen(Lnet/minecraft/client/gui/GuiScreen;)V"),
        require = 0)
    private boolean ipclassic$showTerrainScreen(Minecraft client, GuiScreen screen) {
        return !ipclassic$seamlessRespawn() || !(screen instanceof GuiDownloadTerrain);
    }

    /*
     * Keep the existing HUD message while vanilla restores the seat before S08.
     */
    @WrapWithCondition(
        method = "handleEntityAttach",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiIngame;func_110326_a(Ljava/lang/String;Z)V"),
        require = 0)
    private boolean ipclassic$showMountPrompt(GuiIngame hud, String message, boolean tint) {
        var type = ipclassic$vehicleType;
        if (type == null || ipclassic$previewOwner == null) return true;
        ipclassic$vehicleType = null;
        var player = Minecraft.getMinecraft().thePlayer;
        if (player == null || player != ipclassic$previewOwner.get()
            || player.sendQueue != (Object) this
            || !PortalHandoff.awaitingPosition(player.dimension)) return true;
        var vehicle = player.ridingEntity;
        return vehicle == null || vehicle.getClass() != type
            || vehicle.riddenByEntity != player
            || vehicle.worldObj != player.worldObj
            || vehicle.isDead;
    }

    // S08 normally dismisses the terrain screen and grabs the mouse. No such screen opened on this path.
    @WrapWithCondition(
        method = "handlePlayerPosLook",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;displayGuiScreen(Lnet/minecraft/client/gui/GuiScreen;)V"),
        require = 0)
    private boolean ipclassic$dismissTerrainScreen(Minecraft client, GuiScreen screen) {
        var player = client.thePlayer;
        return screen != null || client.currentScreen instanceof GuiDownloadTerrain
            || ipclassic$previewOwner == null
            || player != ipclassic$previewOwner.get()
            || ipclassic$staleScreen != null && client.currentScreen != null
                && ipclassic$staleScreen.get() == client.currentScreen
            || !ipclassic$arrived(player, ipclassic$travel)
            || !player.isEntityAlive();
    }

    @Unique
    private static boolean ipclassic$arrived(EntityClientPlayerMP player, TravelMessage message) {
        return message != null && player != null
            && player.dimension == message.destination()
            && message.position()
                .approxEquals(new Vec3D(player.posX, player.boundingBox.minY, player.posZ), 0.001);
    }

    @WrapOperation(
        method = "handleWindowItems",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/inventory/Container;putStacksInSlots([Lnet/minecraft/item/ItemStack;)V",
            ordinal = 0),
        require = 0)
    private void ipclassic$syncInventory(Container menu, ItemStack[] contents, Operation<Void> original) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        var held = player.isUsingItem() ? player.getHeldItem() : null;
        original.call(menu, contents);
        if (player == client.thePlayer && player.sendQueue == (Object) this
            && player.inventoryContainer == menu
            && player instanceof ActiveUse active) active.ipclassic$syncUse(held, contents);
    }

    @Unique
    private boolean ipclassic$atPlacement(EntityClientPlayerMP player, PortalMotion arrival, float yaw, float pitch) {
        var pos = arrival.position();
        return player != null && ipclassic$placedPlayer.get() == player
            && player.sendQueue == (Object) this
            && player.worldObj == Minecraft.getMinecraft().theWorld
            && player.isEntityAlive()
            && player.deathTime == 0
            && player.worldObj.getTotalWorldTime() == ipclassic$placedTick
            && player.posX == pos.x()
            && player.posY == pos.y()
            && player.posZ == pos.z()
            && player.rotationYaw == yaw
            && player.rotationPitch == pitch;
    }

    /**
     * setAngles moves both interpolation endpoints while the new player waits for S08.
     */
    @Unique
    private boolean ipclassic$previewLook(EntityClientPlayerMP player, S08PacketPlayerPosLook packet) {
        return ipclassic$carryPose && ipclassic$previewOwner != null
            && player != null
            && player == ipclassic$previewOwner.get()
            && player.sendQueue == (Object) this
            && player == Minecraft.getMinecraft().renderViewEntity
            && !player.isRiding()
            && player.riddenByEntity == null
            && !player.isPlayerSleeping()
            && PortalHandoff.awaitingPosition(player.dimension)
            && packet.func_148931_f() == ipclassic$sourceYaw
            && packet.func_148930_g() == ipclassic$sourcePitch
            && Float.isFinite(player.rotationYaw)
            && Math.abs(player.rotationPitch) <= 90
            && player.prevRotationYaw == player.rotationYaw
            && player.prevRotationPitch == player.rotationPitch;
    }

    @Unique
    private static void ipclassic$restoreLook(EntityClientPlayerMP player, S08PacketPlayerPosLook packet,
        float[] look) {
        if (look == null || player.rotationYaw != packet.func_148931_f()
            || player.rotationPitch != packet.func_148930_g()) return;
        player.prevRotationYaw = player.rotationYaw = look[0];
        player.prevRotationPitch = player.rotationPitch = look[1];
    }

    /*
     * Vanilla acknowledges each S08 before we restore a matching same-tick retry's velocity and look.
     */
    @Inject(method = "handlePlayerPosLook", at = @At("HEAD"))
    private void ipclassic$checkRetry(S08PacketPlayerPosLook packet, CallbackInfo ci,
        @Share("ipclassic$retry") LocalRef<PortalMotion> retry, @Share("ipclassic$look") LocalRef<float[]> look) {
        var arrival = ipclassic$placement;
        ipclassic$placement = null;
        if (packet.func_148929_h() || !PortalHandoff.pending()) return;
        var player = Minecraft.getMinecraft().thePlayer;
        if (player == null || packet.func_148932_c() != player.posX
            || packet.func_148928_d() != player.posY
            || packet.func_148933_e() != player.posZ) return;
        if (arrival != null && ipclassic$travel == null) {
            if (!ipclassic$atPlacement(player, arrival, ipclassic$sourceYaw, ipclassic$sourcePitch)
                || packet.func_148931_f() != arrival.yaw()
                || packet.func_148930_g() != arrival.pitch()) return;
            var motion = arrival.velocity();
            if (player.motionX != motion.x() || player.motionY != motion.y() || player.motionZ != motion.z()) return;
            retry.set(arrival);
        } else if (!ipclassic$previewLook(player, packet)) return;
        if (player.rotationYaw != packet.func_148931_f() || player.rotationPitch != packet.func_148930_g())
            look.set(new float[] { player.rotationYaw, player.rotationPitch });
    }

    @Inject(method = "handlePlayerPosLook", at = @At("RETURN"))
    private void ipclassic$restoreMotion(S08PacketPlayerPosLook packet, CallbackInfo ci,
        @Share("ipclassic$retry") LocalRef<PortalMotion> retry, @Share("ipclassic$look") LocalRef<float[]> look) {
        var player = Minecraft.getMinecraft().thePlayer;
        var repeated = retry.get();
        if (repeated != null && ipclassic$travel == null
            && ipclassic$atPlacement(player, repeated, repeated.yaw(), repeated.pitch())
            && player.motionX == 0
            && player.motionY == 0
            && player.motionZ == 0) {
            var velocity = repeated.velocity();
            player.motionX = velocity.x();
            player.motionY = velocity.y();
            player.motionZ = velocity.z();
            ipclassic$restoreLook(player, packet, look.get());
            ipclassic$placement = repeated;
            return;
        }
        ipclassic$staleScreen = null;
        ipclassic$vehicleType = null;
        PortalHandoff.corrected();
        TravelMessage message = ipclassic$travel;
        ipclassic$travel = null;
        var preview = ipclassic$previewOwner;
        ipclassic$previewOwner = null;
        if (message == null) {
            PortalCameraTrace.resetTurn();
            return;
        }
        if (ipclassic$arrived(player, message) && player.sendQueue == (Object) this
            && player.isEntityAlive()
            && player.deathTime == 0
            && (preview == null || preview.get() == player)) {
            Vec3D position = new Vec3D(player.posX, player.posY, player.posZ);
            if (message.source() == message.destination() && message.window() != 0) PortalTargeting.travel(message);
            PortalHandoff.confirm(message);
            // S07 can precede S08 by several client ticks. Keep the physics clock and spring already in progress.
            var arrival = message.clientArrival(ipclassic$motion, position, player.rotationYaw, player.rotationPitch);
            ipclassic$place(player, player, arrival, preview == null, message);
            PortalPlayerStep.confirm(player, ipclassic$advance);
            ipclassic$restoreLook(player, packet, look.get());
            boolean ready = message.seamless() && PortalHandoff.landingReady(player);
            if (message.seamless() && player instanceof MovementHistory history)
                history.ipclassic$acknowledgePosition(packet, ipclassic$walking ? arrival : null, ready);
            if (message.seamless() && message.face() != null && !packet.func_148929_h()) {
                ipclassic$sourceYaw = player.rotationYaw;
                ipclassic$sourcePitch = player.rotationPitch;
                ipclassic$placedPlayer = preview == null ? new WeakReference<>(player) : preview;
                ipclassic$placedTick = player.worldObj.getTotalWorldTime();
                ipclassic$placement = arrival;
            }
            if (ready) {
                // Relocate the player in the world's chunk index without ticking their physics a second time.
                player.worldObj.updateEntityWithOptionalForce(player, false);
            }
        } else {
            PortalCameraTrace.resetTurn();
            PortalHandoff.reset();
        }
        ipclassic$motion = null;
        ipclassic$advance = null;
        ipclassic$cape = null;
        ipclassic$carryPose = false;
        ipclassic$walking = false;
    }
}
