package dev.immersiveportals.classic.compat.roxy;

import java.lang.invoke.MethodHandle;
import java.util.Arrays;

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
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import dev.immersiveportals.classic.config.PortalConfig;

public class RoxyGeometryRelease {

    private static final String CORE = "me/cortex/voxy/client/core/";
    private static final String LOCATION = CORE + "rendering/section/geometry/";
    private static final String GEOMETRY = LOCATION + "BasicSectionGeometryData";
    private static final String BAKERY = CORE + "model/ModelBakerySubsystem";
    private static final String FACTORY = CORE + "model/ModelFactory";
    private static final String BUFFER = CORE + "gl/GlBuffer";
    private static final String CAPS = CORE + "gl/Capabilities";
    private static final String HOOK = Type.getInternalName(RoxyGeometryRelease.class);
    private static final String HANDOFF = Type.getInternalName(RoxyResourceHandoff.class);
    public static final String CLASS_NAME = GEOMETRY.replace('/', '.');
    private static Object releasing;

    private RoxyGeometryRelease() {}

    /**
     * Only reached for the CRC-matched VoxyRenderSystem. The first download flush and cleanup order stay native.
     */
    public static void surround(ClassNode renderer) {
        for (var method : renderer.methods) {
            if (!"shutdown".equals(method.name) || !"()V".equals(method.desc)) continue;
            MethodInsnNode release = null;
            MethodInsnNode returned = null;
            MethodInsnNode lastFlush = null;
            MethodInsnNode nodesStopped = null;
            boolean bakeryStopped = false, meshesStopped = false;
            int flushes = 0;
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (call(op, Opcodes.INVOKEVIRTUAL, CORE + "rendering/util/DownloadStream", "flushWaitClear", "()V")) {
                    flushes++;
                    lastFlush = (MethodInsnNode) op;
                }
                if (call(op, Opcodes.INVOKEVIRTUAL, CORE + "rendering/hierachical/AsyncNodeManager", "stop", "()V")) {
                    if (nodesStopped != null || flushes != 1 || bakeryStopped) return;
                    nodesStopped = (MethodInsnNode) op;
                }
                if (call(op, Opcodes.INVOKEVIRTUAL, BAKERY, "shutdown", "()V")) bakeryStopped = true;
                if (call(
                    op,
                    Opcodes.INVOKEVIRTUAL,
                    CORE + "rendering/building/RenderGenerationService",
                    "shutdown",
                    "()V")) meshesStopped = bakeryStopped;
                if (call(op, Opcodes.INVOKEINTERFACE, "java/lang/ref/Cleaner$Cleanable", "clean", "()V")) {
                    if (returned != null || release == null || flushes != 1) return;
                    returned = (MethodInsnNode) op;
                }
                if (call(op, Opcodes.INVOKEINTERFACE, LOCATION + "IGeometryData", "free", "()V")) {
                    if (release != null || flushes != 1 || !meshesStopped) return;
                    release = (MethodInsnNode) op;
                }
            }
            if (flushes != 2 || release == null || returned == null || lastFlush == null || nodesStopped == null)
                return;
            var stop = new InsnList();
            stop.add(new VarInsnNode(Opcodes.ALOAD, 0));
            stop.add(new VarInsnNode(Opcodes.ALOAD, 0));
            stop.add(
                new FieldInsnNode(
                    Opcodes.GETFIELD,
                    renderer.name,
                    "worldIn",
                    "Lme/cortex/voxy/common/world/WorldEngine;"));
            stop.add(new VarInsnNode(Opcodes.ALOAD, 0));
            stop.add(new FieldInsnNode(Opcodes.GETFIELD, renderer.name, "modelService", "L" + BAKERY + ";"));
            stop.add(new FieldInsnNode(Opcodes.GETFIELD, BAKERY, "factory", "L" + FACTORY + ";"));
            stop.add(
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    HANDOFF,
                    "stopMeshes",
                    "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V",
                    false));
            method.instructions.insert(nodesStopped, stop);
            /*
             * Only the successful path past both worker shutdowns can return the shared model lookup array.
             */
            var handoff = new InsnList();
            handoff.add(new VarInsnNode(Opcodes.ALOAD, 0));
            handoff.add(new FieldInsnNode(Opcodes.GETFIELD, renderer.name, "modelService", "L" + BAKERY + ";"));
            handoff.add(new FieldInsnNode(Opcodes.GETFIELD, BAKERY, "factory", "L" + FACTORY + ";"));
            handoff.add(new InsnNode(Opcodes.DUP));
            handoff.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, FACTORY, "_unsafeRawAccess", "()[I", false));
            handoff.add(new InsnNode(Opcodes.SWAP));
            handoff.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, FACTORY, "getBakedCount", "()I", false));
            handoff.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HANDOFF, "geometryReturned", "([II)V", false));
            method.instructions.insert(returned, handoff);
            method.instructions.insertBefore(lastFlush, new InsnNode(Opcodes.DUP));
            method.instructions.insertBefore(
                lastFlush,
                new MethodInsnNode(Opcodes.INVOKESTATIC, HANDOFF, "afterRelease", "(Ljava/lang/Object;)V", false));
            var original = new Handle(Opcodes.H_INVOKEINTERFACE, release.owner, release.name, release.desc);
            method.instructions.insertBefore(release, new LdcInsnNode(original));
            method.instructions.set(
                release,
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    HOOK,
                    "release",
                    "(Ljava/lang/Object;Ljava/lang/invoke/MethodHandle;)V",
                    false));
            method.maxStack = Math.max(3, method.maxStack);
        }
    }

    public static void startup(ClassNode renderer) {
        for (var method : renderer.methods) {
            if (!"<init>".equals(method.name)) continue;
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (!call(op, Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL30C", "glFinish", "()V")) continue;
                var first = (MethodInsnNode) op;
                var second = next(first);
                if (!call(second, Opcodes.INVOKESTATIC, first.owner, first.name, first.desc)) return;
                var exit = method.instructions.getLast();
                while (exit != null && exit.getOpcode() < 0) exit = exit.getPrevious();
                if (exit == null || exit.getOpcode() != Opcodes.RETURN) return;
                var original = new Handle(Opcodes.H_INVOKESTATIC, first.owner, first.name, first.desc);
                method.instructions.insertBefore(first, new LdcInsnNode(Type.getObjectType(renderer.name)));
                method.instructions.insertBefore(first, new LdcInsnNode(original));
                method.instructions.set(
                    first,
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        HANDOFF,
                        "beforeAllocate",
                        "(Ljava/lang/Class;Ljava/lang/invoke/MethodHandle;)V",
                        false));
                method.instructions.remove(second);
                method.instructions.insertBefore(exit, new VarInsnNode(Opcodes.ALOAD, 0));
                method.instructions.insertBefore(
                    exit,
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        Type.getInternalName(RoxyComputeStages.class),
                        "constructed",
                        "(Ljava/lang/Object;)V",
                        false));
                method.maxStack = Math.max(2, method.maxStack);
                return;
            }
        }
    }

    public static void release(Object geometry, MethodHandle original) throws Throwable {
        boolean eligible = PortalConfig.fastTerrainShutdown && PortalConfig.reuseTerrainStorage
            && RoxyResourceHandoff.retiring(geometry)
            && releasing == null;
        if (eligible) releasing = geometry;
        try {
            original.invoke(geometry);
        } finally {
            if (eligible) releasing = null;
        }
    }

    public static boolean pooled(Object geometry, boolean external) {
        return external && geometry == releasing;
    }

    /**
     * Match the complete release prefix up to the private-buffer path. Unrecognized layouts keep all waits.
     */
    public static byte[] transform(byte[] source) {
        var reader = new ClassReader(source);
        var type = new ClassNode();
        reader.accept(type, 0);
        if (!GEOMETRY.equals(type.name)) return source;
        for (var method : type.methods) {
            if (!"free".equals(method.name) || !"()V".equals(method.desc) || !method.tryCatchBlocks.isEmpty()) continue;
            var ops = Arrays.stream(method.instructions.toArray())
                .filter(op -> op.getOpcode() >= 0)
                .toArray(AbstractInsnNode[]::new);
            if (ops.length < 39 || !matches(ops)) return source;
            var measurement = (JumpInsnNode) ops[7];
            var sparse = (JumpInsnNode) ops[15];
            var external = (JumpInsnNode) ops[33];
            if (next(measurement.label) != ops[12] || next(sparse.label) != ops[30]
                || next(external.label) != ops[ops.length - 1]
                || ops[ops.length - 1].getOpcode() != Opcodes.RETURN) return source;
            // The memory baseline is consumed only when Voxy owns and deletes the geometry buffer.
            method.instructions.insertBefore(ops[5], skipPooled(measurement.label));
            if (resumePages(type)) {
                var pages = new InsnList();
                pages.add(new VarInsnNode(Opcodes.ALOAD, 0));
                pages.add(new VarInsnNode(Opcodes.ALOAD, 0));
                pages.add(new FieldInsnNode(Opcodes.GETFIELD, GEOMETRY, "isExternalGeometryBuffer", "Z"));
                pages.add(new VarInsnNode(Opcodes.ALOAD, 0));
                pages.add(new FieldInsnNode(Opcodes.GETFIELD, GEOMETRY, "geometryBuffer", "L" + BUFFER + ";"));
                pages.add(new VarInsnNode(Opcodes.ALOAD, 0));
                pages.add(new FieldInsnNode(Opcodes.GETFIELD, GEOMETRY, "sparseCommitment", "J"));
                pages.add(new VarInsnNode(Opcodes.ALOAD, 0));
                pages.add(new FieldInsnNode(Opcodes.GETFIELD, GEOMETRY, "geometryBuffer", "L" + BUFFER + ";"));
                pages.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, BUFFER, "size", "()J", false));
                pages.add(
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        HOOK,
                        "keepPages",
                        "(Ljava/lang/Object;ZLjava/lang/Object;JJ)Z",
                        false));
                pages.add(new JumpInsnNode(Opcodes.IFNE, external.label));
                method.instructions.insertBefore(ops[16], pages);
                method.maxStack = Math.max(method.maxStack, 7);
            }
            method.instructions.insertBefore(ops[30], skipPooled(external.label));
            var writer = new ClassWriter(reader, 0);
            type.accept(writer);
            return writer.toByteArray();
        }
        return source;
    }

    public static boolean keepPages(Object geometry, boolean external, Object buffer, long bytes, long capacity) {
        return pooled(geometry, external) && RoxyResourceHandoff.retainPages(buffer, bytes, capacity);
    }

    private static boolean resumePages(ClassNode type) {
        for (var method : type.methods) {
            if (!"<init>".equals(method.name) || !("(IL" + BUFFER + ";)V").equals(method.desc)) continue;
            var end = method.instructions.getLast();
            while (end != null && end.getOpcode() < 0) end = end.getPrevious();
            if (end == null || end.getOpcode() != Opcodes.RETURN) return false;
            var resume = new InsnList();
            resume.add(new VarInsnNode(Opcodes.ALOAD, 0));
            resume.add(new VarInsnNode(Opcodes.ALOAD, 2));
            resume.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HANDOFF, "takePages", "(Ljava/lang/Object;)J", false));
            resume.add(new FieldInsnNode(Opcodes.PUTFIELD, GEOMETRY, "sparseCommitment", "J"));
            method.instructions.insertBefore(end, resume);
            method.maxStack = Math.max(method.maxStack, 3);
            return true;
        }
        return false;
    }

    private static InsnList skipPooled(LabelNode target) {
        var guard = new InsnList();
        guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
        guard.add(new VarInsnNode(Opcodes.ALOAD, 0));
        guard.add(new FieldInsnNode(Opcodes.GETFIELD, GEOMETRY, "isExternalGeometryBuffer", "Z"));
        guard.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "pooled", "(Ljava/lang/Object;Z)Z", false));
        guard.add(new JumpInsnNode(Opcodes.IFNE, target));
        return guard;
    }

    private static AbstractInsnNode next(AbstractInsnNode op) {
        do {
            op = op.getNext();
        } while (op != null && op.getOpcode() < 0);
        return op;
    }

    private static boolean matches(AbstractInsnNode[] op) {
        if (!field(op[1], GEOMETRY, "sectionMetadataBuffer", "L" + BUFFER + ";")
            || !call(op[2], Opcodes.INVOKEVIRTUAL, BUFFER, "free", "()V")
            || op[3].getOpcode() != Opcodes.LCONST_0
            || op[4].getOpcode() != Opcodes.LSTORE
            || op[5].getOpcode() != Opcodes.GETSTATIC
            || !field(op[6], CAPS, "canQueryGpuMemory", "Z")
            || op[7].getOpcode() != Opcodes.IFEQ
            || !finish(op[8])
            || op[9].getOpcode() != Opcodes.GETSTATIC
            || !call(op[10], Opcodes.INVOKEVIRTUAL, CAPS, "getFreeDedicatedGpuMemory", "()J")
            || op[11].getOpcode() != Opcodes.LSTORE) return false;
        return field(op[13], GEOMETRY, "geometryBuffer", "L" + BUFFER + ";")
            && call(op[14], Opcodes.INVOKEVIRTUAL, BUFFER, "isSparse", "()Z")
            && op[15].getOpcode() == Opcodes.IFEQ
            && call(op[20], Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL15C", "glBindBuffer", "(II)V")
            && field(op[24], GEOMETRY, "sparseCommitment", "J")
            && op[25].getOpcode() == Opcodes.ICONST_0
            && call(
                op[26],
                Opcodes.INVOKESTATIC,
                "org/lwjgl/opengl/ARBSparseBuffer",
                "glBufferPageCommitmentARB",
                "(IJJZ)V")
            && call(op[29], Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL15C", "glBindBuffer", "(II)V")
            && finish(op[30])
            && field(op[32], GEOMETRY, "isExternalGeometryBuffer", "Z")
            && op[33].getOpcode() == Opcodes.IFNE
            && field(op[35], GEOMETRY, "geometryBuffer", "L" + BUFFER + ";")
            && call(op[36], Opcodes.INVOKEVIRTUAL, BUFFER, "free", "()V")
            && finish(op[37]);
    }

    private static boolean finish(AbstractInsnNode op) {
        return call(op, Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL11C", "glFinish", "()V");
    }

    private static boolean field(AbstractInsnNode op, String owner, String name, String desc) {
        return op instanceof FieldInsnNode field && op.getOpcode() == Opcodes.GETFIELD
            && owner.equals(field.owner)
            && name.equals(field.name)
            && desc.equals(field.desc);
    }

    private static boolean call(AbstractInsnNode op, int opcode, String owner, String name, String desc) {
        return op instanceof MethodInsnNode call && op.getOpcode() == opcode
            && owner.equals(call.owner)
            && name.equals(call.name)
            && desc.equals(call.desc);
    }
}
