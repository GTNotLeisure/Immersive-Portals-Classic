package dev.immersiveportals.classic.server;

import java.util.List;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.IMerchant;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemLilyPad;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemTool;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.DamageSource;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.entity.minecart.MinecartInteractEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.EntityInteractEvent;
import net.minecraftforge.event.entity.player.FillBucketEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fluids.IFluidContainerItem;
import net.minecraftforge.fluids.IFluidHandler;

import cpw.mods.fml.common.eventhandler.Event.Result;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.api.PortalItemUse.Mode;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.api.PortalUseEvent;
import dev.immersiveportals.classic.compat.ConduitMenu;
import dev.immersiveportals.classic.compat.FmlMenu;
import dev.immersiveportals.classic.compat.GregTechTools;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.compat.ModToolCompat;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.MultipartHits;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.compat.StorageInteractions;
import dev.immersiveportals.classic.compat.WaystoneMenu;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.UseMessage.Action;
import dev.immersiveportals.classic.net.UseMessage.Aim;
import dev.immersiveportals.classic.net.UseReply;
import dev.immersiveportals.classic.net.UseReply.Effect;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.portal.PortalRay;

public class PortalInteraction {

    private static final WeakHashMap<EntityPlayerMP, Integer> LAST_ACTION = new WeakHashMap<>();
    private static final ThreadLocal<Target> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<Projection> PROJECTED = new ThreadLocal<>();

    public static void clear() {
        LAST_ACTION.clear();
    }

    public static void forget(EntityPlayerMP player) {
        LAST_ACTION.remove(player);
    }

    private static final ThreadLocal<Target> INSPECTING = new ThreadLocal<>();
    private static final ThreadLocal<Hand> USING = new ThreadLocal<>();
    private static final ThreadLocal<Placement> PLACING = new ThreadLocal<>();
    private static final ThreadLocal<Strike> ATTACKING = new ThreadLocal<>();

    private record Projection(Target target, PortalContext context) {}

    private record Strike(Target target, Warp warp, Vec3D origin) {

        private boolean matches(Entity actor, Entity victim) {
            return target.player() == actor && target.hit().entityHit == victim
                && actor.worldObj == target.view()
                    .source()
                && victim.worldObj == target.world();
        }
    }

    private record Hand(ItemStack stack, Item item, int slot, int size, int variant, GameType mode, boolean sneaking,
        Mode usage, int request) {

        private Hand(EntityPlayerMP player, ItemStack stack, Mode usage, int request) {
            this(
                stack,
                stack == null ? null : stack.getItem(),
                player.inventory.currentItem,
                stack == null ? 0 : stack.stackSize,
                variant(stack),
                player.theItemInWorldManager.getGameType(),
                player.isSneaking(),
                usage,
                request);
        }

        private static int variant(ItemStack stack) {
            return stack != null && stack.getItem() != null && stack.getHasSubtypes() ? stack.getItemDamage() : 0;
        }

        private boolean current(EntityPlayerMP player) {
            return player.inventory.currentItem == slot && player.getHeldItem() == stack
                && (stack == null || item != null && item == stack.getItem()
                    && size > 0
                    && stack.stackSize == size
                    && variant(stack) == variant)
                && player.theItemInWorldManager.getGameType() == mode
                && player.isSneaking() == sneaking;
        }
    }

    private static class Placement {

        private final Hand hand;
        private final ItemStack before;
        private final View view;
        private boolean changed;
        private MovingObjectPosition retraced;
        private TileEntitySign sign;

        private Placement(View view, Hand hand) {
            this.view = view;
            this.hand = hand;
            before = hand.stack()
                .copy();
        }

        private boolean current(EntityPlayerMP player) {
            return player.openContainer == player.inventoryContainer && hand.current(player) && view.current(player);
        }
    }

    public record View(World source, Vec3D eye, Vec3D look, double reach, boolean creative, long revision) {

        private boolean current(EntityPlayerMP player) {
            return player.worldObj == source && DimensionManager.getWorld(player.dimension) == source
                && player.theItemInWorldManager.isCreative() == creative
                && Math.min(16, player.theItemInWorldManager.getBlockReachDistance()) == reach
                && PortalRegistry.get(source)
                    .revision() == revision
                && eye.equals(PortalRay.eye(player))
                && look.equals(PortalRay.point(player.getLookVec()));
        }
    }

    public record Target(EntityPlayerMP player, WorldServer world, PortalRay ray, MovingObjectPosition hit, Block block,
        int metadata, TileEntity tile, View view, Object component) {

        public Target(EntityPlayerMP player, WorldServer world, PortalRay ray, MovingObjectPosition hit, Block block,
            int metadata, TileEntity tile, View view) {
            this(player, world, ray, hit, block, metadata, tile, view, component(tile, hit));
        }

        private static Object component(TileEntity tile, MovingObjectPosition hit) {
            return tile != null && Mods.multipart() ? MultipartHits.component(tile, hit) : null;
        }

        protected boolean hasSelection() {
            return tile == null || !Mods.multipart() || !MultipartHits.host(tile) || component != null;
        }

        public Target(EntityPlayerMP player, WorldServer world, PortalRay ray, MovingObjectPosition hit, Block block,
            int metadata, TileEntity tile) {
            this(player, world, ray, hit, block, metadata, tile, null);
        }

        public Target(EntityPlayerMP player, WorldServer world, PortalRay ray, MovingObjectPosition hit) {
            this(player, world, ray, hit, null);
        }

        public Target(EntityPlayerMP player, WorldServer world, PortalRay ray, MovingObjectPosition hit, View view) {
            this(
                player,
                world,
                ray,
                hit,
                hit.entityHit == null ? world.getBlock(hit.blockX, hit.blockY, hit.blockZ) : null,
                hit.entityHit == null ? world.getBlockMetadata(hit.blockX, hit.blockY, hit.blockZ) : 0,
                hit.entityHit == null ? new Cell(world, hit.blockX, hit.blockY, hit.blockZ).tile() : null,
                view);
        }

        public boolean atBlock(int x, int y, int z) {
            return hit.entityHit == null && hit.blockX == x && hit.blockY == y && hit.blockZ == z;
        }

        public MenuTile menuTile() {
            if (block == null || block == Blocks.air || block.hasTileEntity(metadata) != (tile != null)) return null;
            var address = new MenuTile(world.provider.dimensionId, hit.blockX, hit.blockY, hit.blockZ, block, metadata);
            return address.matches(world, tile) ? address : null;
        }

        private boolean sameHit(MovingObjectPosition other) {
            return other != null && other.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                && atBlock(other.blockX, other.blockY, other.blockZ)
                && hit.sideHit == other.sideHit
                && hit.subHit == other.subHit
                && PortalRay.part(hit) == PortalRay.part(other)
                && component(tile, other) == component
                && other.hitVec != null
                && hit.hitVec.squareDistanceTo(other.hitVec) <= 1e-8;
        }

        private boolean sameBlock() {
            int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
            return world.getBlock(x, y, z) == block && world.getBlockMetadata(x, y, z) == metadata
                && new Cell(world, x, y, z).tile() == tile;
        }

        /**
         * Revalidate every segment after other mods have processed a cancellable interaction.
         */
        public boolean currentBlock(boolean liquids) {
            return ready(player) && hit.entityHit == null
                && (tile == null || !tile.isInvalid())
                && stillTargeted(liquids)
                && sameBlock();
        }

        /**
         * Placement has already changed the ray's first hit, so use the captured route during Forge rollback.
         */
        public boolean routeOpen() {
            return enabled(player) && DimensionManager.getWorld(player.dimension) == player.worldObj
                && (view == null || view.source() == player.worldObj)
                && (PortalContainerSession.anchored(this)
                    || validRoute(ray, PortalRegistry.get(player.worldObj), 1, false, false));
        }

        /*
         * A menu callback can obstruct the ray without changing the portal or the selected machine.
         */
        public boolean menuCurrent() {
            if (PortalContainerSession.anchored(this)) return enabled(player)
                && (hit.entityHit == null ? sameBlock() : PortalEntityMenus.current(player, world, hit.entityHit))
                && (view == null || view.current(player));
            return view != null && enabled(player) && stillTargeted(false);
        }

        private boolean stillTargeted(boolean liquids) {
            if (view != null && view.source() != player.worldObj) return false;
            if (hit.entityHit == null && view != null && view.current(player)) {
                return validRoute(ray, PortalRegistry.get(player.worldObj), 1, true, liquids) && view.current(player);
            }
            var fresh = resolve(
                player,
                ray.face()
                    .portal()
                    .id(),
                liquids);
            if (fresh == null && hit.entityHit != null
                && !liquids
                && PortalContainerSession.tracked(player.openContainer, player)) fresh = approaching(player, ray);
            if (fresh == null || fresh.world != world || !ray.samePath(fresh.ray)) return false;
            return hit.entityHit != null ? hit.entityHit == fresh.hit.entityHit : sameHit(fresh.hit);
        }

        private boolean validRoute(PortalRay leg, PortalRegistry registry, int depth, boolean trace, boolean liquids) {
            var group = leg.face()
                .group();
            if (depth > PortalConfig.maxDepth || !registry.current(leg.face())
                || !group.visibleTo(player.getUniqueID())
                || !leg.usable()) return false;
            if (leg.parent() == null) {
                if (!leg.face()
                    .portal()
                    .dimension()
                    .equals(Integer.toString(player.dimension))) return false;
                var eye = trace ? view.eye() : PortalRay.eye(player);
                if (eye.distanceSquaredTo(leg.entrance()) > 16 * 16
                    || !loaded(player.getServerForPlayer(), eye, leg.entrance())
                    || trace && !leg.clearEntrance(player, eye, liquids)) return false;
            } else if (!validRoute(leg.parent(), registry, depth + 1, trace, liquids)) return false;
            var destination = DimensionManager.getWorld(leg.dimension());
            if (destination == null || leg == ray && destination != world || !loaded(destination, leg)) return false;
            if (!trace) return true;
            var obstacle = leg.traceBlocks(destination, liquids, player);
            if (leg != ray && obstacle != null) return false;
            if (leg == ray && !sameHit(obstacle)) return false;
            var candidates = leg.entities() <= 0 ? List.of()
                : PortalRay.candidates(destination, player, leg.start(), leg.end());
            return leg.pick(player, candidates, obstacle) == obstacle;
        }
    }

    protected static Target currentTarget() {
        var target = CURRENT.get();
        if (target == null) return null;
        var additional = PortalMining.additionalTarget();
        return additional == null ? target : additional;
    }

    public static PortalContext context(EntityPlayerMP player) {
        var target = PortalContainerSession.projection();
        if (target == null) target = INSPECTING.get();
        if (target == null || target.player() != player) return null;
        var view = target.view();
        if (view == null || view.source() != player.worldObj) return null;
        var cached = PROJECTED.get();
        if (cached != null && cached.target() == target) return cached.context();
        var context = PortalContext
            .project(player, target.world(), target.ray(), target.hit(), target.tile(), view.eye(), view.look());
        PROJECTED.set(new Projection(target, context));
        return context;
    }

    protected static void releaseProjection() {
        PROJECTED.remove();
    }

    public static void inspect(Target target, Runnable callback) {
        if (INSPECTING.get() != null || PortalContainerSession.projection() != null
            || target.view() == null
            || !target.view()
                .current(target.player())
            || !target.routeOpen()
            || !canAccess(target)) return;
        INSPECTING.set(target);
        try {
            callback.run();
        } finally {
            INSPECTING.remove();
            releaseProjection();
        }
    }

    public static boolean remote(EntityPlayerMP player) {
        var target = CURRENT.get();
        if (target == null || target.player() != player) return false;
        var hit = target.hit();
        return target.world() != player.worldObj
            || hit.entityHit == null && !PortalStreaming.canOpenTile(player, hit.blockX >> 4, hit.blockZ >> 4);
    }

    public static boolean active(Entity player, World world) {
        var target = CURRENT.get();
        return target != null && target.player() == player && target.world() == world;
    }

    public static boolean activeBlock(World world) {
        var target = CURRENT.get();
        return target != null && target.world() == world && target.hit().entityHit == null;
    }

    public static boolean placing(EntityPlayer player, World world) {
        return PLACING.get() != null && active(player, world);
    }

    public static boolean deferSign(EntityPlayerMP player, TileEntitySign sign) {
        var target = CURRENT.get();
        if (target == null || target.player() != player) return false;
        var world = target.world();
        var placement = PLACING.get();
        if (placement == null || placement.sign != null
            || sign.getWorldObj() != world
            || !world.captureBlockSnapshots
            || !placingAt(player, world, sign.xCoord, sign.yCoord, sign.zCoord)
            || new Cell(world, sign.xCoord, sign.yCoord, sign.zCoord).tile() != sign) return true;
        for (var snapshot : world.capturedBlockSnapshots) {
            if (snapshot.world != world || snapshot.x != sign.xCoord
                || snapshot.y != sign.yCoord
                || snapshot.z != sign.zCoord) continue;
            var before = snapshot.getReplacedBlock();
            if (before != Blocks.standing_sign && before != Blocks.wall_sign) placement.sign = sign;
            break;
        }
        return true;
    }

    public static boolean placingAt(EntityPlayer player, World world, int x, int y, int z) {
        if (!placing(player, world)) return false;
        var hit = CURRENT.get()
            .hit();
        if (hit.entityHit != null || PortalRay.cut(hit)) return false;
        var side = ForgeDirection.getOrientation(hit.sideHit);
        return x == hit.blockX + side.offsetX && y == hit.blockY + side.offsetY && z == hit.blockZ + side.offsetZ;
    }

    public static Vec3 interactionPoint(EntityPlayer player, Entity entity) {
        var target = CURRENT.get();
        if (target == null || target.player() != player
            || target.hit().entityHit != entity
            || target.world() != entity.worldObj
            || ATTACKING.get() != null) return null;
        var hand = USING.get();
        if (hand == null || !hand.current(target.player())
            || !target.view()
                .current(target.player()))
            return null;
        var hit = target.hit().hitVec;
        return Vec3.createVectorHelper(hit.xCoord - entity.posX, hit.yCoord - entity.posY, hit.zCoord - entity.posZ);
    }

    public static PortalRay activeRay(Entity player, World world) {
        return active(player, world) ? CURRENT.get()
            .ray() : null;
    }

    public static PortalRay activeRay(Entity player, TileEntity tile) {
        var target = CURRENT.get();
        return target != null && tile != null
            && target.tile() == tile
            && target.player() == player
            && target.world() == tile.getWorldObj() ? target.ray() : null;
    }

    /**
     * Only substitute placement reads. Forge permission and placement events still see the real player.
     */
    public static float placementYaw(Entity placer, World world, float yaw) {
        var ray = activeRay(placer, world);
        if (ray == null) return yaw;
        var direction = ray.transform()
            .applyDirection(LookAngles.direction(yaw, placer.rotationPitch));
        return (float) LookAngles.yawOf(direction, yaw);
    }

    public static World containerWorld(EntityPlayerMP player, World fallback) {
        var target = CURRENT.get();
        return target != null && target.player() == player
            && target == PortalContainerSession.currentTarget()
            && target.view() != null
            && target.view()
                .source() == fallback
            && player.worldObj == fallback
            && USING.get() != null ? target.world() : fallback;
    }

    public static boolean canOpenMenu(EntityPlayerMP player, int x, int y, int z) {
        var target = CURRENT.get();
        if (target == null || target.player() != player) return !PortalContainerSession.remoteCallback(player);
        return target == PortalContainerSession.currentTarget() && USING.get() != null
            && target.atBlock(x, y, z)
            && target.currentBlock(false)
            && canAccess(target)
            && Protection.allowItem(player, target.world(), x, z);
    }

    public static boolean canOpenMenu(EntityPlayerMP player, IMerchant merchant) {
        var target = CURRENT.get();
        if (target == null || target.player() != player) return !PortalContainerSession.remoteCallback(player);
        if (merchant == null || target != PortalContainerSession.currentTarget() || USING.get() == null) return false;
        if (merchant == target.tile()) {
            var hit = target.hit();
            return canOpenMenu(player, hit.blockX, hit.blockY, hit.blockZ);
        }
        return merchant == target.hit().entityHit && ready(player)
            && target.menuCurrent()
            && canInteract(target, false);
    }

    public static World blockWorld(EntityPlayer player, World fallback, int x, int y, int z) {
        var target = CURRENT.get();
        return target != null && target.player() == player
            && fallback == player.worldObj
            && (target.view() == null || target.view()
                .source() == fallback)
            && (target.atBlock(x, y, z) || PortalMining.additional(player, x, y, z)) ? target.world() : fallback;
    }

    public static MovingObjectPosition itemRay(Item item, EntityPlayer player, World world) {
        var hand = USING.get();
        return hand == null ? null
            : itemRay(
                item,
                player,
                world,
                hand.usage()
                    .liquids());
    }

    public static MovingObjectPosition itemRay(Item item, EntityPlayer player, World world, boolean liquids) {
        var hand = USING.get();
        if (hand == null || hand.item() != item || !active(player, world)) return null;
        var target = CURRENT.get();
        var hit = target.hit();
        if (hit.entityHit != null || !hand.current(target.player())
            || target.view() == null
            || !target.view()
                .current(target.player())
            || !target.currentBlock(liquids)
            || !PortalRay.collidable(world, hit, liquids, !liquids)) return null;
        // Vanilla bucket events and third-party item callbacks receive a mutable trace result.
        return PortalRay.copyHit(hit);
    }

    public static boolean using(EntityPlayer player, World world) {
        return USING.get() != null && active(player, world);
    }

    public static boolean using(EntityPlayerMP player, Entity entity, ItemStack stack, Item item) {
        var hand = USING.get();
        if (hand == null || hand.item() != item
            || stack == null
            || entity == null
            || !active(player, entity.worldObj)
            || CURRENT.get()
                .hit().entityHit != entity)
            return false;
        /*
         * Creative clicks use a copy because a tool can spend its durability during the callback.
         */
        return stack == hand.stack() || ATTACKING.get() == null && hand.mode()
            .isCreative() && stack.getItem() == item;
    }

    public static boolean using(EntityPlayerMP player, World world, ItemStack stack) {
        var hand = USING.get();
        if (hand == null || hand.stack() != stack || !active(player, world) || !hand.current(player)) return false;
        return CURRENT.get()
            .hit().entityHit == null
            && (hand.usage() == Mode.COLLECT || hand.usage() == Mode.PLACE || hand.item() instanceof ItemLilyPad);
    }

    public static boolean menuInput(EntityPlayerMP player) {
        var hand = USING.get();
        return hand != null && (!hand.sneaking() || hand.stack() == null || conduitTool(player))
            && player.inventory.getItemStack() == null
            && hand.current(player);
    }

    private static boolean conduitTool(EntityPlayerMP player) {
        var target = CURRENT.get();
        return target != null && target.player() == player
            && Mods.enderMenus()
            && ConduitMenu.tool(player, target.block());
    }

    protected static boolean openToolMenu(Target target) {
        var player = target.player();
        if (!player.isSneaking() || !conduitTool(player)) return false;
        var hit = target.hit();
        return use(target, new Hand(player, player.getHeldItem(), Mode.DEFAULT, 0), () -> {
            target.block()
                .onBlockClicked(target.world(), hit.blockX, hit.blockY, hit.blockZ, player);
            return true;
        });
    }

    protected static int entityMenuRequest(Target target) {
        var player = target.player();
        return CURRENT.get() == target && PortalContainerSession.currentTarget() == target
            && menuInput(player)
            && ready(player)
            && target.menuCurrent()
            && canInteract(target, false)
                ? USING.get()
                    .request()
                : 0;
    }

    public static boolean tracing(EntityPlayerMP player) {
        var target = USING.get() == null ? INSPECTING.get() : CURRENT.get();
        return target == null ? PortalContainerSession.actionTarget(player) != null : target.player() == player;
    }

    public static boolean acceptsTrace(EntityPlayerMP player, PortalContext context, MovingObjectPosition hit) {
        var hand = USING.get();
        if (hand != null && !hand.current(player)) return false;
        var target = currentTarget();
        if (target == null) target = INSPECTING.get();
        if (target == null) target = PortalContainerSession.actionTarget(player);
        if (target == null || target.player() != player
            || target.world() != context.world()
            || target.ray() != context.ray()
            || target.view() == null
            || !target.view()
                .current(player)
            || !target.routeOpen()
            || !target.sameHit(hit)) return false;
        return target.sameBlock();
    }

    public static void retraced(EntityPlayerMP player, World world, MovingObjectPosition hit) {
        var placement = PLACING.get();
        if (placement != null && active(player, world)
            && CURRENT.get()
                .sameHit(hit))
            placement.retraced = hit;
    }

    public static World placementWorld(EntityPlayerMP player, MovingObjectPosition hit, World original) {
        var placement = PLACING.get();
        if (placement == null || hit == null || placement.retraced != hit) return original;
        var target = CURRENT.get();
        if (target == null || target.player() != player) return original;
        if (!placement.current(player) || !target.sameHit(hit)) throw new IllegalStateException("Stale placement hit");
        return target.world();
    }

    protected static void continueHarvest(Target target, Runnable step) {
        if (CURRENT.get() != null) return;
        CURRENT.set(target);
        try {
            step.run();
        } finally {
            CURRENT.remove();
            releaseProjection();
            finish(target);
        }
    }

    private static void finish(Target target) {
        var player = target.player();
        if (player.openContainer != player.inventoryContainer) PortalContainerSession.track(target);
        if (player.openContainer == player.inventoryContainer) player.inventoryContainer.detectAndSendChanges();
    }

    public static void use(EntityPlayerMP player, UUID expectedFace) {
        perform(player, expectedFace, Action.USE, null);
    }

    public static void perform(EntityPlayerMP player, UUID expectedFace, Action action, Aim aim) {
        perform(player, expectedFace, action, aim, 0);
    }

    protected static boolean enabled(EntityPlayerMP player) {
        return PortalConfig.useThroughPortals && player.isEntityAlive() && !player.isPlayerSleeping();
    }

    private static boolean ready(EntityPlayerMP player) {
        return enabled(player) && player.openContainer == player.inventoryContainer
            && !player.isUsingItem()
            && !PortalRay.editing(player);
    }

    public static void perform(EntityPlayerMP player, UUID expectedFace, Action action, Aim aim, int request) {
        if (action == Action.STOP) {
            PortalMining.stop(player);
            return;
        }
        if (!ready(player) || CURRENT.get() != null || INSPECTING.get() != null) return;
        boolean machine = action == Action.USE_MACHINE;
        if (machine) {
            if (aim == null || aim.y() < 0 || player.getHeldItem() != null || player.isSneaking()) return;
            action = Action.USE;
        }
        int tick = MinecraftServer.getServer()
            .getTickCounter();
        if (LAST_ACTION.getOrDefault(player, tick - 1) == tick) return;
        LAST_ACTION.put(player, tick);
        var melee = (action == Action.ATTACK || action == Action.USE) && aim != null && aim.y() == -1
            ? ImmersivePortals.instance.streaming()
                .melee(player)
            : null;
        var usage = action == Action.USE ? PortalRay.itemMode(player) : Mode.DEFAULT;
        var target = usage == Mode.DISABLED ? null : resolve(player, expectedFace, usage.liquids(), melee);
        if (target == null
            || usage == Mode.PLAYER && !StorageInteractions.storage(target.block())
                && !PortalRay.feeding(player, target.hit().entityHit)
            || (aim != null ? !aim.matches(player.inventory.currentItem, target.hit())
                : action != Action.USE || target.hit().entityHit != null || player.getHeldItem() != null)) {
            PortalMining.stop(player);
            return;
        }
        if (action == Action.USE || action == Action.PICK || target.hit().entityHit != null) PortalMining.stop(player);
        PortalSigns.forget(player);
        player.func_143004_u();
        var held = action == Action.USE ? player.getHeldItem() : null;
        var before = request == 0 ? null : ItemStack.copyItemStack(held);
        Effect effect = null;
        CURRENT.set(target);
        try {
            if (action == Action.PICK) PortalPick.pick(target);
            else if (target.hit().entityHit != null) interactEntity(target, action, usage, request);
            else if (action == Action.USE) effect = useBlock(target, machine, usage);
            else PortalMining.mine(target, tick, action == Action.MINE);
        } finally {
            CURRENT.remove();
            releaseProjection();
            // GT's native block callback already posts the destroy event. Mirror the vanilla packet's slot cleanup.
            if (held != null && held.stackSize <= 0 && player.getHeldItem() == held) {
                player.inventory.setInventorySlotContents(player.inventory.currentItem, null);
            }
            finish(target);
        }
        if (request == 0 || effect == null) return;
        if (effect == Effect.AIR && (held == null || held != player.getHeldItem()
            || !ItemStack.areItemStacksEqual(held, before)
            || player.openContainer != player.inventoryContainer
            || player.isUsingItem()
            || !target.view()
                .current(player)))
            return;
        PortalNetwork.send(new UseReply(request, effect), player);
    }

    public static Target resolve(EntityPlayerMP player, UUID expectedFace, boolean liquids) {
        return resolve(player, expectedFace, liquids, null);
    }

    private static Target resolve(EntityPlayerMP player, UUID expectedFace, boolean liquids, PortalMelee melee) {
        return resolve(player, expectedFace, liquids, melee, null);
    }

    protected static Target approaching(EntityPlayerMP player, PortalRay path) {
        if (path.parent() != null) return null;
        var from = PortalMenuTravel.approach(player, path.face());
        return from == null ? null
            : resolve(
                player,
                path.face()
                    .portal()
                    .id(),
                false,
                null,
                from);
    }

    private static Target resolve(EntityPlayerMP player, UUID expectedFace, boolean liquids, PortalMelee melee,
        Vec3D approach) {
        double blocks = Math.min(16, player.theItemInWorldManager.getBlockReachDistance());
        if (!Double.isFinite(blocks) || blocks <= 0) return null;
        double entities = PortalRay.entityReach(blocks, player.theItemInWorldManager.isCreative());
        var current = PortalRay.eye(player);
        var eye = approach == null ? current : approach;
        var registry = PortalRegistry.get(player.worldObj);
        var view = new View(
            player.worldObj,
            current,
            PortalRay.point(player.getLookVec()),
            blocks,
            player.theItemInWorldManager.isCreative(),
            registry.revision());
        var faces = registry.nearby(player.dimension, eye, Math.max(blocks, entities));
        var ray = PortalRay.castFromPlayer(player, faces, eye, view.look(), blocks, entities);
        if (ray == null || !loaded(player.getServerForPlayer(), eye, ray.entrance())
            || !ray.clearEntrance(player, eye, liquids)) return null;
        for (int depth = 1; depth <= PortalConfig.maxDepth && ray.usable(); depth++) {
            int dimension = ray.dimension();
            var world = DimensionManager.getWorld(dimension);
            if (world == null) return null;
            var next = ray.continuation(player, registry.nearby(dimension, ray.start(), ray.reach()));
            if (next != null) ray = next.parent();
            if (!loaded(world, ray)) return null;
            var block = ray.traceBlocks(world, liquids, player);
            var candidates = ray.entities() <= 0 ? List.of()
                : PortalRay.candidates(world, player, ray.start(), ray.end());
            var hit = ray.pick(player, candidates, block);
            if (melee != null && (hit == null || hit.entityHit == null)
                && ray.face()
                    .portal()
                    .id()
                    .equals(expectedFace))
                hit = melee.pick(player, world, ray, candidates, block, registry);
            // An out-of-reach block still occludes a door within entity reach.
            if (next != null && hit == null && block == null) {
                ray = next;
                continue;
            }
            if (hit == null || !ray.face()
                .portal()
                .id()
                .equals(expectedFace)) return null;
            if (hit.entityHit == null
                && (hit.sideHit < 0 || hit.sideHit > 5 || !world.blockExists(hit.blockX, hit.blockY, hit.blockZ)))
                return null;
            if (!view.current(player) || DimensionManager.getWorld(dimension) != world) return null;
            var target = new Target(player, world, ray, hit, view);
            if (target.block != null && target.block.hasTileEntity(target.metadata)
                && target.tile == null
                && !(Mods.waystones() && WaystoneMenu.upper(target))) return null;
            return target.hasSelection() ? target : null;
        }
        return null;
    }

    public static boolean loaded(WorldServer world, PortalRay ray) {
        return loaded(world, ray.start(), ray.end());
    }

    protected static boolean loaded(WorldServer world, Vec3D start, Vec3D end) {
        int x0 = MathHelper.floor_double(start.x()) >> 4;
        int x1 = MathHelper.floor_double(end.x()) >> 4;
        int z0 = MathHelper.floor_double(start.z()) >> 4;
        int z1 = MathHelper.floor_double(end.z()) >> 4;
        for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) {
            for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++) {
                if (Cell.loadedColumn(world, x, z) == null) return false;
            }
        }
        return true;
    }

    private static void interactEntity(Target target, Action action, Mode usage, int request) {
        var player = target.player();
        var entity = target.hit().entityHit;
        boolean attack = action == Action.ATTACK;
        if (action == Action.MINE || !canInteract(target, attack)) return;
        var hand = new Hand(player, player.getHeldItem(), usage, request);
        if (!hand.current(player)) return;
        USING.set(hand);
        try {
            if (attack) {
                var warp = target.ray()
                    .transform();
                ATTACKING.set(
                    new Strike(
                        target,
                        warp,
                        warp.applyPoint(
                            target.view()
                                .eye())));
                player.attackTargetEntityWithCurrentItem(entity);
            } else PortalContainerSession.activate(target, () -> player.interactWith(entity));
        } finally {
            if (attack) ATTACKING.remove();
            USING.remove();
        }
    }

    private static boolean use(Target target, Hand hand, BooleanSupplier action) {
        USING.set(hand);
        try {
            return PortalContainerSession.activate(target, action);
        } finally {
            USING.remove();
        }
    }

    /**
     * Only the direct player hit uses the projected eye. Nested thorns, projectiles and explosions keep their sources.
     */
    public static Vec3D meleeOrigin(Entity victim, DamageSource source) {
        var strike = ATTACKING.get();
        return strike != null && "player".equals(source.damageType)
            && strike.matches(source.getEntity(), victim)
            && source.getSourceOfDamage() == strike.target()
                .player() ? strike.origin() : null;
    }

    /**
     * Transform the sprint or enchantment impulse without scaling its strength or rotating the native upward boost.
     */
    public static Vec3D meleeImpulse(Entity actor, Entity victim, double x, double z) {
        var strike = ATTACKING.get();
        if (strike == null || !strike.matches(actor, victim)) return null;
        var impulse = strike.warp()
            .applyDirection(new Vec3D(x, 0, z));
        return new Vec3D(impulse.x(), 0, impulse.z());
    }

    private static boolean canInteract(Target target, boolean attack) {
        var player = target.player();
        var world = target.world();
        var entity = target.hit().entityHit;
        if (entity == player || entity.worldObj != world
            || world.getEntityByID(entity.getEntityId()) != entity
            || !entity.isEntityAlive()
            || entity instanceof EntityItem
            || entity instanceof EntityXPOrb
            || entity instanceof EntityArrow) return false;
        int x = MathHelper.floor_double(entity.posX);
        int y = MathHelper.floor_double(entity.posY);
        int z = MathHelper.floor_double(entity.posZ);
        if (Cell.loadedColumn(world, x >> 4, z >> 4) == null) return false;
        if (attack) {
            if (entity instanceof EntityPlayerMP other && (!world.func_73046_m()
                .isPVPEnabled() || !player.canAttackPlayer(other))) return false;
            return Protection.allowEntity(player, entity);
        }
        var held = player.getHeldItem();
        return (held == null || held.getItem() != Items.lead) && Protection.allowUse(player, world, x, y, z)
            && Protection.allowItem(player, world, x, z);
    }

    private static boolean entityChanged(EntityPlayer actor, Entity entity, boolean attack) {
        var target = CURRENT.get();
        if (target == null || entity == null || target.player() != actor || target.hit().entityHit != entity)
            return false;
        var hand = USING.get();
        var player = target.player();
        if (hand == null || !hand.current(player)
            || !ready(player)
            || !attack && PortalRay.itemMode(player) != hand.usage()
            || !canInteract(target, attack)) return true;
        var melee = ImmersivePortals.instance.streaming()
            .melee(player);
        var fresh = resolve(
            player,
            target.ray()
                .face()
                .portal()
                .id(),
            hand.usage()
                .liquids(),
            melee);
        return fresh == null || fresh.world() != target.world()
            || fresh.hit().entityHit != entity
            || !target.ray()
                .samePath(fresh.ray());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void interacting(EntityInteractEvent event) {
        if (entityChanged(event.entityPlayer, event.target, false)) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void interactingCart(MinecartInteractEvent event) {
        if (entityChanged(event.player, event.minecart, false)) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void attacking(AttackEntityEvent event) {
        if (entityChanged(event.entityPlayer, event.target, true)) event.setCanceled(true);
    }

    public static boolean canAccess(Target target) {
        var world = target.world();
        var player = target.player();
        var hit = target.hit();
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        if (hit.entityHit != null || !new Cell(world, x, y, z).loaded() || !Protection.allowUse(player, world, x, y, z))
            return false;
        var block = world.getBlock(x, y, z);
        if (block != Blocks.chest && block != Blocks.trapped_chest) return true;
        // A double chest may cross a chunk or claim boundary.
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            if (side.offsetY != 0) continue;
            int adjacentX = x + side.offsetX, adjacentZ = z + side.offsetZ;
            if (Cell.loadedColumn(world, adjacentX >> 4, adjacentZ >> 4) == null) return false;
            if (world.getBlock(adjacentX, y, adjacentZ) == block
                && !Protection.allowUse(player, world, adjacentX, y, adjacentZ)) return false;
        }
        return true;
    }

    private static Effect useBlock(Target target, boolean machine, Mode usage) {
        var player = target.player();
        var hit = target.hit();
        var world = target.world();
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        var stack = player.getHeldItem();
        var hand = new Hand(player, stack, usage, 0);
        var block = target.block();
        if (!hand.current(player) || !allowedToUse(target, hand)
            || block.isAir(world, x, y, z)
            || machine && !MachineMenus.supported(block)) return null;

        var event = new PortalUseEvent(
            player,
            world,
            target.ray()
                .face(),
            hit);
        if (MinecraftForge.EVENT_BUS.post(event) || event.useBlock == Result.DENY && event.useItem != Result.ALLOW
            || !canContinue(target, hand)) return null;
        float dx = (float) (hit.hitVec.xCoord - x);
        float dy = (float) (hit.hitVec.yCoord - y);
        float dz = (float) (hit.hitVec.zCoord - z);
        boolean noClientTile = needsClientTile(world, block, x, y, z) && remote(player);
        boolean canEdit = Protection.allowEdit(player, world, x, y, z);
        if (machine && (!noClientTile || !canEdit || event.useBlock == Result.DENY || event.useItem == Result.DENY))
            return null;

        boolean againstTile = noClientTile && hand.sneaking() && hand.item() instanceof ItemBlock;
        boolean dedicated = ModToolCompat.isModTool(stack);
        boolean tool = dedicated || hand.item() instanceof ItemTool;
        boolean allowItem = event.useItem != Result.DENY;
        if (!allowItem && stack != null
            && (tool || noClientTile || StorageInteractions.storage(block) || MachineMenus.gregTech(block)))
            return null;
        if (!canEdit && (tool || noClientTile && !againstTile
            || stack != null && MachineMenus.gregTech(block) && !(hand.item() instanceof ItemBlock))) return null;
        // Match Forge ordering. Item callbacks can consume the click, swap tools or open a menu.
        if (stack != null && allowItem && canEdit && !againstTile) {
            if (use(
                target,
                hand,
                () -> hand.item()
                    .onItemUseFirst(stack, player, world, x, y, z, hit.sideHit, dx, dy, dz))) {
                if (stack.stackSize <= 0 && player.getHeldItem() == stack) player.destroyCurrentEquippedItem();
                return Effect.SWING;
            }
            if (!canContinue(target, hand)) return null;
        }

        if (event.useBlock != Result.DENY && !againstTile) {
            boolean checkTool = noClientTile && stack != null && (dedicated || GregTechTools.machine(block));
            boolean compatible = checkTool
                && PortalContainerSession.activate(target, () -> ModToolCompat.canActivateBlock(target, block, stack));
            boolean checkSneak = hand.sneaking() && stack != null && !compatible;
            boolean activate = !checkSneak || use(
                target,
                hand,
                () -> hand.item()
                    .doesSneakBypassUse(world, x, y, z, player));
            if ((checkTool || checkSneak) && !canContinue(target, hand)) return null;
            if (activate && Mods.waystones() && WaystoneMenu.handles(block)) {
                if (!canEdit || player.inventory.getItemStack() != null) return null;
                return use(target, hand, () -> WaystoneMenu.activate(target, dx, dy, dz)) ? Effect.SWING : null;
            }
            boolean menu = noClientTile && (!hand.sneaking() || stack == null)
                && player.inventory.getItemStack() == null
                && !compatible
                && !dedicated
                && (usage == Mode.DEFAULT || usage == Mode.BLOCK);
            boolean machineMenu = menu && MachineMenus.supported(block);
            if (machine || machineMenu && stack != null) {
                boolean opened = use(
                    target,
                    hand,
                    () -> MachineMenus.activate(
                        target,
                        () -> block.onBlockActivated(world, x, y, z, player, hit.sideHit, dx, dy, dz)));
                return opened ? Effect.SWING : null;
            }
            if (activate && noClientTile) {
                activate = compatible || event.allowsServerActivation()
                    || target.component() != null
                    || menu && !machineMenu && FmlMenu.canActivate(block, target.tile());
            }
            if (activate) {
                if (block == Blocks.bed || block == Blocks.command_block
                    || !hand.current(player)
                    || (noClientTile || tool) && !Protection.allowEdit(player, world, x, y, z)) return null;
                if (use(target, hand, () -> block.onBlockActivated(world, x, y, z, player, hit.sideHit, dx, dy, dz)))
                    return Effect.SWING;
                if (!canContinue(target, hand)) return null;
            }
        }
        if (!allowItem || stack == null || !canEdit && !(hand.item() instanceof ItemBlock)) return null;
        boolean tank = usage == Mode.FLUID && target.tile() instanceof IFluidHandler
            && hand.item() instanceof IFluidContainerItem;
        if (noClientTile && !againstTile
            && !tool
            && !tank
            && event.useItem != Result.ALLOW
            && !(target.component() != null && Mods.multipart() && MultipartHits.placement(hand.item()))) return null;
        return useItem(target, hand, tool || tank, dx, dy, dz);
    }

    private static Effect useItem(Target target, Hand hand, boolean tool, float dx, float dy, float dz) {
        var player = target.player();
        var hit = target.hit();
        var world = target.world();
        var item = hand.item();
        var mode = hand.usage();
        boolean collect = mode == Mode.COLLECT;
        var side = collect || tool || replaces(target, item) ? ForgeDirection.UNKNOWN
            : item instanceof ItemLilyPad ? ForgeDirection.UP : ForgeDirection.getOrientation(hit.sideHit);
        int px = hit.blockX + side.offsetX, py = hit.blockY + side.offsetY, pz = hit.blockZ + side.offsetZ;
        if (!canPlace(target, hand, px, py, pz)) return null;
        if (collect || mode == Mode.PLACE || item instanceof ItemLilyPad) {
            // These vanilla items issue a second ray in onItemRightClick. Restrict its replacement to this call.
            use(target, hand, () -> player.theItemInWorldManager.tryUseItem(player, world, hand.stack()));
            return null;
        }
        return place(target, hand, dx, dy, dz);
    }

    private static boolean replaces(Target target, Item item) {
        if (!(item instanceof ItemBlock) || item instanceof ItemLilyPad) return false;
        var block = target.block();
        var hit = target.hit();
        return block == Blocks.snow_layer && (target.metadata() & 7) == 0 || block == Blocks.vine
            || block == Blocks.tallgrass
            || block == Blocks.deadbush
            || block.isReplaceable(target.world(), hit.blockX, hit.blockY, hit.blockZ);
    }

    private static boolean canPlace(Target target, Hand hand, int x, int y, int z) {
        var world = target.world();
        var player = target.player();
        if (PortalRay.cut(target.hit()) && !target.atBlock(x, y, z)) return false;
        return hand.current(player) && new Cell(world, x, y, z).loaded()
            && Protection.allowEdit(player, world, x, y, z)
            && Protection.allowItem(player, world, x, z)
            && player.canPlayerEdit(x, y, z, target.hit().sideHit, hand.stack())
            && !world.captureBlockSnapshots
            && !world.restoringBlockSnapshots
            && world.capturedBlockSnapshots.isEmpty();
    }

    /**
     * A mod may replace the target, swap the held item or open its own menu while returning false.
     */
    private static boolean canContinue(Target target, Hand hand) {
        var player = target.player();
        return hand.current(player) && PortalRay.itemMode(player) == hand.usage()
            && target.currentBlock(
                hand.usage()
                    .liquids())
            && allowedToUse(target, hand);
    }

    private static boolean allowedToUse(Target target, Hand hand) {
        var player = target.player();
        var hit = target.hit();
        return canAccess(target) && StorageInteractions.canClick(target)
            && Protection.allowItem(player, target.world(), hit.blockX, hit.blockZ)
            && player.canPlayerEdit(hit.blockX, hit.blockY, hit.blockZ, hit.sideHit, hand.stack());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void filling(FillBucketEvent event) {
        var target = CURRENT.get();
        var hand = USING.get();
        if (target == null || hand == null
            || target.player() != event.entityPlayer
            || event.world != target.world()
            || hand.stack() != event.current
            || target.hit().entityHit != null) return;
        var hit = event.target;
        var original = target.hit();
        var side = hand.usage() == Mode.COLLECT ? ForgeDirection.UNKNOWN
            : ForgeDirection.getOrientation(original.sideHit);
        // ALLOW means a listener has already carried out the transfer and may have removed the source.
        if (event.getResult() == Result.DENY || !target.sameHit(hit)
            || !canPlace(target, hand, hit.blockX + side.offsetX, hit.blockY + side.offsetY, hit.blockZ + side.offsetZ)
            || !(event.getResult() == Result.ALLOW ? target.routeOpen() : canContinue(target, hand)))
            event.setCanceled(true);
    }

    public static boolean needsClientTile(WorldServer world, Block block, int x, int y, int z) {
        if (!block.hasTileEntity(world.getBlockMetadata(x, y, z))) return false;
        return block != Blocks.chest && block != Blocks.trapped_chest
            && block != Blocks.ender_chest
            && block != Blocks.furnace
            && block != Blocks.lit_furnace
            && block != Blocks.hopper
            && block != Blocks.dispenser
            && block != Blocks.dropper
            && block != Blocks.brewing_stand
            && block != Blocks.beacon
            && !MachineMenus.replacedBeacon(block)
            && block != Blocks.enchanting_table
            && block != Blocks.noteblock
            && block != Blocks.jukebox
            && block != Blocks.flower_pot
            && block != Blocks.unpowered_comparator
            && block != Blocks.powered_comparator
            && block != Blocks.daylight_detector;
    }

    private static Effect place(Target target, Hand hand, float dx, float dy, float dz) {
        var player = target.player();
        var hit = target.hit();
        var world = target.world();
        var stack = hand.stack();
        var placement = new Placement(target.view(), hand);
        boolean placed;
        PLACING.set(placement);
        try {
            placed = use(
                target,
                hand,
                () -> stack
                    .tryPlaceItemIntoWorld(player, world, hit.blockX, hit.blockY, hit.blockZ, hit.sideHit, dx, dy, dz));
        } finally {
            PLACING.remove();
            world.captureBlockSnapshots = false;
            world.restoringBlockSnapshots = false;
            world.capturedBlockSnapshots.clear();
            if (hand.mode()
                .isCreative() && stack.getItem() == hand.item()) {
                stack.setItemDamage(placement.before.getItemDamage());
                stack.stackSize = placement.before.stackSize;
            }
            if (stack.stackSize <= 0 && player.getHeldItem() == stack) player.destroyCurrentEquippedItem();
        }
        if (placed) {
            if (placement.sign != null && placement.changed) PortalSigns.open(target, placement.sign, placement.before);
            return Effect.SWING;
        }
        if (placement.changed || hand.item() instanceof ItemBlock
            || !placement.current(player)
            || !ItemStack.areItemStacksEqual(stack, placement.before)
            || !canContinue(target, hand)) return null;
        return Effect.AIR;
    }

    public static void rollback(EntityPlayer player, World world, ItemStack stack) {
        if (!world.captureBlockSnapshots || !active(player, world) || world.capturedBlockSnapshots.isEmpty()) return;
        var placement = PLACING.get();
        if (placement == null || placement.hand.stack() != stack) return;
        world.captureBlockSnapshots = false;
        try {
            restore(player, world, stack, placement, world.capturedBlockSnapshots, null);
        } finally {
            world.capturedBlockSnapshots.clear();
        }
    }

    /*
     * Forge clears the world's capture list before posting either placement event.
     */
    public static void failedPlacement(EntityPlayer player, ItemStack stack, List<BlockSnapshot> snapshots,
        Throwable failure) {
        var placement = PLACING.get();
        if (placement == null || placement.hand.stack() != stack || snapshots.isEmpty()) return;
        var world = snapshots.get(0).world;
        if (!active(player, world)) return;
        try {
            restore(player, world, stack, placement, snapshots, failure);
        } catch (RuntimeException | LinkageError recovery) {
            if (recovery != failure) failure.addSuppressed(recovery);
        }
    }

    private static void restore(EntityPlayer player, World world, ItemStack stack, Placement placement,
        List<BlockSnapshot> snapshots, Throwable failure) {
        placement.changed = true;
        var before = placement.before;
        boolean restored = true;
        boolean capturing = world.captureBlockSnapshots;
        boolean restoring = world.restoringBlockSnapshots;
        world.captureBlockSnapshots = false;
        world.restoringBlockSnapshots = true;
        try {
            for (int i = snapshots.size() - 1; i >= 0; i--) {
                var previous = snapshots.get(i);
                try {
                    if (previous.world != world || !previous.restore(true, false)
                        || world.getBlock(previous.x, previous.y, previous.z) != previous.getReplacedBlock()
                        || world.getBlockMetadata(previous.x, previous.y, previous.z) != previous.meta)
                        restored = false;
                } catch (RuntimeException | LinkageError recovery) {
                    if (failure == null) throw recovery;
                    if (recovery != failure) failure.addSuppressed(recovery);
                    restored = false;
                }
            }
        } finally {
            world.captureBlockSnapshots = capturing;
            world.restoringBlockSnapshots = restoring;
        }
        if (restored && player.inventory.currentItem == placement.hand.slot()
            && player.getHeldItem() == stack
            && stack.getItem() == before.getItem()) {
            stack.setItemDamage(before.getItemDamage());
            stack.stackSize = before.stackSize;
            stack.setTagCompound(before.getTagCompound());
        }
    }

    /**
     * Forge owns snapshot rollback. Check every affected block, including the second half of a door or bed.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void placing(BlockEvent.PlaceEvent event) {
        var target = CURRENT.get();
        if (target == null || target.player() != event.player) return;
        var placement = PLACING.get();
        if (placement != null) placement.changed = true;
        if (event.isCanceled()) return;
        if (!target.routeOpen() || placement != null && !placement.current(target.player())) {
            event.setCanceled(true);
            return;
        }
        if (event instanceof BlockEvent.MultiPlaceEvent multi) {
            for (BlockSnapshot snapshot : multi.getReplacedBlockSnapshots()) {
                if (!allowed(target, snapshot)) {
                    event.setCanceled(true);
                    return;
                }
            }
        } else if (!allowed(target, event.blockSnapshot)) event.setCanceled(true);
    }

    private static boolean allowed(Target target, BlockSnapshot snapshot) {
        var player = target.player();
        var world = target.world();
        var placement = PLACING.get();
        var held = placement == null ? player.getHeldItem() : placement.before;
        if (PortalRay.cut(target.hit()) && !target.atBlock(snapshot.x, snapshot.y, snapshot.z)) return false;
        return world == snapshot.world && new Cell(world, snapshot.x, snapshot.y, snapshot.z).loaded()
            && Protection.allowEdit(player, world, snapshot.x, snapshot.y, snapshot.z)
            && Protection.allowItem(player, world, snapshot.x, snapshot.z, held)
            && player.canPlayerEdit(snapshot.x, snapshot.y, snapshot.z, target.hit().sideHit, held);
    }
}
