package dev.immersiveportals.classic.client;

import java.util.Arrays;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import cpw.mods.fml.common.eventhandler.Event.Result;
import dev.immersiveportals.classic.api.PortalItemUse.Mode;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.UseMessage;
import dev.immersiveportals.classic.net.UseMessage.Action;
import dev.immersiveportals.classic.net.UseMessage.Aim;
import dev.immersiveportals.classic.net.UseReply.Effect;
import dev.immersiveportals.classic.portal.PortalRay;

public class PortalUseFeedback {

    private static Pending[] requests;
    private static int sequence;
    private static long revision;

    private PortalUseFeedback() {}

    private record Pending(int id, EntityPlayer player, int tick, Action action, Aim aim, PortalRay ray, ItemStack held,
        ItemStack before, boolean sneaking, Entity entity) {

        private boolean sameInput(EntityPlayer actor, Action next, Aim cursor, PortalRay path) {
            return player == actor && action == next
                && aim.equals(cursor)
                && ray.samePath(path)
                && player.isSneaking() == sneaking
                && player.getHeldItem() == held
                && ItemStack.areItemStacksEqual(held, before);
        }

        private boolean current(Minecraft game) {
            return game.thePlayer == player && game.theWorld == player.worldObj
                && player.isEntityAlive()
                && player.ticksExisted - tick >= 0
                && player.ticksExisted - tick <= 20
                && player.inventory.currentItem == aim.slot()
                && PortalTargeting.current(ray);
        }

        private boolean canUseAir(Minecraft game, long accepted) {
            if (revision != accepted || action != Action.USE
                || aim.y() < 0
                || held == null
                || player.getHeldItem() != held
                || !ItemStack.areItemStacksEqual(held, before)
                || player.isUsingItem()
                || player.isPlayerSleeping()
                || game.currentScreen != null
                || player.openContainer != player.inventoryContainer
                || game.playerController == null
                || player.isSneaking() != sneaking
                || !PortalTargeting.intercepts()) return false;
            var mode = PortalRay.itemMode(player);
            if (mode == Mode.DISABLED || mode == Mode.COLLECT || mode == Mode.PLACE) return false;
            var selection = PortalTargeting.inspect(mode.liquids());
            return revision == accepted && selection != null
                && ray.samePath(selection.ray())
                && aim.matches(player.inventory.currentItem, selection.hit());
        }
    }

    public static void request(UUID face, Action action, Aim aim, PortalRay ray) {
        request(face, action, aim, ray, null);
    }

    protected static void request(UUID face, Action action, Aim aim, PortalRay ray, Entity entity) {
        var player = Minecraft.getMinecraft().thePlayer;
        if (requests == null) requests = new Pending[8];
        var previous = requests[sequence & (requests.length - 1)];
        /*
         * Holding use can produce a new click every four ticks, before the previous reply arrives.
         */
        if (previous != null && (previous.entity() != entity || !previous.sameInput(player, action, aim, ray))) {
            clear();
            previous = null;
        }
        var held = player.getHeldItem();
        var before = previous == null ? ItemStack.copyItemStack(held) : previous.before();
        if (++sequence == 0) ++sequence;
        revision++;
        requests[sequence & (requests.length - 1)] = new Pending(
            sequence,
            player,
            player.ticksExisted,
            action,
            aim,
            ray,
            held,
            before,
            player.isSneaking(),
            entity);
        PortalNetwork.sendToServer(new UseMessage(face, action, aim, sequence));
    }

    protected static PortalRay takeEntity(int request, Actor actor) {
        if (requests == null) return null;
        var pending = requests[request & (requests.length - 1)];
        if (pending == null || request != pending.id() || pending.entity() == null) return null;
        clear();
        var game = Minecraft.getMinecraft();
        var player = pending.player();
        var entity = pending.entity();
        var aim = pending.aim();
        var ray = pending.ray();
        return pending.current(game) && pending.sameInput(player, Action.USE, aim, ray)
            && game.currentScreen == null
            && player.openContainer == player.inventoryContainer
            && player.inventory.getItemStack() == null
            && !player.isUsingItem()
            && !player.isPlayerSleeping()
            && aim.y() == -1
            && aim.x() == actor.id()
            && ray.dimension() == actor.dimension()
            && entity.dimension == actor.dimension()
            && entity.worldObj.getEntityByID(actor.id()) == entity
            && entity.isEntityAlive()
            && !ActorMotion.retired(entity)
            && actor.matchesType(entity) ? ray : null;
    }

    public static void receive(int request, Effect effect) {
        if (requests == null) return;
        int index = request & (requests.length - 1);
        var pending = requests[index];
        if (pending == null || request != pending.id() || effect == null) return;
        /*
         * Retire older clicks before invoking callbacks. The bounded window permits ID wraparound.
         */
        for (int i = 0; i < requests.length; i++) {
            var entry = requests[i];
            if (entry != null && request - entry.id() >= 0) requests[i] = null;
        }
        long accepted = ++revision;
        var game = Minecraft.getMinecraft();
        if (!pending.current(game)) return;
        var player = game.thePlayer;
        if (effect == Effect.SWING) {
            player.swingItem();
            return;
        }
        if (!pending.canUseAir(game, accepted)) return;
        var event = ForgeEventFactory
            .onPlayerInteract(player, PlayerInteractEvent.Action.RIGHT_CLICK_AIR, 0, 0, 0, -1, game.theWorld);
        if (event.isCanceled() || event.useItem == Result.DENY
            || !pending.current(game)
            || !pending.canUseAir(game, accepted)) return;
        if (game.playerController.sendUseItem(player, game.theWorld, pending.held())) {
            game.entityRenderer.itemRenderer.resetEquippedProgress2();
        }
    }

    public static void clear() {
        if (requests != null) Arrays.fill(requests, null);
        revision++;
    }
}
