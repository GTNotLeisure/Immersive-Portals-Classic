package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalRegistry.Watch;
import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.GtStructurePlan.Cut;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.BlockPassage;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;

public class GtStructures {

    public interface Part {

        long ipclassic$partVersion();
    }

    public interface Controller {

        GtStructures ipclassic$structure();

        GtStructures ipclassic$ensureStructure();

        static GtStructures of(Object machine) {
            return machine instanceof Controller controller ? controller.ipclassic$structure() : null;
        }
    }

    public interface CoilHost {

        int ipclassic$localCount();

        int ipclassic$remoteCount();

        void ipclassic$captureCoils(WorldServer world, int start);

        void ipclassic$discardCoils(int start);

        void ipclassic$refreshCoils();

        void ipclassic$clearRemoteCoils();

        World ipclassic$coilWorld(World original, Object positions);
    }

    private static class Construction {

        private final ForgeDirection side;
        private final int layer;
        private EntityPlayerMP player;
        private ItemStack trigger;
        private boolean local;

        private Construction(Cut cut) {
            side = cut.side();
            layer = cut.layer();
        }
    }

    private final MTEMultiBlockBase machine;
    private final CoilHost coils;
    private final List<GtStructurePlan> plans = new ArrayList<>();
    private final int[] localExtents = new int[6];
    private Cut cut;
    private Construction construction;
    private Watch watch;
    private long revision;
    private double range;
    private List<PortalFace> nearby;
    private UUID deferredOwner;
    private boolean checked;
    private boolean pending;

    public GtStructures(MTEMultiBlockBase machine) {
        this.machine = machine;
        coils = machine instanceof CoilHost host ? host : null;
    }

    // Run before GT dispatches the actual machine tick, including addons which replace the entire post-tick method.
    public void beforeTick(TileEntity base) {
        if (!checked || !(base.getWorldObj() instanceof WorldServer world)) return;
        if (plans.isEmpty() && (machine.mMachine || !PortalConfig.useThroughPortals)) return;
        var registry = PortalRegistry.get(world);
        boolean changed = deferredOwner != null
            && (!(base instanceof BaseMetaTileEntity host) || !deferredOwner.equals(host.getOwnerUuid()));
        if (!changed && revision != registry.revision()) changed = !refresh(registry, base);
        if (!changed) changed = !valid();
        if (!changed && pending && !machine.mMachine) {
            long stagger = base.xCoord * 31L + base.yCoord * 17L + base.zCoord;
            changed = (world.getTotalWorldTime() + stagger) % 20 == 0;
        }
        if (changed) scheduleCheck();
    }

    public Cut cut() {
        return cut;
    }

    /*
     * After closure, players may build locally. Automatic conversions still require a valid local scan.
     */
    public void checkedLocal(boolean formed) {
        /*
         * A disabled check never visits an opening. Retry unformed controllers on re-enable, even without an edit.
         */
        if (!checked && !PortalConfig.useThroughPortals) {
            checked = true;
            revision = -1;
        }
        if (construction == null || !checked || cut != null || !plans.isEmpty() || pending) return;
        if (formed) construction = null;
        else construction.local = true;
    }

    public boolean protectsBuild() {
        return construction != null;
    }

    /*
     * Geometry can reject a crossing before the first tick. Writes require a verified working scan.
     */
    public static boolean crosses(MTEEnhancedMultiBlockBase<?> machine, IStructureDefinition<?> definition,
        String piece, int a, int b, int c, boolean playerBuild) {
        if (!(machine.getBaseMetaTileEntity() instanceof BaseMetaTileEntity base)
            || !(base.getWorldObj() instanceof WorldServer world)) return false;
        var state = Controller.of(machine);
        var guard = state == null ? null : state.construction;
        boolean protectedPlane = guard != null && !(playerBuild && guard.local);
        var owner = base.getOwnerUuid();
        var registry = PortalConfig.useThroughPortals && owner != null ? PortalRegistry.get(world) : null;
        boolean nearby = registry != null && !registry.groups()
            .isEmpty();
        if (!protectedPlane && !nearby) return false;
        var layout = GtLayout.read(
            definition == null ? machine.getStructureDefinition() : definition,
            piece,
            machine.getExtendedFacing(),
            a,
            b,
            c);
        if (layout == null) return false;
        if (protectedPlane && layout.extent(guard.side) > guard.layer) return true;
        if (!nearby) return false;
        var origin = new Cell(world, base.xCoord, base.yCoord, base.zCoord);
        var center = new Vec3D(origin.x() + 0.5, origin.y() + 0.5, origin.z() + 0.5);
        for (var face : registry.nearby(world.provider.dimensionId, center, layout.radius())) {
            if (!face.group()
                .twoWay() || !eligible(face, owner)) continue;
            for (var side : ForgeDirection.VALID_DIRECTIONS) {
                int extent = layout.extent(side);
                if (extent > 0 && layer(face, side, layout.corner(origin, side, 0), extent) >= 0) return true;
            }
        }
        return false;
    }

    public void construct(EntityPlayerMP player, ItemStack stack, Runnable action) {
        var state = construction;
        if (state == null || !player.capabilities.isCreativeMode) {
            action.run();
            return;
        }
        var previous = state.player;
        var item = state.trigger;
        state.player = player;
        state.trigger = stack;
        try {
            action.run();
        } finally {
            state.player = previous;
            state.trigger = item;
        }
    }

    public EntityPlayerMP builder(ItemStack stack) {
        return construction != null && stack != null && stack == construction.trigger ? construction.player : null;
    }

    public boolean working(Cut expected, BaseMetaTileEntity base) {
        return machine.mMachine && bound(expected, base);
    }

    public boolean bound(Cut expected, BaseMetaTileEntity base) {
        return checked && cut == expected
            && watch != null
            && watch.active()
            && PortalConfig.useThroughPortals
            && !plans.isEmpty()
            && plans.get(0)
                .controls(base);
    }

    public boolean covers(Cut expected, Cell local) {
        for (var plan : plans) {
            if (plan.cut() == expected && plan.covers(local)) return true;
        }
        return false;
    }

    public boolean sampled(Cut expected, Cell local, Cell actual) {
        for (var plan : plans) {
            if (plan.cut() == expected && actual.equals(plan.actual(local))) return true;
        }
        return false;
    }

    protected boolean converted(Cut expected, Cell local, Cell actual, Block original, int metadata,
        Block replacement) {
        if (cut != expected || plans.isEmpty()) return false;
        for (var plan : List.copyOf(plans)) {
            if (plan.cut() == expected && !plan.converted(local, actual, original, metadata, replacement)) return false;
        }
        return cut == expected && sampled(expected, local, actual);
    }

    public void recheck(Cut expected) {
        if (checked && machine.mMachine && cut == expected) scheduleCheck();
    }

    public boolean permitsLayer(ForgeDirection side, int layer) {
        return layer >= localExtents[side.ordinal()];
    }

    private void guard(Cut selected) {
        if (construction == null || construction.side != selected.side() || construction.layer != selected.layer())
            construction = new Construction(selected);
        construction.local = false;
    }

    private void bind(Cut selected) {
        if (cut != null) return;
        cut = selected;
        guard(selected);
        if (machine.getBaseMetaTileEntity() instanceof TileEntity base
            && base.getWorldObj() instanceof WorldServer world) {
            watch = PortalRegistry.get(world)
                .watch(
                    selected.opening()
                        .face()
                        .group(),
                    this::scheduleCheck);
        }
    }

    private void scheduleCheck() {
        machine.mStructureChanged = true;
        machine.mUpdate = 1;
        /**
         * GT skips unloaded cells on formed machines. Keep the hatch list for its native cleanup pass.
         */
        if (!plans.isEmpty()) invalidate();
    }

    public void beforeCheck() {
        if (!machine.mMachine || plans.isEmpty()) return;
        if (machine.getBaseMetaTileEntity() instanceof TileEntity base
            && base.getWorldObj() instanceof WorldServer world) {
            var registry = PortalRegistry.get(world);
            if ((revision == registry.revision() || refresh(registry, base)) && valid()) return;
        }
        machine.mStructureChanged = true;
        invalidate();
    }

    private void invalidate() {
        machine.mMachine = false;
        if (coils != null) coils.ipclassic$refreshCoils();
        releaseBindings();
    }

    private void releaseBindings() {
        if (cut != null && Mods.GTNotLeisure.isVersion("0.2.8") && Mods.AppliedEnergistics.isModLoaded())
            GtStructurePlan.releaseVault(machine, plans);
    }

    /*
     * Both the tile and the controller can unload the same scan. Retire it before notifying bound hatches.
     */
    public void unload() {
        if (!checked) return;
        checked = false;
        try {
            if (cut != null) scheduleCheck();
        } finally {
            clear();
        }
    }

    // Only the largest searched radius matters. A later piece can still grow the search around this controller.
    public List<PortalFace> nearby(PortalRegistry registry, int dimension, Vec3D center, double radius) {
        if (nearby == null || range < radius) {
            range = radius;
            nearby = registry.nearby(dimension, center, range);
        }
        return nearby;
    }

    private boolean noCandidate(PortalRegistry registry, TileEntity base) {
        if (!plans.isEmpty() || pending
            || !(base instanceof BaseMetaTileEntity host)
            || host.getMetaTileEntity() != machine) return false;
        var owner = host.getOwnerUuid();
        if (owner == null) return false;
        int dimension = base.getWorldObj().provider.dimensionId;
        deferredOwner = null;
        for (var group : registry.groups()) {
            var portal = group.primary();
            if (!group.twoWay() || portal.owner() == null) continue;
            int target = Integer.parseInt(portal.targetDimension());
            if (group.dimension() == target || group.dimension() != dimension && target != dimension) continue;
            if (owner.equals(portal.owner())) return false;
            deferredOwner = owner;
        }
        revision = registry.revision();
        return true;
    }

    private boolean refresh(PortalRegistry registry, TileEntity base) {
        if (nearby == null) return noCandidate(registry, base);
        long version = registry.revision();
        var center = new Vec3D(base.xCoord + 0.5, base.yCoord + 0.5, base.zCoord + 0.5);
        var current = registry.nearby(base.getWorldObj().provider.dimensionId, center, range);
        if (current.size() != nearby.size()) return false;
        for (int i = 0; i < current.size(); i++) {
            if (current.get(i) != nearby.get(i)) return false;
        }
        // A change at the far end can obstruct the return route even when the entrance stayed identical.
        for (var plan : plans) {
            if (!plan.refresh(registry)) return false;
        }
        if (registry.revision() != version) return false;
        revision = version;
        return true;
    }

    public boolean valid() {
        if (cut != null && (watch == null || !watch.active())) return false;
        for (var plan : plans) {
            if (!plan.valid()) return false;
        }
        return true;
    }

    public void clear() {
        if (watch != null) {
            watch.close();
            watch = null;
        }
        if (coils != null) coils.ipclassic$clearRemoteCoils();
        checked = false;
        pending = false;
        if (construction != null) construction.local = false;
        plans.clear();
        Arrays.fill(localExtents, 0);
        cut = null;
        range = 0;
        nearby = null;
        deferredOwner = null;
    }

    public void scanned(long version, GtStructurePlan plan, boolean retry) {
        if (!checked) {
            checked = true;
            revision = version;
        }
        pending |= retry;
        if (!retry && plan != null) {
            plans.add(plan);
            bind(plan.cut());
        }
    }

    public static boolean eligible(PortalFace face, UUID owner) {
        var portal = face.portal();
        return owner.equals(
            face.group()
                .primary()
                .owner())
            && !portal.targetDimension()
                .equals(portal.dimension());
    }

    public static int layer(PortalFace face, ForgeDirection side, Cell first, int distance) {
        var step = new Vec3D(side.offsetX, side.offsetY, side.offsetZ);
        var portal = face.portal();
        if (!BlockPassage.canSeparate(portal, step)) return -1;
        var origin = new Vec3D(first.x() + 0.5, first.y() + 0.5, first.z() + 0.5);
        double fraction = portal.crossingFraction(origin, origin.addScaled(step, distance), 0);
        if (!Double.isFinite(fraction)) return -1;
        return (int) Math.floor(distance * fraction - 1.0e-8);
    }

    public <T> Visit<T> begin(IStructureDefinition<T> definition, String piece, WorldServer world,
        ExtendedFacing facing, int x, int y, int z, int a, int b, int c, IStructureWalker<T> check) {
        var controller = new Cell(world, x, y, z);
        if (!PortalConfig.useThroughPortals || !(controller.tile() instanceof BaseMetaTileEntity base)
            || base.getMetaTileEntity() != machine
            || base.getFrontFacing() != facing.getDirection()
            || base.privateAccess()
            || !base.canAccessData()) return null;
        var owner = base.getOwnerUuid();
        if (owner == null) return null;
        var registry = PortalRegistry.get(world);
        if (!checked) {
            checked = true;
            revision = registry.revision();
        }
        if (registry.groups()
            .isEmpty() && cut == null) return null;
        var layout = GtLayout.read(definition, piece, facing, a, b, c);
        if (layout == null) return null;
        if (cut != null) {
            if (layout.extent(cut.side()) <= cut.layer()) return null;
            var plan = revision == registry.revision()
                ? GtStructurePlan.capture(controller, owner, machine, layout, cut, revision)
                : null;
            // Another piece already used this opening. Do not mix in a different local continuation if it closes.
            return new Visit<>(check, layout, plan, plan == null);
        }
        GtStructurePlan selected = null;
        var center = new Vec3D(x + 0.5, y + 0.5, z + 0.5);
        for (var face : nearby(registry, world.provider.dimensionId, center, layout.radius())) {
            if (!eligible(face, owner)) continue;
            for (var side : ForgeDirection.VALID_DIRECTIONS) {
                int extent = layout.extent(side);
                if (extent <= localExtents[side.ordinal()]) continue;
                var first = layout.corner(controller, side, 0);
                int layer = layer(face, side, first, extent);
                if (!permitsLayer(side, layer) || layer >= extent) continue;
                var corner = first.step(side, layer);
                var opening = PortalStructure.open(corner, side, owner);
                if (opening == null || opening.face()
                    .group() != face.group()
                    || opening.face()
                        .role() != face.role()) {
                    pending = true;
                    continue;
                }
                var candidate = GtStructurePlan
                    .capture(controller, owner, machine, layout, new Cut(opening, side, layer), revision);
                if (candidate == null) {
                    pending = true;
                    continue;
                }
                if (selected != null) return new Visit<>(check, layout, null, false);
                selected = candidate;
            }
        }
        return new Visit<>(check, layout, selected, false);
    }

    public class Visit<T> implements IStructureWalker<T> {

        private final IStructureWalker<T> original;
        private final GtLayout layout;
        private final GtStructurePlan plan;
        private final boolean blocked;
        private final int firstCoil;
        private boolean failed;
        private int visits;

        private Visit(IStructureWalker<T> original, GtLayout layout, GtStructurePlan plan, boolean blocked) {
            this.original = original;
            this.layout = layout;
            this.plan = plan;
            this.blocked = blocked;
            firstCoil = coils == null ? 0 : coils.ipclassic$remoteCount();
        }

        @Override
        public boolean visit(IStructureElement<T> element, World world, int x, int y, int z, int a, int b, int c) {
            visits++;
            boolean result;
            if (blocked) {
                result = original.visit(StructureUtility.error(), world, x, y, z, a, b, c);
            } else if (plan == null) {
                result = original.visit(element, world, x, y, z, a, b, c);
            } else {
                var cell = world instanceof WorldServer server ? plan.actual(new Cell(server, x, y, z)) : null;
                if (cell == null) result = original.visit(StructureUtility.error(), world, x, y, z, a, b, c);
                else if (cell.world() == world || coils == null) {
                    result = original.visit(element, cell.world(), cell.x(), cell.y(), cell.z(), a, b, c);
                } else {
                    int start = coils.ipclassic$localCount();
                    try {
                        result = original.visit(element, cell.world(), cell.x(), cell.y(), cell.z(), a, b, c);
                    } finally {
                        coils.ipclassic$captureCoils(cell.world(), start);
                    }
                }
            }
            failed |= !result;
            return result;
        }

        @Override
        public boolean blockNotLoaded(IStructureElement<T> element, World world, int x, int y, int z, int a, int b,
            int c) {
            if (plan != null || blocked) return visit(element, world, x, y, z, a, b, c);
            visits++;
            boolean result = original.blockNotLoaded(element, world, x, y, z, a, b, c);
            failed |= !result;
            return result;
        }

        public void finish(boolean completed) {
            if (plan != null) {
                plans.add(plan);
                /*
                 * An add-on may run cleanup after a failed scan, even before the first successful formation.
                 */
                if (construction == null) guard(plan.cut());
            }
            if (!completed || blocked || failed || visits != layout.size()) {
                if (coils != null) coils.ipclassic$discardCoils(firstCoil);
                if (blocked) pending = true;
                return;
            }
            if (plan != null) {
                bind(plan.cut());
            } else {
                // A later optional or repeated piece must not reinterpret a successful local check across a portal.
                for (var side : ForgeDirection.VALID_DIRECTIONS) {
                    localExtents[side.ordinal()] = Math.max(localExtents[side.ordinal()], layout.extent(side));
                }
            }
        }
    }
}
