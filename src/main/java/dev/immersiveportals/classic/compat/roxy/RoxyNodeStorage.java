package dev.immersiveportals.classic.compat.roxy;

import java.lang.invoke.MethodHandle;
import java.util.zip.CRC32;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import dev.immersiveportals.classic.config.PortalConfig;

public class RoxyNodeStorage {

    private static final String REQUESTS = "me.cortex.voxy.client.core.util.ExpandingObjectAllocationList";
    private static final String GEOMETRY = "me.cortex.voxy.client.core.rendering.section.geometry.BasicAsyncGeometryManager";
    private static final String NODES = "me.cortex.voxy.client.core.rendering.hierachical.NodeStore";
    private static final String IDS = "me.cortex.voxy.common.util.HierarchicalBitSet";
    private static final String BITSET = IDS.replace('.', '/');
    private static final String BRIDGE = Type.getInternalName(RoxyNodeStorage.class);
    private static final int CAPACITY = 1 << 24;
    private static final int INITIAL_NODES = 8192;
    private static final int NODE_WORDS = 4;
    private static final ThreadLocal<Integer> SINGLE_LIMIT = new ThreadLocal<>();

    private RoxyNodeStorage() {}

    private static long checksum(String name) {
        return switch (name) {
            case REQUESTS -> 0xEAB03AD8L;
            case GEOMETRY -> 0xD462B00CL;
            case NODES -> 0x18258F6EL;
            case IDS -> 0x6B87E056L;
            default -> -1;
        };
    }

    public static boolean handles(String name) {
        return checksum(name) != -1;
    }

    public static byte[] transform(byte[] source, String name) {
        if (System.getProperty("roxy.developmentBridgeJar") != null) return source;
        var crc = new CRC32();
        crc.update(source);
        if (crc.getValue() != checksum(name)) return source;
        var reader = new ClassReader(source);
        var type = new ClassNode();
        reader.accept(type, 0);
        if (!type.name.equals(name.replace('.', '/'))) return source;
        boolean patched = switch (name) {
            case REQUESTS -> singleAllocation(type, "(Lit/unimi/dsi/fastutil/ints/Int2ObjectFunction;I)V", 2);
            case GEOMETRY -> singleAllocation(type, "(IJ)V", 1);
            case NODES -> resize(type, "localNodeData", "nodeWords");
            case IDS -> resize(type, "D", "bitWords") && guard(type, "free") && guard(type, "isSet");
            default -> false;
        };
        if (!patched) return source;
        var writer = new ClassWriter(reader, 0);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static boolean singleAllocation(ClassNode type, String descriptor, int limit) {
        for (var method : type.methods) {
            if (!"<init>".equals(method.name) || !descriptor.equals(method.desc)) continue;
            for (var op : method.instructions.toArray()) {
                if (!(op instanceof TypeInsnNode create) || op.getOpcode() != Opcodes.NEW
                    || !BITSET.equals(create.desc)) continue;
                var duplicate = op.getNext();
                if (duplicate == null || duplicate.getOpcode() != Opcodes.DUP
                    || !(duplicate.getNext() instanceof VarInsnNode argument)
                    || argument.getOpcode() != Opcodes.ILOAD
                    || argument.var != limit
                    || !(argument.getNext() instanceof MethodInsnNode call)
                    || call.getOpcode() != Opcodes.INVOKESPECIAL
                    || !BITSET.equals(call.owner)
                    || !"<init>".equals(call.name)
                    || !"(I)V".equals(call.desc)) return false;
                var constructor = new Handle(Opcodes.H_NEWINVOKESPECIAL, BITSET, call.name, call.desc);
                method.instructions.remove(op);
                method.instructions.remove(duplicate);
                method.instructions.insertBefore(call, new LdcInsnNode(constructor));
                method.instructions
                    .insertBefore(call, bridge("single", "(ILjava/lang/invoke/MethodHandle;)Ljava/lang/Object;"));
                method.instructions.set(call, new TypeInsnNode(Opcodes.CHECKCAST, BITSET));
                return true;
            }
        }
        return false;
    }

    private static boolean resize(ClassNode type, String field, String operation) {
        for (var method : type.methods) {
            if (!"<init>".equals(method.name) || !"(I)V".equals(method.desc)) continue;
            for (var op : method.instructions.toArray()) {
                if (!(op instanceof FieldInsnNode write) || write.getOpcode() != Opcodes.PUTFIELD
                    || !type.name.equals(write.owner)
                    || !field.equals(write.name)
                    || !"[J".equals(write.desc)) continue;
                if (!(op.getPrevious() instanceof IntInsnNode allocation) || allocation.getOpcode() != Opcodes.NEWARRAY
                    || allocation.operand != Opcodes.T_LONG
                    || !(allocation.getPrevious() instanceof LdcInsnNode length)
                    || !Integer.valueOf(CAPACITY / Long.SIZE)
                        .equals(length.cst))
                    return false;
                method.instructions.insertBefore(allocation, new VarInsnNode(Opcodes.ILOAD, 1));
                method.instructions.insertBefore(allocation, bridge(operation, "(II)I"));
                method.maxStack = Math.max(3, method.maxStack);
                return true;
            }
        }
        return false;
    }

    private static boolean guard(ClassNode type, String name) {
        for (MethodNode method : type.methods) {
            if (!name.equals(method.name) || !"(I)Z".equals(method.desc)) continue;
            var hook = new InsnList();
            var original = new LabelNode();
            hook.add(new VarInsnNode(Opcodes.ILOAD, 1));
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "D", "[J"));
            hook.add(bridge("implicitZero", "(I[J)Z"));
            hook.add(new JumpInsnNode(Opcodes.IFEQ, original));
            hook.add(new InsnNode(Opcodes.ICONST_0));
            hook.add(new InsnNode(Opcodes.IRETURN));
            hook.add(original);
            hook.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
            method.instructions.insert(hook);
            method.maxStack = Math.max(2, method.maxStack);
            return true;
        }
        return false;
    }

    private static MethodInsnNode bridge(String name, String descriptor) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE, name, descriptor, false);
    }

    private static boolean enabled() {
        return PortalConfig.prepareDimensions && PortalConfig.seamlessTravel && RoxyResourceHandoff.reusing();
    }

    /*
     * NodeStore needs the original bitmap for consecutive allocations spanning words.
     */
    public static Object single(int limit, MethodHandle constructor) throws Throwable {
        if (limit <= 0 || limit >= CAPACITY || !enabled()) return constructor.invoke(limit);
        var previous = SINGLE_LIMIT.get();
        SINGLE_LIMIT.set(limit);
        try {
            return constructor.invoke(limit);
        } finally {
            if (previous == null) SINGLE_LIMIT.remove();
            else SINGLE_LIMIT.set(previous);
        }
    }

    /*
     * Lowest-free-bit allocation needs only the first limit bits, including the last partial word.
     */
    public static int bitWords(int original, int limit) {
        var single = SINGLE_LIMIT.get();
        return single != null && single == limit ? (limit + Long.SIZE - 1) / Long.SIZE : original;
    }

    /*
     * Preserve native errors outside the 24-bit range and report unallocated compact bits as free.
     */
    public static boolean implicitZero(int id, long[] words) {
        return id >= words.length * Long.SIZE && id < CAPACITY;
    }

    /*
     * Both native allocation methods call ensureSized before writing nodes. Growth stays on the node worker.
     */
    public static int nodeWords(int original, int maximum) {
        return maximum >= INITIAL_NODES && enabled() ? INITIAL_NODES * NODE_WORDS : original;
    }
}
