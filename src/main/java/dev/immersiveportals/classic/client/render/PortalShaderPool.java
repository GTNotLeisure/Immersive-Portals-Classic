package dev.immersiveportals.classic.client.render;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.coderbot.iris.Iris;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import net.minecraft.client.Minecraft;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ATIMeminfo;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.NVXGpuMemoryInfo;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.PortalShaderView.Adapter;
import dev.immersiveportals.classic.client.render.PortalShaderView.View;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.portal.PortalRay;

public class PortalShaderPool implements AutoCloseable {

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    public static final long KEEP_NANOS = 1_500_000_000L;
    private static final long SAMPLE_NANOS = 750_000_000L;
    protected static final long IDLE_NANOS = 6_000_000_000L;
    private static Recovery recovery;

    private record Recovery(int load, int frame, long completed) {

        private boolean ready(int generation, int rendered, long now) {
            return generation != load || rendered < frame || rendered - frame >= 3 && now - completed >= 150_000_000L;
        }
    }

    /*
     * Let the client present frames and process packets between long links in the same shader pack.
     */
    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static void pipelineBuilt(long started) {
        long now = System.nanoTime();
        if (now - started < 1_000_000_000L || !Mods.angelicaRenderer() || Minecraft.getMinecraft().theWorld == null)
            return;
        recovery = new Recovery(Iris.getShaderPackLoadId(), SystemTimeUniforms.COUNTER.getAsInt(), now);
        if (TRACE) ImmersivePortals.LOG.info(
            "Portal shader recovery load={} frame={} buildMs={}",
            recovery.load(),
            recovery.frame(),
            (now - started) / 1_000_000L);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static void updateRecovery(long now) {
        if (recovery == null) return;
        int rendered = SystemTimeUniforms.COUNTER.getAsInt();
        if (!recovery.ready(Iris.getShaderPackLoadId(), rendered, now)) return;
        if (TRACE) ImmersivePortals.LOG.info(
            "Portal shader recovery complete load={} frames={} elapsedMs={}",
            recovery.load(),
            rendered - recovery.frame(),
            (now - recovery.completed()) / 1_000_000L);
        recovery = null;
    }

    private static boolean nearEntrance(View view) {
        if (view.crossing()) return true;
        if (view.parent() != null) return false;
        var node = view.node();
        var portal = node.portal();
        if (portal.id()
            .equals(PortalHandoff.pendingFace())) return true;
        var player = Minecraft.getMinecraft().thePlayer;
        if (player != null && portal.distanceTo(PortalRay.eye(player)) <= 3) return true;
        return portal.distanceTo(
            portal.warp()
                .inverse()
                .applyPoint(node.eyeInTarget()))
            <= 3;
    }

    public record Path(Path parent, UUID id) {

        private static Path of(View view) {
            return new Path(
                view.parent() == null ? null : of(view.parent()),
                view.node()
                    .portal()
                    .id());
        }

        private List<UUID> faces() {
            var result = new ArrayList<UUID>();
            for (var item = this; item != null; item = item.parent) result.add(0, item.id);
            return result;
        }
    }

    public static class Slot {

        private final Adapter adapter = new Adapter();
        private final PortalShaderBudget.Sizing sizing = new PortalShaderBudget.Sizing();
        private Path owner;
        private PortalRemoteLod.Visibility visibility;
        private long used;
        private int cost;
        private int width;
        private int height;
        private boolean suspended;

        public Adapter adapter() {
            return adapter;
        }

        public Path owner() {
            return owner;
        }

        public int width() {
            return width;
        }

        public int height() {
            return height;
        }

        private boolean withdrawn() {
            return visibility != null && !visibility.valid();
        }
    }

    private final PortalRemoteLod visibility;
    private final List<Slot> slots = new ArrayList<>();
    private final Set<Path> planned = new HashSet<>();
    private final Map<Path, PortalRemoteLod.Visibility> failedViews = new HashMap<>();
    private final Set<Integer> failedPrograms = new HashSet<>();
    private final IntBuffer memory = BufferUtils.createIntBuffer(16);
    private final int maximum = GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE);
    private final int total = GLContext.getCapabilities().GL_NVX_gpu_memory_info
        ? GL11.glGetInteger(NVXGpuMemoryInfo.GL_GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX) / 1024
        : 0;
    private Object pack;
    private long frame;
    private long sample;
    private long warned;
    private int limit;
    private int free = -1;
    private int resident;
    private int admitted;
    private int requested;
    private boolean created;

    public PortalShaderPool() {
        this(null);
    }

    public PortalShaderPool(PortalRemoteLod visibility) {
        this.visibility = visibility;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public void begin(long now, int views) {
        updateRecovery(now);
        long previous = frame;
        planned.clear();
        frame = now;
        requested = Math.min(countLimit(), views);
        admitted = 0;
        created = false;
        failedViews.values()
            .removeIf(owner -> owner != null && !owner.valid());
        var active = Iris.getCurrentPack()
            .orElse(null);
        if (active != pack) {
            close();
            pack = active;
        }
        sampleMemory();
        trim(previous);
    }

    private void sampleMemory() {
        if (sample == 0 || frame - sample >= SAMPLE_NANOS) {
            sample = frame;
            free = freeMemory();
            int next = PortalShaderBudget.limit(total, free, resident, PortalConfig.shaderMemoryMiB, maximum);
            if (TRACE && (limit == 0 || Math.abs(next - limit) >= 128)) ImmersivePortals.LOG.info(
                "Portal shader memory dedicated={} free={} budget={} resident={} MiB maxTexture={}",
                total,
                free,
                next,
                resident,
                maximum);
            limit = next;
        }
    }

    private int freeMemory() {
        var caps = GLContext.getCapabilities();
        if (caps.GL_NVX_gpu_memory_info)
            return GL11.glGetInteger(NVXGpuMemoryInfo.GL_GPU_MEMORY_INFO_CURRENT_AVAILABLE_VIDMEM_NVX) / 1024;
        if (caps.GL_ATI_meminfo) {
            GL11.glGetInteger(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, memory.clear());
            return memory.get(0) / 1024;
        }
        return -1;
    }

    private int countLimit() {
        return Math.max(1, Math.min(PortalConfig.maxViews, PortalConfig.maxShaderViews));
    }

    public void plan(List<ViewPlanner.Node> nodes, Path parent) {
        for (var node : nodes) {
            var path = new Path(
                parent,
                node.portal()
                    .id());
            planned.add(path);
            plan(node.children(), path);
        }
    }

    private boolean reserved(Slot slot) {
        return slot.adapter.available() && planned.contains(slot.owner);
    }

    private boolean preferRelease(Slot slot, Slot other) {
        if (other == null) return true;
        if (reserved(slot) != reserved(other)) return !reserved(slot);
        return slot.used < other.used;
    }

    protected boolean mayResolveProgram(int dimension, boolean nested) {
        /*
         * Defer preprocessing until the parent view is admitted.
         */
        if (pack == null || admitted >= countLimit() || failedPrograms.contains(dimension)) return false;
        return (!nested && !created) || destination(dimension, null) != null;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public Slot acquire(View view) {
        if (!(pack instanceof ShaderPack active) || view.name()
            .isEmpty()) return fallback(view, "no dimension program");
        if (admitted >= countLimit()) return fallback(view, "view limit");
        var path = Path.of(view);
        if (failedPrograms.contains(view.dimension()) || failedViews.containsKey(path)) return null;
        Slot match = null, spare = null;
        int inUse = 0;
        for (var slot : slots) {
            if (slot.used == frame) inUse += slot.cost;
            else if (slot.adapter.matches(view)) {
                if (path.equals(slot.owner)) match = slot;
                else if (preferRelease(slot, spare)) spare = slot;
            }
        }
        // A newly visible high-priority door must not take the previous frame of a sibling still in view.
        // An exchanged host pipeline has no pending camera history and can be reused immediately.
        if (match == null && spare != null && (!reserved(spare) || requested <= admitted + 1)) match = spare;
        if (match == null && created) return fallback(view, "preparing one new pipeline per frame");
        if (match == null && recovery != null && !nearEntrance(view)) return null;
        int shadow;
        if (match != null) shadow = match.adapter.shadowSize();
        else {
            try {
                var programs = PortalShaderProgram.resolve(active, view.name(), view.dimension());
                if (programs == null) return fallback(view, "no dimension program");
                var directives = programs.getPackDirectives()
                    .getShadowDirectives();
                shadow = directives.isShadowEnabled()
                    .orElse(true) ? directives.getResolution() : 0;
            } catch (RuntimeException failure) {
                failed(view, null, failure);
                return null;
            }
        }
        int minimum = 0;
        if (PortalConfig.adaptiveResolution && !view.crossing()) {
            if (view.parent() != null || admitted > 0 && view.node()
                .priority() < 1) minimum = 1;
            if (admitted > 0 && view.node()
                .priority() < 0.02) minimum = 2;
        }
        int remaining = limit - inUse;
        if (admitted == 0 && requested > 1 && !view.crossing()) {
            // A large source framebuffer can otherwise consume the entire budget before a second opening
            // is considered. Reserve the smallest useful second target when two views can actually fit.
            int minimumCost = PortalShaderBudget.estimate(view.width() >> 2, view.height() >> 2, shadow);
            int reserve = PortalShaderBudget.estimate(view.width() >> 2, view.height() >> 2, Math.max(2048, shadow));
            if (minimumCost + reserve <= remaining) remaining -= reserve;
        }
        int shift = PortalShaderBudget.shift(view.width(), view.height(), shadow, remaining, maximum, minimum);
        if (shift < 0) return fallback(view, "GPU memory or texture limit");
        var slot = match == null ? new Slot() : match;
        boolean force = view.crossing() || slot.cost > remaining;
        int chosen = slot.sizing.accept(shift, frame, force);
        int width = view.width() >> chosen, height = view.height() >> chosen;
        int cost = PortalShaderBudget.estimate(width, height, shadow);
        if (cost > remaining || width > maximum || height > maximum || width < 16 || height < 16) {
            slot.sizing.accept(shift, frame, true);
            width = view.width() >> shift;
            height = view.height() >> shift;
            cost = PortalShaderBudget.estimate(width, height, shadow);
        }
        while (resident - slot.cost + cost > limit || match == null && slots.size() >= countLimit()) {
            if (!evict(slot)) return fallback(view, "resident view limit");
        }
        if (match == null) {
            created = true;
            slots.add(slot);
        }
        if (TRACE && slot.suspended) ImmersivePortals.LOG.info(
            "Portal shader resumed id={} dimension={} idleMs={}",
            path.id(),
            view.dimension(),
            (frame - slot.used) / 1_000_000L);
        slot.suspended = false;
        if (TRACE && (match == null || slot.width != width || slot.height != height || !path.equals(slot.owner)))
            ImmersivePortals.LOG.info(
                "Portal shader view id={} depth={} dimension={} size={}x{} cost={} MiB reused={}",
                path.id(),
                view.node()
                    .depth(),
                view.dimension(),
                width,
                height,
                cost,
                match != null);
        resident += cost - slot.cost;
        slot.width = width;
        slot.height = height;
        slot.cost = cost;
        slot.used = frame;
        if (visibility != null && !path.equals(slot.owner)) slot.visibility = visibility.visibility(path.faces());
        slot.owner = path;
        admitted++;
        return slot;
    }

    public void failed(View view, Slot slot, RuntimeException failure) {
        // A bad dimension program must not discard working siblings or the destination handoff.
        if (slot == null || !slot.adapter.resident()) failedPrograms.add(view.dimension());
        else failedViews.put(slot.owner, slot.visibility);
        if (slot != null) {
            release(slot);
            admitted--;
        }
        ImmersivePortals.LOG.warn(
            "Using the portal fallback for {} in dimension {}",
            view.node()
                .portal()
                .id(),
            view.dimension(),
            failure);
    }

    private Slot fallback(View view, String reason) {
        if (warned == 0 || frame - warned >= 5_000_000_000L) {
            warned = frame;
            ImmersivePortals.LOG.warn(
                "Portal {} to dimension {} uses {} this frame ({}, {} of {} MiB reserved)",
                view.node()
                    .portal()
                    .id(),
                view.dimension(),
                view.parent() == null ? "a separate framebuffer" : "the parent shader and shadow map",
                reason,
                resident,
                limit);
        }
        return null;
    }

    private boolean evict(Slot retained) {
        Slot oldest = null;
        for (var slot : slots) {
            if (slot == retained || slot.used == frame) continue;
            if (preferRelease(slot, oldest)) oldest = slot;
        }
        if (oldest == null) return false;
        release(oldest);
        return true;
    }

    private void release(Slot slot) {
        slots.remove(slot);
        resident -= slot.cost;
        try {
            slot.adapter.close();
            if (TRACE) ImmersivePortals.LOG.info(
                "Portal shader released owner={} suspended={} residentMiB={}",
                slot.owner,
                slot.suspended,
                resident);
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Unable to release a portal shader view", failure);
        }
    }

    /*
     * Allow one still-authorized root to survive a brief turn away, with room for another target.
     */
    private boolean keeps(Slot slot) {
        return free >= 1024 + slot.cost && limit >= slot.cost * 2
            && limit >= resident
            && slots.size() <= countLimit()
            && slot.owner != null
            && slot.owner.parent() == null
            && slot.visibility != null
            && !slot.withdrawn()
            && (slot.suspended || slot.adapter.available())
            && frame - slot.used < IDLE_NANOS
            && PortalConfig.shaderPortals
            && PortalConfig.dimensionShaders
            && PortalConfig.reuseDimensionShaders
            && Mods.angelicaRenderer();
    }

    private Slot latestIdle(long active) {
        Slot latest = null;
        for (var slot : slots) {
            if (slot.used != active && (latest == null || slot.used > latest.used) && keeps(slot)) latest = slot;
        }
        return latest;
    }

    public boolean retainIdle() {
        var retained = latestIdle(frame);
        if (retained == null) return false;
        for (int i = slots.size() - 1; i >= 0; i--) {
            var slot = slots.get(i);
            if (slot != retained) release(slot);
        }
        return true;
    }

    public void end() {
        failedViews.keySet()
            .retainAll(planned);
        trim(frame);
    }

    /*
     * Recheck idle deadlines before reuse as well as after drawing, including gaps between frames.
     */
    private void trim(long active) {
        Slot retained = null;
        for (int i = slots.size() - 1; i >= 0; i--) {
            var slot = slots.get(i);
            if (slot.withdrawn() || !slot.adapter.resident()
                || slot.used != active && (resident > limit || slots.size() > countLimit())) {
                release(slot);
            } else if (slot.used != active && frame - slot.used >= KEEP_NANOS) {
                if (retained == null) retained = latestIdle(active);
                if (slot != retained) release(slot);
                else suspend(slot);
            }
        }
    }

    private void suspend(Slot slot) {
        if (slot.suspended) return;
        try {
            slot.adapter.suspend();
            slot.suspended = true;
            if (TRACE) ImmersivePortals.LOG.info(
                "Portal shader suspended id={} dimension={} residentMiB={} freeMiB={}",
                slot.owner.id(),
                slot.adapter.dimension(),
                resident,
                free);
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Unable to suspend a portal shader view", failure);
            release(slot);
        }
    }

    /**
     * The former primary keeps its original target sizes until its first reverse draw.
     */
    public void exchanged(Adapter adapter, int width, int height) {
        for (var slot : slots) {
            if (slot.adapter != adapter) continue;
            int cost = PortalShaderBudget.estimate(width, height, adapter.shadowSize());
            resident += cost - slot.cost;
            slot.cost = cost;
            slot.used = System.nanoTime();
            slot.owner = null;
            slot.visibility = null;
            sample = 0;
            break;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public void idle(long now) {
        frame = now;
        planned.clear();
        if (!slots.isEmpty() && (sample == 0 || frame - sample >= SAMPLE_NANOS)) {
            if (pack != Iris.getCurrentPack()
                .orElse(null)) {
                close();
                return;
            }
            sampleMemory();
        }
        end();
    }

    public boolean canTransfer() {
        long now = System.nanoTime();
        for (var slot : slots) {
            if (!slot.withdrawn() && slot.adapter.canTransfer(now)) return true;
        }
        return false;
    }

    public Adapter destination(int dimension, Vec3D point) {
        return destination(dimension, point, null);
    }

    public Adapter destination(int dimension, Vec3D point, UUID entrance) {
        Slot latest = null;
        long now = System.nanoTime();
        for (var slot : slots) {
            if (slot.withdrawn() || slot.adapter.dimension() != dimension) continue;
            if (point == null ? !slot.adapter.available() : !slot.adapter.canTransfer(now)) continue;
            if (entrance != null && slot.owner != null
                && slot.owner.parent() == null
                && entrance.equals(slot.owner.id())) return slot.adapter;
            if (latest == null || closer(slot, latest, point)) latest = slot;
        }
        return latest == null ? null : latest.adapter;
    }

    private static boolean closer(Slot candidate, Slot current, Vec3D point) {
        if (point != null) {
            if (candidate.adapter.root() != current.adapter.root()) return candidate.adapter.root();
            int order = Double.compare(candidate.adapter.distanceTo(point), current.adapter.distanceTo(point));
            if (order != 0) return order < 0;
        }
        return candidate.used > current.used;
    }

    @Override
    public void close() {
        while (!slots.isEmpty()) release(slots.get(slots.size() - 1));
        planned.clear();
        failedPrograms.clear();
        failedViews.clear();
        sample = 0;
        pack = null;
    }
}
