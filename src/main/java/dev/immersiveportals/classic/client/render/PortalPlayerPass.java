package dev.immersiveportals.classic.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.client.MinecraftForgeClient;

import com.gtnewhorizons.angelica.compat.mojang.GameModeUtil;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalPlayerPass {

    private PortalPlayerPass() {}

    /*
     * A stationary camera can remain on the far side after the landing window has expired.
     */
    public static boolean handingOff(Entity entity) {
        return entity instanceof EntityClientPlayerMP player && moving(player) && primary(player);
    }

    public static boolean visibleInTerrain(Entity entity) {
        return entity instanceof EntityClientPlayerMP player
            && (moving(player) || PortalHandoff.receivingTerrain(player.worldObj))
            && primary(player);
    }

    private static boolean primary(EntityClientPlayerMP player) {
        return MinecraftForgeClient.getRenderPass() == 0 && !RenderViews.isRenderingPortalView()
            && !PortalCompatibility.renderingShadows()
            && viewer(player);
    }

    private static boolean moving(EntityClientPlayerMP player) {
        return PortalRenderer.crossingView() || PortalRenderer.awaitingCrossing(null)
            || PortalCameraTrace.turnRemaining() > 0
            || PortalHandoff.showActors(player.dimension);
    }

    protected static EntityClientPlayerMP actor(Minecraft client) {
        var player = client.thePlayer;
        if (player == null || !moving(player) || !viewer(player) || PortalCompatibility.renderingShadows()) return null;
        var view = RenderViews.current();
        return view == null || view.depth() == 1 ? player : null;
    }

    /*
     * Numeric IDs belong to one world. Only a matching player profile can identify a copy in another world.
     */
    protected static boolean replaces(EntityClientPlayerMP viewer, Entity entity) {
        return viewer != null
            && (entity == viewer || entity.worldObj == viewer.worldObj && entity.getEntityId() == viewer.getEntityId()
                || entity instanceof EntityPlayer && viewer.getUniqueID()
                    .equals(entity.getUniqueID()));
    }

    protected static boolean crossing(Entity entity, PortalSnapshot portal) {
        if (!(entity instanceof EntityClientPlayerMP player) || !PortalRenderer.awaitingCrossing(portal)) return false;
        var view = RenderViews.current();
        return (view == null || view.depth() == 1 && view.portal() == portal) && !PortalCompatibility.renderingShadows()
            && viewer(player);
    }

    protected static boolean viewer(EntityClientPlayerMP player) {
        var client = Minecraft.getMinecraft();
        int view = client.gameSettings.thirdPersonView;
        return (view == 1 || view == 2) && player == client.thePlayer
            && player == client.renderViewEntity
            && player.worldObj == client.theWorld
            && client.theWorld != null
            && player.dimension == client.theWorld.provider.dimensionId
            && PortalConfig.renderPortals
            && PortalConfig.seamlessTravel
            && !client.gameSettings.debugCamEnable
            && !client.gameSettings.anaglyph
            && !player.isInvisible()
            && !player.isPlayerSleeping()
            && player.isEntityAlive()
            && PortalActorSlice.renderable(player)
            && (!Mods.angelicaRenderer() || !spectator());
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean spectator() {
        return GameModeUtil.isSpectator();
    }
}
