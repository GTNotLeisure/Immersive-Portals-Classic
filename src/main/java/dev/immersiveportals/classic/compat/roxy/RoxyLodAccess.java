package dev.immersiveportals.classic.compat.roxy;

import java.io.IOException;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public class RoxyLodAccess {

    public static final String BACKEND_CLASS = "me.cortex.voxy.common.config.storage.rocksdb.RocksDBStorageBackend";
    private static final String BACKEND = BACKEND_CLASS.replace('.', '/');
    private static final String MODERN = "net/rasanovum/roxy/legacy/modern/";
    private static final String WORLD = MODERN + "WorldRuntime";
    private static final String SECTION = "me/cortex/voxy/common/world/WorldSection";
    private static final String MAPPER = MODERN + "WorldMapper";
    private static final String BLOCK = MODERN + "BlockState";
    private static final String STATE = Type.getInternalName(RoxyLodSource.State.class);
    private static final String DB = "Lorg/rocksdb/RocksDB;";
    private static final String FAMILY = "Lorg/rocksdb/ColumnFamilyHandle;";
    private static final int ACCESS = Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNTHETIC;

    private RoxyLodAccess() {}

    protected static boolean recycleSections(ClassNode type, boolean engine) {
        if (!engine) {
            String map = "Lit/unimi/dsi/fastutil/longs/Long2ObjectLinkedOpenHashMap;";
            if (!field(type, "lruSecondaryCache", map)) return false;
            type.interfaces.add(Type.getInternalName(RoxyWorldPreparation.Sections.class));
            getter(type, "lruSecondaryCache", map);
            return true;
        }
        var free = method(type, "free", "()V");
        String tracker = "Lme/cortex/voxy/common/world/ActiveSectionTracker;";
        if (free == null || !field(type, "sectionTracker", tracker)) return false;
        for (var instruction : free.instructions.toArray()) {
            if (instruction.getOpcode() != Opcodes.RETURN) continue;
            var release = new InsnList();
            release.add(new VarInsnNode(Opcodes.ALOAD, 0));
            release.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "sectionTracker", tracker));
            release.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, SECTION, "_releaseArray", "()V")));
            release.add(
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    Type.getInternalName(RoxyWorldPreparation.class),
                    "releaseSections",
                    "(Ljava/lang/Object;Ljava/lang/invoke/MethodHandle;)V",
                    false));
            free.instructions.insertBefore(instruction, release);
            free.maxStack = Math.max(free.maxStack, 2);
            return true;
        }
        return false;
    }

    public static void terrain(ClassNode type) {
        if (!field(type, "world", "L" + WORLD + ";")) return;
        type.interfaces.add(Type.getInternalName(RoxyLodSource.RuntimeView.class));
        getter(type, "world", "L" + WORLD + ";");
    }

    public static byte[] runtime(byte[] source, boolean world) {
        var reader = new ClassReader(source);
        var type = new ClassNode();
        reader.accept(type, 0);
        if (!(world ? world(type) : mapper(type))) return source;
        var writer = new ClassWriter(reader, 0);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static boolean world(ClassNode type) {
        var read = method(type, "readSection", "(IIII)[J");
        if (!WORLD.equals(type.name) || !field(type, "mapper", "L" + MAPPER + ";")
            || !field(type, "closed", "Z")
            || read == null) return false;
        var constructor = method(type, "<init>", "(Ljava/nio/file/Path;)V");
        if (constructor == null) return false;
        // Keep the backend created for this world. No second open, lookup by save path or global DB handle.
        for (var instruction : constructor.instructions.toArray()) {
            if (!(instruction instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESPECIAL
                || !BACKEND.equals(call.owner)
                || !"<init>".equals(call.name)
                || !"(Ljava/lang/String;)V".equals(call.desc)
                || !(call.getNext() instanceof VarInsnNode local)
                || local.getOpcode() != Opcodes.ASTORE) continue;
            type.visitField(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC,
                "ipclassic$storage",
                "Ljava/lang/Object;",
                null,
                null)
                .visitEnd();
            var store = new InsnList();
            store.add(new VarInsnNode(Opcodes.ALOAD, 0));
            store.add(new VarInsnNode(Opcodes.ALOAD, local.var));
            store.add(new FieldInsnNode(Opcodes.PUTFIELD, WORLD, "ipclassic$storage", "Ljava/lang/Object;"));
            constructor.instructions.insert(local, store);
            constructor.maxStack = Math.max(2, constructor.maxStack);
            type.interfaces.add(Type.getInternalName(RoxyLodSource.World.class));
            getter(type, "mapper", "L" + MAPPER + ";");
            getter(type, "closed", "Z");
            getter(type, "ipclassic$storage", "Ljava/lang/Object;");
            bufferedRead(type, read);
            return true;
        }
        return false;
    }

    /*
     * Shift local slots only in the portal copy of the matched method with relative frames.
     */
    private static void bufferedRead(ClassNode type, MethodNode read) {
        if ((read.access & (Opcodes.ACC_STATIC | Opcodes.ACC_SYNCHRONIZED)) != Opcodes.ACC_SYNCHRONIZED) return;
        var buffered = new MethodNode(
            ACCESS | Opcodes.ACC_SYNCHRONIZED,
            "ipclassic$readSection",
            "(IIII[J)[J",
            null,
            null);
        read.accept(buffered);
        MethodInsnNode copy = null;
        int buffer = 5;
        for (var instruction : buffered.instructions.toArray()) {
            if (instruction instanceof VarInsnNode local && local.var >= buffer) local.var++;
            if (instruction instanceof FrameNode frame && (frame.type == Opcodes.F_NEW || frame.type == Opcodes.F_FULL))
                return;
            if (instruction instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKEVIRTUAL
                && SECTION.equals(call.owner)
                && "copyData".equals(call.name)
                && "()[J".equals(call.desc)) {
                if (copy != null) return;
                copy = call;
            }
        }
        if (copy == null) return;
        buffered.instructions.insertBefore(copy, new VarInsnNode(Opcodes.ALOAD, buffer));
        copy.name = "copyDataTo";
        copy.desc = "([J)V";
        buffered.instructions.insert(copy, new VarInsnNode(Opcodes.ALOAD, buffer));
        buffered.localVariables = null;
        buffered.maxLocals++;
        type.methods.add(buffered);
    }

    private static boolean mapper(ClassNode type) {
        if (!MAPPER.equals(type.name) || !field(type, "biomes", "Ljava/util/List;")
            || method(type, "getBlockStateFromBlockId", "(I)L" + BLOCK + ";") == null
            || method(type, "getBlockStateCount", "()I") == null) return false;
        type.interfaces.add(Type.getInternalName(RoxyLodSource.Mapper.class));
        var state = type.visitMethod(ACCESS, "ipclassic$state", "(I)L" + STATE + ";", null, null);
        state.visitCode();
        state.visitVarInsn(Opcodes.ALOAD, 0);
        state.visitVarInsn(Opcodes.ILOAD, 1);
        state.visitMethodInsn(Opcodes.INVOKEVIRTUAL, MAPPER, "getBlockStateFromBlockId", "(I)L" + BLOCK + ";", false);
        state.visitVarInsn(Opcodes.ASTORE, 2);
        state.visitTypeInsn(Opcodes.NEW, STATE);
        state.visitInsn(Opcodes.DUP);
        for (String name : new String[] { "name", "metadata", "opacity" }) {
            state.visitVarInsn(Opcodes.ALOAD, 2);
            state.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                BLOCK,
                name,
                "name".equals(name) ? "()Ljava/lang/String;" : "()I",
                false);
        }
        state.visitMethodInsn(Opcodes.INVOKESPECIAL, STATE, "<init>", "(Ljava/lang/String;II)V", false);
        state.visitInsn(Opcodes.ARETURN);
        state.visitMaxs(5, 3);
        state.visitEnd();
        // WorldMapper's list is append-only. Preserve the same monitor as registerBiome and getBiomeEntries.
        int flags = ACCESS | Opcodes.ACC_SYNCHRONIZED;
        var count = type.visitMethod(flags, "ipclassic$biomeCount", "()I", null, null);
        count.visitCode();
        count.visitVarInsn(Opcodes.ALOAD, 0);
        count.visitFieldInsn(Opcodes.GETFIELD, MAPPER, "biomes", "Ljava/util/List;");
        count.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "size", "()I", true);
        count.visitInsn(Opcodes.IRETURN);
        count.visitMaxs(1, 1);
        count.visitEnd();
        var biome = type.visitMethod(flags, "ipclassic$biome", "(I)Ljava/lang/String;", null, null);
        biome.visitCode();
        biome.visitVarInsn(Opcodes.ALOAD, 0);
        biome.visitFieldInsn(Opcodes.GETFIELD, MAPPER, "biomes", "Ljava/util/List;");
        biome.visitVarInsn(Opcodes.ILOAD, 1);
        biome.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "get", "(I)Ljava/lang/Object;", true);
        biome.visitTypeInsn(Opcodes.CHECKCAST, MAPPER + "$BiomeEntry");
        biome.visitFieldInsn(Opcodes.GETFIELD, MAPPER + "$BiomeEntry", "biome", "Ljava/lang/String;");
        biome.visitInsn(Opcodes.ARETURN);
        biome.visitMaxs(2, 2);
        biome.visitEnd();
        return true;
    }

    public static byte[] storage(byte[] source) {
        var reader = new ClassReader(source);
        var type = new ClassNode();
        reader.accept(type, 0);
        if (!BACKEND.equals(type.name) || !field(type, "db", DB)
            || !field(type, "worldSections", FAMILY)
            || !field(type, "idMappings", FAMILY)) return source;
        var template = new ClassNode();
        try (var stream = RoxyLodAccess.class.getResourceAsStream("RoxyStorageTemplate.class")) {
            if (stream == null) return source;
            new ClassReader(stream).accept(template, ClassReader.SKIP_DEBUG);
        } catch (IOException unavailable) {
            return source;
        }
        var queue = method(template, "ipclassic$queueFlush", "(" + DB + FAMILY + FAMILY + "J)[J");
        if (queue == null || (queue.access & Opcodes.ACC_STATIC) == 0) return source;
        type.interfaces.add(Type.getInternalName(RoxyLodSource.Storage.class));
        type.methods.add(queue);
        var flush = type.visitMethod(ACCESS, "ipclassic$flush", "(J)[J", null, null);
        flush.visitCode();
        for (String name : new String[] { "db", "worldSections", "idMappings" }) {
            flush.visitVarInsn(Opcodes.ALOAD, 0);
            flush.visitFieldInsn(Opcodes.GETFIELD, BACKEND, name, "db".equals(name) ? DB : FAMILY);
        }
        flush.visitVarInsn(Opcodes.LLOAD, 1);
        flush.visitMethodInsn(Opcodes.INVOKESTATIC, BACKEND, queue.name, queue.desc, false);
        flush.visitInsn(Opcodes.ARETURN);
        flush.visitMaxs(5, 3);
        flush.visitEnd();
        trackMissing(type);
        var writer = new ClassWriter(reader, 0);
        type.accept(writer);
        return writer.toByteArray();
    }

    /*
     * Voxy also returns null on decode errors. Count only the original RocksDB NOT_FOUND branch.
     */
    private static void trackMissing(ClassNode type) {
        String buffer = "Lme/cortex/voxy/common/util/MemoryBuffer;";
        var read = method(type, "getSectionData", "(J" + buffer + ")" + buffer);
        if (read == null || (read.access & Opcodes.ACC_STATIC) != 0) return;
        String get = "(" + FAMILY + "Lorg/rocksdb/ReadOptions;Ljava/nio/ByteBuffer;Ljava/nio/ByteBuffer;)I";
        for (var instruction : read.instructions.toArray()) {
            if (!(instruction instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKEVIRTUAL
                || !"org/rocksdb/RocksDB".equals(call.owner)
                || !"get".equals(call.name)
                || !get.equals(call.desc)
                || !(next(call) instanceof VarInsnNode store)
                || store.getOpcode() != Opcodes.ISTORE
                || !(next(store) instanceof VarInsnNode load)
                || load.getOpcode() != Opcodes.ILOAD
                || load.var != store.var) continue;
            var value = next(load);
            if (value == null || value.getOpcode() != Opcodes.ICONST_M1) return;
            var branch = next(value);
            if (branch == null || branch.getOpcode() != Opcodes.IF_ICMPNE) return;
            var missing = next(branch);
            if (missing == null || missing.getOpcode() != Opcodes.ACONST_NULL) return;
            String name = "ipclassic$misses";
            type.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, name, "J", null, null)
                .visitEnd();
            var count = new InsnList();
            count.add(new VarInsnNode(Opcodes.ALOAD, 0));
            count.add(new InsnNode(Opcodes.DUP));
            count.add(new FieldInsnNode(Opcodes.GETFIELD, BACKEND, name, "J"));
            count.add(new InsnNode(Opcodes.LCONST_1));
            count.add(new InsnNode(Opcodes.LADD));
            count.add(new FieldInsnNode(Opcodes.PUTFIELD, BACKEND, name, "J"));
            read.instructions.insertBefore(missing, count);
            read.maxStack = Math.max(read.maxStack, 5);
            var getter = type.visitMethod(ACCESS, name, "()J", null, null);
            getter.visitCode();
            getter.visitVarInsn(Opcodes.ALOAD, 0);
            getter.visitFieldInsn(Opcodes.GETFIELD, BACKEND, name, "J");
            getter.visitInsn(Opcodes.LRETURN);
            getter.visitMaxs(2, 1);
            getter.visitEnd();
            return;
        }
    }

    private static AbstractInsnNode next(AbstractInsnNode instruction) {
        var next = instruction.getNext();
        while (next != null && next.getOpcode() < 0) next = next.getNext();
        return next;
    }

    private static void getter(ClassNode type, String field, String descriptor) {
        String name = field.startsWith("ipclassic$") ? field : "ipclassic$" + field;
        boolean flag = "Z".equals(descriptor);
        var getter = type.visitMethod(ACCESS, name, flag ? "()Z" : "()Ljava/lang/Object;", null, null);
        getter.visitCode();
        getter.visitVarInsn(Opcodes.ALOAD, 0);
        getter.visitFieldInsn(Opcodes.GETFIELD, type.name, field, descriptor);
        getter.visitInsn(flag ? Opcodes.IRETURN : Opcodes.ARETURN);
        getter.visitMaxs(1, 1);
        getter.visitEnd();
    }

    private static boolean field(ClassNode type, String name, String descriptor) {
        for (var field : type.fields) {
            if (field.name.equals(name) && field.desc.equals(descriptor) && (field.access & Opcodes.ACC_STATIC) == 0)
                return true;
        }
        return false;
    }

    private static MethodNode method(ClassNode type, String name, String descriptor) {
        for (var method : type.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) return method;
        }
        return null;
    }
}
