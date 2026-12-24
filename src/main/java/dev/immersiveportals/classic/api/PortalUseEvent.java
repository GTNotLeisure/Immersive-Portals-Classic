package dev.immersiveportals.classic.api;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import cpw.mods.fml.common.eventhandler.Cancelable;
import dev.immersiveportals.classic.portal.PortalRay;

@Cancelable
public class PortalUseEvent extends PlayerInteractEvent {

    public final PortalFace portal;
    public final MovingObjectPosition hit;
    private boolean serverActivation;
    private PortalHarvest instantHarvest;

    /**
     * Defer an instant left-click harvest until the interaction and its BreakEvent have both been accepted.
     */
    public void requestInstantHarvest(PortalHarvest handler) {
        if (action == Action.LEFT_CLICK_BLOCK && instantHarvest == null) instantHarvest = handler;
    }

    public PortalHarvest instantHarvest() {
        return instantHarvest;
    }

    /**
     * Opt this click into Block.onBlockActivated even when the client has no usable destination tile.
     * Only opt in if the callback acts on the supplied world, requires no client GUI and handles its own access rules.
     * The server still checks edit permission. Cancellation and DENY take precedence.
     */
    public void allowServerActivation() {
        serverActivation = true;
    }

    public boolean allowsServerActivation() {
        return serverActivation;
    }

    public PortalUseEvent(EntityPlayerMP player, WorldServer target, PortalFace portal, MovingObjectPosition hit) {
        this(player, target, portal, hit, Action.RIGHT_CLICK_BLOCK);
    }

    public PortalUseEvent(EntityPlayerMP player, WorldServer target, PortalFace portal, MovingObjectPosition hit,
        Action action) {
        super(player, action, hit.blockX, hit.blockY, hit.blockZ, hit.sideHit, target);
        this.portal = portal;
        // A listener can annotate its copy without redirecting the already authorized click.
        this.hit = PortalRay.copyHit(hit);
    }
}
