package dev.immersiveportals.classic.server;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.Action;
import net.minecraftforge.event.world.BlockEvent;

import cpw.mods.fml.common.eventhandler.Event.Result;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalUseEvent;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.net.BlockEffectMessage;
import dev.immersiveportals.classic.net.BlockEffectMessage.Contact;
import dev.immersiveportals.classic.net.BlockEffectMessage.Effect;
import dev.immersiveportals.classic.net.BlockEffectMessage.Kind;
import dev.immersiveportals.classic.net.ColumnPos;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction.Target;

public class PortalBlockFeedback {

    public static boolean handlesSound(WorldServer world, double x, double y, double z, String name) {
        if (name.equals("random.click") || name.equals("random.fizz")
            || name.equals("random.door_open")
            || name.equals("random.door_close")) return true;
        int bx = MathHelper.floor_double(x), by = MathHelper.floor_double(y), bz = MathHelper.floor_double(z);
        if (!world.blockExists(bx, by, bz)) return false;
        var step = world.getBlock(bx, by, bz).stepSound;
        return step != null && name.equals(step.func_150496_b());
    }

    public static void hit(Target target, Block block, int metadata) {
        hit(target, block, metadata, true);
    }

    public static void hit(Target target, Block block, int metadata, boolean withSound) {
        feedback(target, block, metadata, withSound ? Kind.HIT : Kind.CHIP);
    }

    public static void broken(Target target, Block block, int metadata) {
        feedback(target, block, metadata, Kind.BREAK);
    }

    private static void feedback(Target target, Block block, int metadata, Kind kind) {
        var hit = target.hit();
        var impact = PortalRay.point(hit.hitVec);
        if (!impact.isFinite()) return;
        Contact contact = null;
        if (!PortalRay.cut(hit)) {
            boolean trace = hit.hitInfo != null || hit.getClass() != MovingObjectPosition.class;
            if ((trace || hit.subHit != -1) && impact.add(-hit.blockX, -hit.blockY, -hit.blockZ)
                .maxAbsComponent() <= 8) {
                var ray = target.ray();
                var direction = trace ? ray.end()
                    .sub(ray.start())
                    .normalized() : null;
                if (!trace || direction.isFinite() && direction.lengthSquared() > .99)
                    contact = new Contact(PortalRay.part(hit), direction);
            }
        }
        emit(
            target.player(),
            target.ray(),
            kind,
            hit.blockX,
            hit.blockY,
            hit.blockZ,
            block,
            metadata,
            hit.sideHit,
            impact,
            contact,
            kind != Kind.BREAK || target.component() != null);
    }

    public static void block(EntityPlayerMP player, PortalRay ray, Kind kind, int x, int y, int z, Block block,
        int metadata) {
        var towardEye = ray.start()
            .sub(ray.end());
        int side = 1;
        double best = 0;
        for (var direction : ForgeDirection.VALID_DIRECTIONS) {
            double dot = towardEye.x() * direction.offsetX + towardEye.y() * direction.offsetY
                + towardEye.z() * direction.offsetZ;
            if (dot > best) {
                best = dot;
                side = direction.ordinal();
            }
        }
        var normal = ForgeDirection.getOrientation(side);
        var impact = new Vec3D(
            x + 0.5 + 0.5 * normal.offsetX,
            y + 0.5 + 0.5 * normal.offsetY,
            z + 0.5 + 0.5 * normal.offsetZ);
        emit(player, ray, kind, x, y, z, block, metadata, side, impact, null, kind != Kind.BREAK);
    }

    private static void emit(EntityPlayerMP player, PortalRay ray, Kind kind, int x, int y, int z, Block block,
        int metadata, int side, Vec3D impact, Contact contact, boolean observers) {
        int id = Block.getIdFromBlock(block);
        if (id <= 0 || block == Blocks.portal || y < 0 || y > 255 || side < 0 || side > 5) return;
        var sound = new Vec3D(x + 0.5, y + 0.5, z + 0.5);
        var entrance = ray;
        boolean shared = true;
        for (var segment = ray; segment != null; segment = segment.parent()) {
            if (segment.face()
                .portal()
                .hasFlag(PortalFlags.PLAYER_SPECIFIC)) shared = false;
            sound = segment.face()
                .portal()
                .warp()
                .inverse()
                .applyPoint(sound);
            entrance = segment;
        }
        if (!sound.isFinite() || !entrance.face()
            .portal()
            .dimension()
            .equals(Integer.toString(player.dimension))) return;
        var effect = new Effect(
            kind,
            player.dimension,
            ray.dimension(),
            x,
            y,
            z,
            id,
            metadata,
            side,
            impact,
            sound,
            contact);
        var packet = new BlockEffectMessage(effect);
        PortalNetwork.send(packet, player);
        /*
         * A private entrance only permits direct witnesses of a part break to receive destination feedback.
         */
        if (!observers || !shared && kind != Kind.BREAK) return;
        var column = new ColumnPos(ray.dimension(), x >> 4, z >> 4);
        ImmersivePortals.instance.streaming()
            .sendEffect(player, column, effect, shared);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void place(BlockEvent.PlaceEvent event) {
        if (!(event.player instanceof EntityPlayerMP player)) return;
        var ray = PortalInteraction.activeRay(player, event.world);
        if (ray == null) return;
        PortalNetwork.enqueue(player, () -> {
            int x = event.x, y = event.y, z = event.z;
            if (event.isCanceled() || !event.world.blockExists(x, y, z)
                || event.world.getBlock(x, y, z) != event.placedBlock) return;
            int metadata = event.world.getBlockMetadata(x, y, z);
            if (event.placedBlock == event.blockSnapshot.getReplacedBlock() && metadata == event.blockSnapshot.meta)
                return;
            block(player, ray, Kind.PLACE, x, y, z, event.placedBlock, metadata);
        });
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void activate(PortalUseEvent event) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || !(event.entityPlayer instanceof EntityPlayerMP player)) return;
        var ray = PortalInteraction.activeRay(player, event.world);
        if (ray == null) return;
        int x = event.x, y = event.y, z = event.z;
        var block = event.world.getBlock(x, y, z);
        boolean click = block == Blocks.lever || block == Blocks.stone_button || block == Blocks.wooden_button;
        if (!click && block != Blocks.wooden_door && block != Blocks.trapdoor && block != Blocks.fence_gate) return;
        if (block == Blocks.wooden_door && (event.world.getBlockMetadata(x, y, z) & 8) != 0) y--;
        int bottom = y;
        int before = event.world.getBlockMetadata(x, bottom, z);
        int mask = click ? 8 : 4;
        PortalNetwork.enqueue(player, () -> {
            if (event.isCanceled() || event.useBlock == Result.DENY
                || !event.world.blockExists(x, bottom, z)
                || event.world.getBlock(x, bottom, z) != block) return;
            int after = event.world.getBlockMetadata(x, bottom, z);
            if (((after ^ before) & mask) == 0) return;
            boolean enabled = (after & mask) != 0;
            var kind = click ? (enabled ? Kind.SWITCH_ON : Kind.SWITCH_OFF) : (enabled ? Kind.OPEN : Kind.CLOSE);
            block(player, ray, kind, x, bottom, z, block, after);
        });
    }
}
