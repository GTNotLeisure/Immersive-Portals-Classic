package dev.immersiveportals.classic.server;

import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import net.minecraft.block.Block;
import net.minecraft.block.BlockBed;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.BlockPistonBase;
import net.minecraft.block.BlockPistonExtension;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.Action;
import net.minecraftforge.event.world.BlockEvent;

import cpw.mods.fml.common.eventhandler.Event.Result;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.api.PortalItemUse;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.api.PortalUseEvent;
import dev.immersiveportals.classic.compat.MultipartHits;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.compat.SectionIds;
import dev.immersiveportals.classic.compat.StorageInteractions;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.net.BlockEffectMessage.Kind;
import dev.immersiveportals.classic.net.MiningMessage;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.UseMessage.Aim;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction.Target;

public class PortalMining {

    private static final boolean DEBUG = Boolean.getBoolean("ipclassic.debugInteractions");
    // Brief client stalls can delay held clicks. Only validated clicks add damage, and a release still stops
    // immediately.
    private static final int INPUT_TIMEOUT_TICKS = 8;
    private static final int MAX_FOLLOW_UP_TICKS = 640;
    private static final int EXTRA_EFFECTS = 15;
    private static final WeakHashMap<EntityPlayerMP, Progress> ACTIVE = new WeakHashMap<>();
    private static final WeakHashMap<EntityPlayerMP, Integer> DELAY = new WeakHashMap<>();

    private static final ThreadLocal<Target> ADDITIONAL = new ThreadLocal<>();
    private static final ThreadLocal<Target> HARVEST_CHECK = new ThreadLocal<>();

    public static void clear() {
        ACTIVE.clear();
        DELAY.clear();
    }

    private static class Progress {

        private final Target anchor;

        private final PortalRay path;
        private final WeakReference<WorldServer> destination;
        private final int dimension;
        private final int x;
        private final int y;
        private final int z;
        private final int part;
        private int side;
        private final Block block;
        private final WeakReference<TileEntity> tile;
        private final WeakReference<Object> component;
        private final int metadata;
        private final int slot;
        private final GameType mode;
        private final ItemStack tool;
        private final Item item;
        private int lastTick;
        private int lastImpact;
        private float damage;
        private int stage = -1;
        private int followUpTicks;
        private int effectCount;
        private boolean exhausted;
        private boolean silent;

        private Progress(Target target, Block block) {
            this(target, block, null);
        }

        private Progress(Target target, Block block, Target anchor) {
            this.anchor = anchor;
            path = target.ray();
            destination = new WeakReference<>(target.world());
            dimension = target.ray()
                .dimension();
            x = target.hit().blockX;
            y = target.hit().blockY;
            z = target.hit().blockZ;
            part = PortalRay.part(target.hit());
            side = target.hit().sideHit;
            this.block = block;
            metadata = target.metadata();
            tile = target.tile() == null ? null : new WeakReference<>(target.tile());
            component = target.component() == null ? null : new WeakReference<>(target.component());
            slot = target.player().inventory.currentItem;
            mode = target.player().theItemInWorldManager.getGameType();
            // Keep the live stack, as vanilla does. Electric tools can update their charge while mining.
            tool = target.player()
                .getHeldItem();
            item = tool == null ? null : tool.getItem();
        }

        private boolean current(Target target) {
            if (anchor == null) return target.currentBlock(false);
            if (!additional(target.player(), x, y, z) || !anchor.currentBlock(false)
                || !new Cell(target.world(), x, y, z).loaded()) return false;
            return target.world()
                .getBlock(x, y, z) == target.block()
                && target.world()
                    .getBlockMetadata(x, y, z) == target.metadata()
                && new Cell(target.world(), x, y, z).tile() == target.tile()
                && (target.tile() == null || !target.tile()
                    .isInvalid());
        }

        private boolean equipped(EntityPlayerMP player) {
            return player.theItemInWorldManager.getGameType() == mode && player.inventory.currentItem == slot
                && player.getHeldItem() == tool
                && (tool == null || tool.getItem() == item && tool.stackSize > 0);
        }

        private boolean matches(Target target, Block current, int tick) {
            return target.world() == destination.get() && target.atBlock(x, y, z)
                && PortalRay.part(target.hit()) == part
                && (component == null ? target.component() == null
                    : target.component() != null && component.get() == target.component())
                && target.ray()
                    .samePath(path)
                && target.ray()
                    .dimension() == dimension
                && current == block
                && metadata == target.metadata()
                && (tile == null ? target.tile() == null : target.tile() != null && target.tile() == tile.get())
                && equipped(target.player())
                && tick - lastTick <= INPUT_TIMEOUT_TICKS;
        }

        private boolean waiting(EntityPlayerMP player, int tick) {
            if (!PortalConfig.useThroughPortals || tick - lastTick > INPUT_TIMEOUT_TICKS
                || !player.isEntityAlive()
                || player.isPlayerSleeping()
                || player.isUsingItem()
                || player.openContainer != player.inventoryContainer
                || !equipped(player)
                || PortalRay.editing(player)) return false;
            var world = destination.get();
            if (world == null || DimensionManager.getWorld(dimension) != world) return false;
            var registry = PortalRegistry.get(player.worldObj);
            int depth = 0;
            for (var leg = path; leg != null; leg = leg.parent()) {
                var group = leg.face()
                    .group();
                if (++depth > PortalConfig.maxDepth || !registry.current(leg.face())
                    || !group.visibleTo(player.getUniqueID())
                    || !leg.usable()
                    || DimensionManager.getWorld(leg.dimension()) == null) return false;
                if (leg.parent() == null && !leg.face()
                    .portal()
                    .dimension()
                    .equals(Integer.toString(player.dimension))) return false;
            }
            // A stalled input may retain a crack overlay but never earns progress between validated clicks.
            var cell = new Cell(world, x, y, z);
            if (!cell.loaded() || world.getBlock(x, y, z) != block || world.getBlockMetadata(x, y, z) != metadata)
                return false;
            var current = cell.tile();
            if (component != null && (component.get() == null || !MultipartHits.contains(current, component.get())))
                return false;
            return tile == null ? current == null : current != null && current == tile.get();
        }

        private void update(EntityPlayerMP player, int next) {
            update(player, next, side);
        }

        private void update(EntityPlayerMP player, int next, int surface) {
            if (stage == next && side == surface) return;
            side = surface;
            /*
             * Moving to a different face of the same part keeps the damage and only refreshes the actor's overlay.
             */
            if (stage != next) {
                stage = next;
                var world = destination.get();
                if (world != null && DimensionManager.getWorld(dimension) == world)
                    world.destroyBlockInWorldPartially(player.getEntityId(), x, y, z, stage);
            }
            var connection = player.playerNetServerHandler;
            if (connection != null && connection.netManager.isChannelOpen()) PortalNetwork.send(
                new MiningMessage(
                    path.face()
                        .portal()
                        .id(),
                    new Aim(slot, x, y, z, side, part),
                    stage),
                player);
        }
    }

    private static class Harvest implements PortalHarvest.Action {

        private final Target focus;
        private final Progress progress;
        private final Cell center;
        private final BlockEvent.BreakEvent event;
        private boolean open = true;
        private boolean processing;
        private PortalHarvest continuation;

        private Harvest(Target focus, Progress progress, BlockEvent.BreakEvent event) {
            this.event = event;
            this.focus = focus;
            this.progress = progress;
            center = new Cell(focus.world(), progress.x, progress.y, progress.z);
        }

        @Override
        public EntityPlayerMP player() {
            return focus.player();
        }

        @Override
        public Cell target() {
            return center;
        }

        @Override
        public MovingObjectPosition hit() {
            return PortalRay.copyHit(focus.hit());
        }

        @Override
        public int side() {
            return focus.hit().sideHit;
        }

        @Override
        public float yaw() {
            return PortalInteraction.placementYaw(player(), center.world(), player().rotationYaw);
        }

        @Override
        public boolean additional() {
            return progress.anchor != null;
        }

        @Override
        public boolean current() {
            return open && !processing
                && continuation == null
                && !progress.exhausted
                && !event.isCanceled()
                && PortalInteraction.active(player(), center.world())
                && canContinue(focus, progress);
        }

        @Override
        public boolean harvest(int x, int y, int z, Predicate<Cell> eligible) {
            if (!open || processing
                || continuation != null
                || additional()
                || eligible == null
                || progress.exhausted
                || event.isCanceled()
                || focus.atBlock(x, y, z)
                || !PortalInteraction.active(player(), center.world())
                || !progress.equipped(player())) return false;
            var world = center.world();
            var cell = new Cell(world, x, y, z);
            if (!cell.loaded() || world.isAirBlock(x, y, z)) return false;
            var hit = new MovingObjectPosition(x, y, z, side(), Vec3.createVectorHelper(x + .5, y + .5, z + .5));
            var extra = new Target(player(), world, focus.ray(), hit, focus.view());
            if (!extra.hasSelection()) return false;
            var step = new Progress(extra, extra.block(), focus);
            step.silent = progress.effectCount >= EXTRA_EFFECTS;
            processing = true;
            ADDITIONAL.set(extra);
            try {
                if (!canContinue(extra, step) || !checkHarvest(extra, () -> eligible.test(cell))
                    || event.isCanceled()
                    || !canContinue(extra, step)) return false;
                PortalMining.harvest(extra, step, null);
                boolean changed = cell.loaded() && world.getBlock(x, y, z) != extra.block();
                if (changed) progress.effectCount++;
                return changed;
            } finally {
                if (!progress.equipped(player())) progress.exhausted = true;
                ADDITIONAL.remove();
                processing = false;
            }
        }

        @Override
        public boolean harvestTarget() {
            if (!current()) return false;
            open = false;
            remove(focus, progress, event);
            return center.loaded() && center.world()
                .getBlock(center.x(), center.y(), center.z()) != focus.block();
        }

        @Override
        public boolean defer(PortalHarvest next) {
            if (next == null || additional() || progress.followUpTicks >= MAX_FOLLOW_UP_TICKS || !current())
                return false;
            continuation = next;
            return true;
        }

        private boolean invoke(ItemStack stack, PortalHarvest hook, boolean instant) {
            try {
                boolean consumed = hook.onPortalStartBreak(stack, this);
                if (!open) return true;
                if (consumed && continuation == null
                    && center.loaded()
                    && center.world()
                        .getBlock(center.x(), center.y(), center.z()) != focus.block()) {
                    feedback(focus, progress);
                }
                if (consumed && continuation != null
                    && !progress.exhausted
                    && !event.isCanceled()
                    && canContinue(focus, progress)) {
                    progress.followUpTicks++;
                    var next = continuation;
                    var target = focus;
                    var state = progress;
                    DELAY.put(
                        player(),
                        MinecraftServer.getServer()
                            .getTickCounter() + 5);
                    PortalNetwork.deferHarvest(
                        player(),
                        () -> PortalInteraction.continueHarvest(
                            target,
                            () -> {
                                if (!event.isCanceled() && canContinue(target, state))
                                    finish(target, state, event, next, instant);
                            }));
                }
                return consumed || progress.exhausted;
            } finally {
                open = false;
            }
        }
    }

    protected static boolean additional(EntityPlayer player, int x, int y, int z) {
        var extra = ADDITIONAL.get();
        return extra != null && extra.player() == player && extra.atBlock(x, y, z);
    }

    protected static Target additionalTarget() {
        return ADDITIONAL.get();
    }

    private PortalMining() {}

    public static void stop(EntityPlayerMP player) {
        var old = ACTIVE.remove(player);
        if (old != null) old.update(player, -1);
    }

    public static void expire(int tick) {
        ACTIVE.entrySet()
            .removeIf(entry -> {
                var player = entry.getKey();
                var progress = entry.getValue();
                if (progress.waiting(player, tick)) return false;
                progress.update(player, -1);
                return true;
            });
    }

    public static void mine(Target target, int tick) {
        mine(target, tick, false);
    }

    public static void mine(Target target, int tick, boolean holding) {
        var player = target.player();
        if (DELAY.getOrDefault(player, tick) > tick) return;
        var hit = target.hit();
        var world = target.world();
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        var block = target.block();
        var held = player.getHeldItem();
        boolean creative = player.theItemInWorldManager.isCreative();
        if (block.isAir(world, x, y, z) || !Protection.allowEdit(player, world, x, y, z)
            || !Protection.allowItem(player, world, x, z)
            || !canRemovePartner(target, held)
            || !StorageInteractions.canClick(target)
            || !canMine(player, held, x, y, z, hit.sideHit)
            || creative && held != null && held.getItem() instanceof ItemSword) {
            stop(player);
            return;
        }
        var progress = ACTIVE.get(player);
        boolean extracting = StorageInteractions.extracting(target);
        boolean starting = extracting || progress == null || !progress.matches(target, block, tick);
        if (starting) {
            stop(player);
            progress = new Progress(target, block);
            var event = new PortalUseEvent(
                player,
                world,
                target.ray()
                    .face(),
                hit,
                Action.LEFT_CLICK_BLOCK);
            if (MinecraftForge.EVENT_BUS.post(event) || event.useItem == Result.DENY
                || event.useBlock == Result.DENY
                || !canContinue(target, progress)) return;
            if (extracting || StorageInteractions.extracting(target)) {
                StorageInteractions.take(target, event, holding);
                return;
            }
            if (PortalInteraction.openToolMenu(target)) return;
            if (!creative && held != null && event.instantHarvest() != null) {
                DELAY.put(player, tick + 5);
                harvest(target, progress, event.instantHarvest());
                return;
            }
            if (!creative) {
                block.onBlockClicked(world, x, y, z, player);
                if (!canContinue(target, progress)) return;
            }
            var side = ForgeDirection.getOrientation(hit.sideHit);
            int fx = x + side.offsetX, fy = y + side.offsetY, fz = z + side.offsetZ;
            if (world.blockExists(fx, fy, fz) && world.getBlock(fx, fy, fz) == Blocks.fire
                && Protection.allowEdit(player, world, fx, fy, fz)
                && Protection.allowItem(player, world, fx, fz)
                && world.extinguishFire(null, x, y, z, hit.sideHit)) {
                PortalBlockFeedback.block(player, target.ray(), Kind.EXTINGUISH, fx, fy, fz, Blocks.fire, 0);
                if (creative || !canContinue(target, progress)) return;
            }
            if (block != world.getBlock(x, y, z) || held != player.getHeldItem()
                || player.openContainer != player.inventoryContainer) return;
            ACTIVE.put(player, progress);
        }
        progress.lastTick = tick;
        float speed = creative ? 1 : block.getPlayerRelativeBlockHardness(player, world, x, y, z);
        // BreakSpeed handlers can change the held tool, cancel the click or replace the target.
        if (ACTIVE.get(player) != progress || !creative && !canContinue(target, progress)) {
            stop(player);
            return;
        }
        if (DEBUG && starting)
            ImmersivePortals.LOG.info("Portal mining {} at {},{},{} with {} speed={}", block, x, y, z, held, speed);
        if (!(speed > 0)) {
            // A held click on an unbreakable block must not fire onBlockClicked again every tick.
            progress.damage = 0;
            progress.update(player, -1);
            return;
        }
        progress.damage += speed;
        if (progress.damage >= 1) {
            stop(player);
            DELAY.put(player, tick + 5);
            harvest(target, progress, null);
        } else {
            boolean impact = starting || tick - progress.lastImpact >= 4;
            PortalBlockFeedback.hit(target, block, progress.metadata, impact);
            if (impact) progress.lastImpact = tick;
            progress.update(player, (int) (progress.damage * 10), hit.sideHit);
        }
    }

    private static boolean canMine(EntityPlayerMP player, ItemStack held, int x, int y, int z, int side) {
        return player.theItemInWorldManager.getGameType()
            .isAdventure() ? player.isCurrentToolAdventureModeExempt(x, y, z)
                : player.canPlayerEdit(x, y, z, side, held);
    }

    /**
     * The native harvest or neighbor callback can remove the other half without a second BreakEvent.
     */
    private static boolean canRemovePartner(Target target, ItemStack held) {
        var block = target.block();
        int meta = target.metadata();
        var hit = target.hit();
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        if (block instanceof BlockBed) {
            int sign = BlockBed.isBlockHeadOfBed(meta) ? -1 : 1;
            var delta = BlockBed.field_149981_a[meta & 3];
            x += sign * delta[0];
            z += sign * delta[1];
        } else if (block instanceof BlockDoor || block instanceof BlockDoublePlant) {
            y += (meta & 8) == 0 ? 1 : -1;
        } else if (block instanceof BlockPistonExtension
            || block instanceof BlockPistonBase && BlockPistonBase.isExtended(meta)) {
                var side = block instanceof BlockPistonExtension
                    ? ForgeDirection.getOrientation(BlockPistonExtension.getDirectionMeta(meta))
                        .getOpposite()
                    : ForgeDirection.getOrientation(BlockPistonBase.getPistonOrientation(meta));
                if (side == ForgeDirection.UNKNOWN) return false;
                x += side.offsetX;
                y += side.offsetY;
                z += side.offsetZ;
            } else return true;
        if (y < 0 || y > 255) return true;
        var world = target.world();
        if (Cell.loadedColumn(world, x >> 4, z >> 4) == null) return false;
        var other = world.getBlock(x, y, z);
        boolean partner = block instanceof BlockPistonExtension ? other instanceof BlockPistonBase
            : block instanceof BlockPistonBase ? other instanceof BlockPistonExtension : other == block;
        var player = target.player();
        return !partner
            || Protection.allowEdit(player, world, x, y, z) && Protection.allowItem(player, world, x, z, held)
                && player.canPlayerEdit(x, y, z, hit.sideHit, held);
    }

    private static boolean canContinue(Target target, Progress progress) {
        var player = target.player();
        var hit = target.hit();
        return progress.equipped(player) && progress.current(target)
            && Protection.allowEdit(player, target.world(), hit.blockX, hit.blockY, hit.blockZ)
            && Protection.allowItem(player, target.world(), hit.blockX, hit.blockZ)
            && canRemovePartner(target, progress.tool)
            && StorageInteractions.canClick(target)
            && canMine(player, progress.tool, hit.blockX, hit.blockY, hit.blockZ, hit.sideHit);
    }

    private static void harvest(Target target, Progress progress, PortalHarvest instant) {
        var player = target.player();
        var world = target.world();
        int x = progress.x, y = progress.y, z = progress.z, meta = progress.metadata;
        var block = progress.block;
        // ForgeHooks.onBlockBreakEvent also sends an unqualified S23 to the player's current dimension.
        var event = new BlockEvent.BreakEvent(x, y, z, world, block, meta, player);
        if (MinecraftForge.EVENT_BUS.post(event) || !canContinue(target, progress)) return;
        var hook = instant != null ? instant : PortalItemUse.harvest(progress.item);
        finish(target, progress, event, hook, instant != null);
    }

    private static void finish(Target target, Progress progress, BlockEvent.BreakEvent event, PortalHarvest hook,
        boolean instant) {
        var player = target.player();
        var world = target.world();
        int x = progress.x, y = progress.y, z = progress.z;
        boolean creative = player.theItemInWorldManager.isCreative();
        var stack = player.getHeldItem();
        if (stack != null) {
            var item = stack.getItem();
            boolean consumed = hook != null ? new Harvest(target, progress, event).invoke(stack, hook, instant)
                : player.worldObj == world && item.onBlockStartBreak(stack, x, y, z, player);
            if (stack.stackSize <= 0 && player.getHeldItem() == stack) {
                player.destroyCurrentEquippedItem();
            }
            if (consumed || instant || event.isCanceled() || !canRemove(target, progress, creative)) return;
        }
        remove(target, progress, event);
    }

    public static boolean checking(EntityPlayerMP player, Block block, int metadata) {
        var target = HARVEST_CHECK.get();
        return target != null && target.player() == player
            && target.block() == block
            && target.metadata() == metadata
            && target == PortalInteraction.currentTarget();
    }

    /*
     * Area filters and final drops can both query canHarvestBlock without a world argument.
     */
    private static boolean checkHarvest(Target target, BooleanSupplier query) {
        var previous = HARVEST_CHECK.get();
        HARVEST_CHECK.set(target);
        try {
            return query.getAsBoolean();
        } finally {
            if (previous == null) HARVEST_CHECK.remove();
            else HARVEST_CHECK.set(previous);
        }
    }

    private static void remove(Target target, Progress progress, BlockEvent.BreakEvent event) {
        var player = target.player();
        var world = target.world();
        int x = progress.x, y = progress.y, z = progress.z, meta = progress.metadata;
        var block = progress.block;
        var stack = player.getHeldItem();
        boolean creative = player.theItemInWorldManager.isCreative();
        boolean harvest = !creative && checkHarvest(target, () -> block.canHarvestBlock(player, meta));
        if (!creative && stack != null) {
            if (!canContinue(target, progress)) return;
            stack.func_150999_a(world, block, x, y, z, player);
            if (stack.stackSize <= 0 && stack == player.getHeldItem()) player.destroyCurrentEquippedItem();
        }
        if (!canRemove(target, progress, creative)) return;
        block.onBlockHarvested(world, x, y, z, meta, player);
        // Vanilla marks a creative skull harvest before removal. Preserve the original metadata for effects.
        if (creative && block == Blocks.skull) target = new Target(
            player,
            world,
            target.ray(),
            target.hit(),
            block,
            meta | 8,
            target.tile(),
            target.view());
        if (!canRemove(target, progress, creative)) return;
        if (!block.removedByPlayer(world, player, x, y, z, harvest)) {
            if (target.component() != null && !progress.silent) {
                var cell = new Cell(world, x, y, z);
                var remaining = cell.tile();
                if (remaining != null && MultipartHits.host(remaining)
                    && !MultipartHits.contains(remaining, target.component())) {
                    PortalBlockFeedback.broken(target, progress.block, progress.metadata);
                }
            }
            return;
        }
        feedback(target, progress);
        block.onBlockDestroyedByPlayer(world, x, y, z, meta);
        if (harvest) block.harvestBlock(world, player, x, y, z, meta);
        if (!creative) block.dropXpOnBlockBreak(world, x, y, z, event.getExpToDrop());
    }

    private static void feedback(Target target, Progress progress) {
        if (progress.silent) return;
        int x = progress.x, y = progress.y, z = progress.z;
        var player = target.player();
        PortalBlockFeedback.broken(target, progress.block, progress.metadata);
        if (target.component() != null) return;
        target.world()
            .playAuxSFXAtEntity(
                player,
                2001,
                x,
                y,
                z,
                Block.getIdFromBlock(progress.block) | progress.metadata << SectionIds.effectBits());
    }

    private static boolean canRemove(Target target, Progress progress, boolean creative) {
        var player = target.player();
        if (progress.equipped(player)) return canContinue(target, progress);
        // The authorized tool can reach zero durability on the final hit. A different tool must start a new break.
        return !creative && player.theItemInWorldManager.getGameType() == progress.mode
            && progress.tool != null
            && progress.tool.stackSize <= 0
            && progress.tool.getItem() == progress.item
            && player.inventory.currentItem == progress.slot
            && player.getHeldItem() == null
            && progress.current(target)
            && StorageInteractions.canClick(target)
            && canRemovePartner(target, progress.tool)
            && Protection.allowEdit(player, target.world(), progress.x, progress.y, progress.z)
            && Protection.allowItem(player, target.world(), progress.x, progress.z, progress.tool);
    }
}
