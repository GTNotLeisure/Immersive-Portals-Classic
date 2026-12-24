package dev.immersiveportals.classic.compat.roxy;

import java.lang.invoke.MethodHandle;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import dev.immersiveportals.classic.ImmersivePortals;

public class RoxyViewportPool {

    private static final String CORE = "me/cortex/voxy/client/core/";
    private static final String BUFFER = CORE + "gl/GlBuffer";
    private static final String HIERARCHY = CORE + "rendering/hierachical/";
    private static final String MANAGER = HIERARCHY + "AsyncNodeManager";
    private static final String MODELS = CORE + "model/ModelStore";
    private static final String VIEWPORT = CORE + "rendering/section/backend/mdic/MDICViewport";
    private static final String CLEANER = HIERARCHY + "NodeCleaner";
    private static final String TRAVERSAL = HIERARCHY + "HierarchicalOcclusionTraverser";
    private static final String GEOMETRY = CORE + "rendering/section/geometry/BasicSectionGeometryData";
    private static final String HOOK = Type.getInternalName(RoxyViewportPool.class);
    private static final String HANDLE = "Ljava/lang/invoke/MethodHandle;";
    public static final String CLASS_NAME = VIEWPORT.replace('/', '.');
    public static final String MODEL_CLASS = MODELS.replace('/', '.');
    public static final String CLEANER_CLASS = CLEANER.replace('/', '.');
    public static final String TRAVERSAL_CLASS = TRAVERSAL.replace('/', '.');

    private record Layout(String constructor, String release, Set<String> buffers) {}

    private static final Map<String, Layout> LAYOUTS = Map.of(
        MODELS,
        new Layout("()V", "free", Set.of("modelBuffer", "modelColourBuffer")),
        VIEWPORT,
        new Layout(
            "(L" + CORE + "RenderProperties;I)V",
            "delete0",
            Set.of(
                "drawCountCallBuffer",
                "drawCallBuffer",
                "positionScratchBuffer",
                "indirectLookupBuffer",
                "visibilityBuffer")),
        GEOMETRY,
        new Layout("(IL" + BUFFER + ";)V", "free", Set.of("sectionMetadataBuffer")),
        CLEANER,
        new Layout("(L" + MANAGER + ";)V", "free", Set.of("visibilityBuffer", "outputBuffer")),
        TRAVERSAL,
        new Layout(
            "(L" + MANAGER + ";L" + CLEANER + ";L" + CORE + "rendering/building/RenderGenerationService;)V",
            "free",
            Set.of(
                "nodeBuffer",
                "uniformBuffer",
                "statisticsBuffer",
                "topNodeIds",
                "queueMetaBuffer",
                "scratchQueueA",
                "scratchQueueB",
                "requestBuffer")));
    private static final int BUFFER_COUNT = LAYOUTS.values()
        .stream()
        .mapToInt(
            layout -> layout.buffers()
                .size())
        .sum();
    private static final Map<String, Buffer> STORED = new HashMap<>();
    private static final Set<String> CLAIMED = new HashSet<>();
    private static final Set<String> CLEARED = new HashSet<>();
    private static final Set<String> FILLED = Set.of(TRAVERSAL + ".nodeBuffer", CLEANER + ".visibilityBuffer");
    private static final Buffer[] BATCH = new Buffer[BUFFER_COUNT - FILLED.size()];

    protected record Buffer(Object value, int id, long bytes, MethodHandle free, MethodHandle zero) {}

    private RoxyViewportPool() {}

    public static void retire(Object value, String field, MethodHandle id, MethodHandle size, MethodHandle free,
        MethodHandle zero) throws Throwable {
        if (RoxyResourceHandoff.retiring(value) && !STORED.containsKey(field)) {
            STORED.put(field, new Buffer(value, (int) id.invoke(value), (long) size.invoke(value), free, zero));
        } else free.invoke(value);
    }

    public static Object acquire(long bytes, String field, MethodHandle factory, MethodHandle zero, boolean twice)
        throws Throwable {
        boolean reuse = RoxyResourceHandoff.reusing();
        var stored = reuse ? STORED.get(field) : null;
        if (stored != null && stored.bytes() == bytes
            && stored.value()
                .getClass()
                == factory.type()
                    .returnType()) {
            if (zero != null && !CLEARED.remove(field) && !RoxyBufferClear.initialize(stored.id(), bytes, 0, 0))
                zero.invoke(stored.value());
            CLAIMED.add(field);
            return stored.value();
        }
        /*
         * A full fill immediately follows these two allocations. Avoid competing zero and sentinel writes.
         */
        if (zero == null) return factory.invoke(bytes, false);
        Object value = factory.invoke(bytes);
        return twice && !reuse ? zero.invoke(value) : value;
    }

    public static void constructing() {
        // A failed constructor may be retried during the same handoff. Its old claims remain in STORED.
        if (RoxyResourceHandoff.ownsBuffers()) CLAIMED.clear();
    }

    public static void constructed() {
        if (!RoxyResourceHandoff.ownsBuffers() || CLAIMED.isEmpty()) return;
        CLAIMED.forEach(STORED::remove);
        CLAIMED.clear();
    }

    public static boolean complete() {
        return STORED.size() == BUFFER_COUNT && CLAIMED.isEmpty();
    }

    protected static void prepareBuffers() {
        if (!complete() || !CLEARED.isEmpty()) return;
        /*
         * The traversal and node cleaner fill their own buffers with -1 before binding them.
         */
        int count = 0;
        try {
            for (var entry : STORED.entrySet()) {
                if (FILLED.contains(entry.getKey())) continue;
                if (count == BATCH.length) return;
                BATCH[count++] = entry.getValue();
            }
            if (count == BATCH.length && RoxyBufferClear.prepareBuffers(BATCH)) {
                CLEARED.addAll(STORED.keySet());
                CLEARED.removeAll(FILLED);
            }
        } finally {
            Arrays.fill(BATCH, null);
        }
    }

    public static void finish() {
        for (var buffer : STORED.values()) {
            try {
                buffer.free()
                    .invoke(buffer.value());
            } catch (Throwable failure) {
                ImmersivePortals.LOG.warn("Unable to release an unused Voxy viewport buffer", failure);
            }
        }
        abandon();
    }

    public static void abandon() {
        STORED.clear();
        CLAIMED.clear();
        CLEARED.clear();
    }

    /**
     * The external loader checks the complete Voxy archive before this class is defined. Exclude development jars.
     */
    public static byte[] transform(byte[] source) {
        var reader = new ClassReader(source);
        var type = new ClassNode();
        reader.accept(type, 0);
        var layout = LAYOUTS.get(type.name);
        if (layout == null || VIEWPORT.equals(type.name) && !(CORE + "rendering/Viewport").equals(type.superName))
            return source;
        boolean allocated = false, released = false;
        for (var method : type.methods) {
            if ("<init>".equals(method.name) && layout.constructor()
                .equals(method.desc)) allocated = redirect(type.name, layout, method, true);
            if (layout.release()
                .equals(method.name) && "()V".equals(method.desc))
                released = redirect(type.name, layout, method, false);
        }
        if (!allocated || !released) return source;
        var writer = new ClassWriter(reader, 0);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static boolean redirect(String owner, Layout layout, MethodNode method, boolean create) {
        var remaining = new HashSet<>(layout.buffers());
        for (var op : method.instructions.toArray()) {
            if (!(op instanceof FieldInsnNode field) || !field.owner.equals(owner)
                || !field.desc.equals("L" + BUFFER + ";")
                || !remaining.remove(field.name)) continue;
            if (create ? !allocate(method, field) : !release(method, field)) return false;
        }
        if (create) {
            var exit = method.instructions.getLast();
            while (exit != null && exit.getOpcode() < 0) exit = exit.getPrevious();
            if (exit == null || exit.getOpcode() != Opcodes.RETURN) return false;
            method.instructions.insert(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "constructing", "()V", false));
            method.instructions
                .insertBefore(exit, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "constructed", "()V", false));
        }
        method.maxStack = Math.max(method.maxStack, 7);
        return remaining.isEmpty();
    }

    private static boolean allocate(MethodNode method, FieldInsnNode field) {
        if (field.getOpcode() != Opcodes.PUTFIELD || !(field.getPrevious() instanceof MethodInsnNode call))
            return false;
        if (MODELS.equals(field.owner)) {
            if (call.getOpcode() != Opcodes.INVOKEVIRTUAL || !call.owner.equals(BUFFER)
                || !call.name.equals("name")
                || !call.desc.equals("(Ljava/lang/String;)L" + BUFFER + ";")
                || !(call.getPrevious() instanceof LdcInsnNode label)
                || !(label.cst instanceof String)
                || !(label.getPrevious() instanceof MethodInsnNode init)) return false;
            call = init;
        }
        var zero = new Handle(Opcodes.H_INVOKEVIRTUAL, BUFFER, "zero", "()L" + BUFFER + ";");
        boolean twice = call.getOpcode() == Opcodes.INVOKEVIRTUAL && call.owner.equals(BUFFER)
            && call.name.equals(zero.getName())
            && call.desc.equals(zero.getDesc());
        boolean overwritten = call.getOpcode() == Opcodes.INVOKEVIRTUAL && call.owner.equals(BUFFER)
            && call.name.equals("fill")
            && call.desc.equals("(I)L" + BUFFER + ";")
            && call.getPrevious()
                .getOpcode() == Opcodes.ICONST_M1;
        if (overwritten) {
            if (!(call.getPrevious()
                .getPrevious() instanceof MethodInsnNode init)) return false;
            call = init;
        } else if (twice) {
            if (!(call.getPrevious() instanceof MethodInsnNode init)) return false;
            method.instructions.remove(call);
            call = init;
            overwritten = immediateFill(field);
        }
        String key = field.owner + '.' + field.name;
        if (FILLED.contains(key) != overwritten) return false;
        if (call.getOpcode() != Opcodes.INVOKESPECIAL || !call.owner.equals(BUFFER)
            || !call.name.equals("<init>")
            || !call.desc.equals("(J)V")) return false;
        var size = sizeStart(call.getPrevious());
        if (size == null) return false;
        var duplicate = size.getPrevious();
        if (duplicate.getOpcode() != Opcodes.DUP || !(duplicate.getPrevious() instanceof TypeInsnNode allocation)
            || allocation.getOpcode() != Opcodes.NEW
            || !allocation.desc.equals(BUFFER)) return false;
        method.instructions.remove(allocation);
        method.instructions.remove(duplicate);
        var hook = new InsnList();
        hook.add(new LdcInsnNode(key));
        hook.add(
            new LdcInsnNode(
                new Handle(Opcodes.H_NEWINVOKESPECIAL, BUFFER, call.name, overwritten ? "(JZ)V" : call.desc)));
        hook.add(overwritten ? new InsnNode(Opcodes.ACONST_NULL) : new LdcInsnNode(zero));
        hook.add(new InsnNode(twice ? Opcodes.ICONST_1 : Opcodes.ICONST_0));
        hook.add(
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                HOOK,
                "acquire",
                "(JLjava/lang/String;" + HANDLE + HANDLE + "Z)Ljava/lang/Object;",
                false));
        hook.add(new TypeInsnNode(Opcodes.CHECKCAST, BUFFER));
        method.instructions.insertBefore(call, hook);
        method.instructions.remove(call);
        return true;
    }

    private static boolean immediateFill(FieldInsnNode field) {
        var op = field.getNext();
        while (op != null && op.getOpcode() < 0) op = op.getNext();
        return op instanceof VarInsnNode self && self.getOpcode() == Opcodes.ALOAD
            && self.var == 0
            && self.getNext() instanceof FieldInsnNode load
            && load.getOpcode() == Opcodes.GETFIELD
            && load.owner.equals(field.owner)
            && load.name.equals(field.name)
            && load.desc.equals(field.desc)
            && load.getNext()
                .getOpcode() == Opcodes.ICONST_M1
            && load.getNext()
                .getNext() instanceof MethodInsnNode fill
            && fill.getOpcode() == Opcodes.INVOKEVIRTUAL
            && fill.owner.equals(BUFFER)
            && fill.name.equals("fill")
            && fill.desc.equals("(I)L" + BUFFER + ";");
    }

    private static AbstractInsnNode sizeStart(AbstractInsnNode size) {
        if (size instanceof LdcInsnNode literal && literal.cst instanceof Long) return size;
        if (size.getOpcode() != Opcodes.LMUL || !(size.getPrevious() instanceof LdcInsnNode scale)
            || !(scale.cst instanceof Long factor)
            || scale.getPrevious()
                .getOpcode() != Opcodes.I2L)
            return null;
        var count = scale.getPrevious()
            .getPrevious();
        if (count instanceof FieldInsnNode field && count.getOpcode() == Opcodes.GETFIELD
            && MANAGER.equals(field.owner)
            && "maxNodeCount".equals(field.name)
            && "I".equals(field.desc)
            && (factor == 4 || factor == 16)
            && count.getPrevious() instanceof VarInsnNode manager
            && manager.getOpcode() == Opcodes.ALOAD
            && manager.var == 1) return manager;
        if (count instanceof VarInsnNode argument && count.getOpcode() == Opcodes.ILOAD
            && (argument.var == 1 && factor == 32 || argument.var == 2 && factor == 4)) return count;
        return null;
    }

    private static boolean release(MethodNode method, FieldInsnNode field) {
        if (field.getOpcode() != Opcodes.GETFIELD || !(field.getNext() instanceof MethodInsnNode call)
            || call.getOpcode() != Opcodes.INVOKEVIRTUAL
            || !call.owner.equals(BUFFER)
            || !call.name.equals("free")
            || !call.desc.equals("()V")) return false;
        var hook = new InsnList();
        hook.add(new LdcInsnNode(field.owner + '.' + field.name));
        hook.add(new LdcInsnNode(new Handle(Opcodes.H_GETFIELD, BUFFER, "id", "I")));
        hook.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, BUFFER, "size", "()J")));
        hook.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, BUFFER, call.name, call.desc)));
        hook.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, BUFFER, "zero", "()L" + BUFFER + ";")));
        hook.add(
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                HOOK,
                "retire",
                "(Ljava/lang/Object;Ljava/lang/String;" + HANDLE + HANDLE + HANDLE + HANDLE + ")V",
                false));
        method.instructions.insertBefore(call, hook);
        method.instructions.remove(call);
        return true;
    }
}
