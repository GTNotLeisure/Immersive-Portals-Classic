package dev.immersiveportals.classic.compat.roxy;

import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.zip.CRC32;

import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;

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
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;

public class RoxyTerrainHooks {

    private static final String TERRAIN = "net.rasanovum.roxy.legacy.modern.TerrainRuntime";
    private static final String WORLD = "net/rasanovum/roxy/legacy/modern/WorldRuntime";
    private static final String WORLD_MAPPER = "net/rasanovum/roxy/legacy/modern/WorldMapper";
    private static final String WORLD_CLASS = WORLD.replace('/', '.');
    private static final String MAPPER_CLASS = WORLD_MAPPER.replace('/', '.');
    private static final long ROXY_051_TERRAIN_CRC = 0xFB082DF7L;
    private static final long ROXY_051_MAPPER_CRC = 0x6C19A108L;
    private static final long ROXY_051_WORLD_CRC = 0x9235DB02L;
    private static final String RENDERER = "me.cortex.voxy.client.core.VoxyRenderSystem";
    private static final String MESHER = "me.cortex.voxy.client.core.rendering.building.RenderDataFactory";
    private static final String MODEL_FACTORY = "me.cortex.voxy.client.core.model.ModelFactory";
    private static final String NODES = "me.cortex.voxy.client.core.rendering.hierachical.AsyncNodeManager";
    private static final String NODE_MANAGER = "me.cortex.voxy.client.core.rendering.hierachical.NodeManager";
    private static final String DOWNLOAD = "me.cortex.voxy.client.core.rendering.util.DownloadStream";
    private static final String REUSE = "me.cortex.voxy.client.core.RenderResourceReuse";
    private static final String RENDERING = "me/cortex/voxy/client/core/rendering/";
    private static final String TREE = RENDERING + "hierachical/";
    private static final String TRACKER = RENDERING + "RenderDistanceTracker";
    private static final String HIERARCHY = Type.getInternalName(RoxyHierarchy.class);
    private static final String HANDLE = "Ljava/lang/invoke/MethodHandle;";
    private static final String THREAD_POOL = "me.cortex.voxy.common.thread.UnifiedServiceThreadPool";
    private static final String ENGINE = "me.cortex.voxy.common.world.WorldEngine";
    private static final String ACTIVE_SECTIONS = "me.cortex.voxy.common.world.ActiveSectionTracker";
    private static final String SHADER_LOADER = "me.cortex.voxy.client.core.gl.shader.ShaderLoader";
    private static final String SHADER_BUILDER = "me.cortex.voxy.client.core.gl.shader.Shader$Builder";
    private static final String SHADER_DATA = "net.rasanovum.roxy.legacy.modern.ShaderPipelineData";
    private static final String BUFFER = "me.cortex.voxy.client.core.gl.GlBuffer";
    private static final String GEOMETRY = "net.rasanovum.roxy.legacy.modern.GeometryHooks";
    private static final String RASTERIZER = "me/cortex/voxy/client/core/model/bakery/SoftwareRasterizer";
    private static final String ATLAS = "dev/immersiveportals/classic/client/render/PortalBlockAtlas";
    private static final String CONSTRUCTOR = "(Lme/cortex/voxy/common/world/WorldEngine;"
        + "Lme/cortex/voxy/common/thread/ServiceManager;)V";
    private static final long VOXY_0221_RENDERER_CRC = 0x5EB592E4L;
    private static final long VOXY_0221_MESHER_CRC = 0xE26A6E6CL;
    private static final long VOXY_0221_MODEL_FACTORY_CRC = 0x52960EBBL;
    private static final long VOXY_0221_NODES_CRC = 0x85FB0DDCL;
    private static final long VOXY_0221_NODE_MANAGER_CRC = 0xB868D1C4L;
    private static final long VOXY_0221_DOWNLOAD_CRC = 0xA5B40D29L;
    private static final long VOXY_0221_REUSE_CRC = 0x654A6C2CL;
    private static final long VOXY_0221_THREAD_POOL_CRC = 0x19A7BDDDL;
    private static final long VOXY_0221_ENGINE_CRC = 0x8C0EE137L;
    private static final long VOXY_0221_ACTIVE_SECTIONS_CRC = 0x13590CA8L;
    private static final long VOXY_0221_SHADER_LOADER_CRC = 0x18A02444L;
    private static final long VOXY_0221_BUILDER_CRC = 0x4C2D2D9DL;
    private static final long VOXY_0221_BUFFER_CRC = 0xF8020FEDL;
    private static final long ROXY_051_GEOMETRY_CRC = 0x8A0E33A4L;
    private static final long ROXY_051_SHADER_DATA_CRC = 0x3A4E95BCL;
    private static final String BRIDGE = Type.getInternalName(RoxyTerrainHooks.class);
    private static final Map<Class<?>, Map<String, String>> SOURCES = new WeakHashMap<>();
    private static final Map<String, Long> BUFFER_OWNERS = Map.of(
        RoxyGeometryRelease.CLASS_NAME,
        0xAA0CE10AL,
        RoxyViewportPool.CLASS_NAME,
        0xDC4636FAL,
        RoxyViewportPool.MODEL_CLASS,
        0x7E64366BL,
        RoxyViewportPool.CLEANER_CLASS,
        0x13BBABBAL,
        RoxyViewportPool.TRAVERSAL_CLASS,
        0x03532A0CL);

    private RoxyTerrainHooks() {}

    public static byte[] transform(byte[] source, String name) {
        if (source == null || name == null) return source;
        if (!TERRAIN.equals(name) && !RENDERER.equals(name)
            && !MESHER.equals(name)
            && !MODEL_FACTORY.equals(name)
            && !THREAD_POOL.equals(name)
            && !ENGINE.equals(name)
            && !ACTIVE_SECTIONS.equals(name)
            && !GEOMETRY.equals(name)
            && !SHADER_BUILDER.equals(name)
            && !SHADER_DATA.equals(name)
            && !SHADER_LOADER.equals(name)
            && !NODES.equals(name)
            && !RoxyNodeStorage.handles(name)
            && !NODE_MANAGER.equals(name)
            && !DOWNLOAD.equals(name)
            && !REUSE.equals(name)
            && !BUFFER_OWNERS.containsKey(name)
            && !WORLD_CLASS.equals(name)
            && !MAPPER_CLASS.equals(name)
            && !RoxyLodAccess.BACKEND_CLASS.equals(name)
            && !BUFFER.equals(name)) return source;
        try {
            return supported() ? redirect(source, name) : source;
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Keeping the original implementation of " + name, failure);
            return source;
        }
    }

    public static boolean supported() {
        return Mods.roxyTerrain();
    }

    private static byte[] redirect(byte[] source, String name) {
        if (RoxyNodeStorage.handles(name)) return RoxyNodeStorage.transform(source, name);
        if (WORLD_CLASS.equals(name) || MAPPER_CLASS.equals(name) || RoxyLodAccess.BACKEND_CLASS.equals(name)) {
            if (System.getProperty("roxy.developmentBridgeJar") != null) return source;
            if (RoxyLodAccess.BACKEND_CLASS.equals(name)) {
                // Roxy verifies the complete Voxy archive before opening this loader.
                return RuntimeTypes.SUPPORTED ? RoxyLodAccess.storage(source) : source;
            }
            boolean world = WORLD_CLASS.equals(name);
            var checksum = new CRC32();
            checksum.update(source);
            if (checksum.getValue() != (world ? ROXY_051_WORLD_CRC : ROXY_051_MAPPER_CRC)) return source;
            return RoxyLodAccess.runtime(source, world);
        }
        var bufferOwner = BUFFER_OWNERS.get(name);
        if (bufferOwner != null) {
            if (System.getProperty("roxy.developmentBridgeJar") != null) return source;
            var checksum = new CRC32();
            checksum.update(source);
            if (checksum.getValue() != bufferOwner) return source;
            if (RoxyGeometryRelease.CLASS_NAME.equals(name)) source = RoxyGeometryRelease.transform(source);
            return RoxyViewportPool.transform(source);
        }
        long expected = switch (name) {
            case TERRAIN -> ROXY_051_TERRAIN_CRC;
            case RENDERER -> VOXY_0221_RENDERER_CRC;
            case MESHER -> VOXY_0221_MESHER_CRC;
            case MODEL_FACTORY -> VOXY_0221_MODEL_FACTORY_CRC;
            case THREAD_POOL -> VOXY_0221_THREAD_POOL_CRC;
            case ENGINE -> VOXY_0221_ENGINE_CRC;
            case ACTIVE_SECTIONS -> VOXY_0221_ACTIVE_SECTIONS_CRC;
            case NODES -> VOXY_0221_NODES_CRC;
            case NODE_MANAGER -> VOXY_0221_NODE_MANAGER_CRC;
            case DOWNLOAD -> VOXY_0221_DOWNLOAD_CRC;
            case REUSE -> VOXY_0221_REUSE_CRC;
            case SHADER_LOADER -> VOXY_0221_SHADER_LOADER_CRC;
            case SHADER_DATA -> ROXY_051_SHADER_DATA_CRC;
            case SHADER_BUILDER -> VOXY_0221_BUILDER_CRC;
            case BUFFER -> VOXY_0221_BUFFER_CRC;
            case GEOMETRY -> ROXY_051_GEOMETRY_CRC;
            default -> -1;
        };
        var checksum = new CRC32();
        checksum.update(source, 0, source.length);
        if (checksum.getValue() != expected) return source;
        var reader = new ClassReader(source);
        var type = new ClassNode();
        reader.accept(type, 0);
        if (!name.replace('.', '/')
            .equals(type.name)) return source;
        for (var method : type.methods) {
            switch (name) {
                case ENGINE, ACTIVE_SECTIONS -> {
                    if (System.getProperty("roxy.developmentBridgeJar") != null || !RuntimeTypes.SUPPORTED
                        || !RoxyLodAccess.recycleSections(type, ENGINE.equals(name))) return source;
                }
                case TERRAIN -> {
                    if (!"<init>".equals(method.name)
                        || !"(Ljava/nio/file/Path;Ljava/nio/file/Path;)V".equals(method.desc)) continue;
                    if (!prepareWorld(method)) return source;
                    recycleStorage(type);
                    paceIngestion(type);
                    observeTerrainDepth(type);
                    RoxyLodAccess.terrain(type);
                }
                case NODES -> {
                    if (!"run".equals(method.name) || !"()V".equals(method.desc)) continue;
                    if (System.getProperty("roxy.developmentBridgeJar") != null || !wakeOnShutdown(type, method))
                        return source;
                    observeNodeUploads(type);
                }
                case NODE_MANAGER -> {
                    if (!"<init>".equals(method.name)) continue;
                    if (System.getProperty("roxy.developmentBridgeJar") != null) return source;
                    observeNewLeaves(type);
                }
                case DOWNLOAD -> {
                    if (!"flushWaitClear".equals(method.name) || !"()V".equals(method.desc)) continue;
                    if (System.getProperty("roxy.developmentBridgeJar") != null) return source;
                    observeDownloadQueues(type, method);
                    splitDownloadSubmission(type);
                }
                case REUSE -> {
                    if (!"giveBackGeometryBuffer".equals(method.name)
                        || !"(Lme/cortex/voxy/client/core/gl/GlBuffer;)V".equals(method.desc)) continue;
                    if (System.getProperty("roxy.developmentBridgeJar") != null) return source;
                    observeReturnedStorage(type, method);
                    observeReturnedAtlas(type);
                }
                case BUFFER -> {
                    if (!"<init>".equals(method.name) || !"(JIZJ)V".equals(method.desc)) continue;
                    if (!initializeBuffer(type, method)) return source;
                }
                case MODEL_FACTORY -> {
                    if (!"<init>".equals(method.name)) continue;
                    if (System.getProperty("roxy.developmentBridgeJar") != null || !reuseModelIds(type, method))
                        return source;
                }
                case MESHER -> {
                    if (!"generateMesh".equals(method.name)) continue;
                    if (System.getProperty("roxy.developmentBridgeJar") != null || !observeMeshStages(type, method))
                        return source;
                }
                case SHADER_BUILDER -> {
                    if (!"compileToProgram".equals(method.name) || !"()I".equals(method.desc)) continue;
                    if (System.getProperty("roxy.developmentBridgeJar") != null || !observePrograms(type, method))
                        return source;
                }
                case SHADER_DATA -> {
                    if (!"translucentFragPatch".equals(method.name) || !"()Ljava/lang/String;".equals(method.desc))
                        continue;
                    if (System.getProperty("roxy.developmentBridgeJar") != null || !patchTranslucent(method))
                        return source;
                    observePack(type);
                    if (Mods.angelicaRenderer()) bindFlippedTargets(type);
                }
                case SHADER_LOADER -> {
                    if (!"parse".equals(method.name) || !"(Ljava/lang/String;)Ljava/lang/String;".equals(method.desc))
                        continue;
                    if (!reuseShader(type, method)) return source;
                }
                case GEOMETRY -> {
                    if (!"setupTexture".equals(method.name) || !("(L" + RASTERIZER + ";)V").equals(method.desc))
                        continue;
                    if (!reuseAtlas(method)) return source;
                }
                case RENDERER -> {
                    if (!"<init>".equals(method.name) || !CONSTRUCTOR.equals(method.desc)) continue;
                    var collection = findCall(method, "java/lang/System", "gc", "()V");
                    if (collection == null) return source;
                    collection.owner = BRIDGE;
                    collection.name = "collect";
                    if (System.getProperty("roxy.developmentBridgeJar") == null) {
                        RoxyGeometryRelease.surround(type);
                        RoxyGeometryRelease.startup(type);
                        observeTerrainFrames(type);
                    }
                }
                default -> {
                    if (!"shutdown".equals(method.name) || !"()V".equals(method.desc)) continue;
                    var sleep = findCall(method, "java/lang/Thread", "sleep", "(J)V");
                    if (sleep == null || !(sleep.getPrevious() instanceof LdcInsnNode delay)
                        || !Long.valueOf(100L)
                            .equals(delay.cst))
                        return source;
                    // Preserve the worker exit loop, its monitor, interruption handling and final cleanup.
                    method.instructions.insertBefore(
                        sleep,
                        new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE, "shutdownPollMillis", "(J)J", false));
                }
            }
            var writer = new ClassWriter(reader, 0);
            type.accept(writer);
            return writer.toByteArray();
        }
        return source;
    }

    /*
     * A null mesh releases the section. Stop between stages before allocating the result.
     */
    private static boolean observeMeshStages(ClassNode type, MethodNode method) {
        String section = "me/cortex/voxy/common/world/WorldSection";
        if (!("(L" + section + ";)L" + RENDERING + "building/BuiltSection;").equals(method.desc)) return false;
        var prepare = findCall(method, Opcodes.INVOKEVIRTUAL, type.name, "prepareSectionData", "([J)I");
        var neighbors = findCall(
            method,
            Opcodes.INVOKEVIRTUAL,
            type.name,
            "acquireNeighborData",
            "(L" + section + ";I)V");
        var yz = findCall(method, Opcodes.INVOKEVIRTUAL, type.name, "generateYZFaces", "()V");
        var x = findCall(method, Opcodes.INVOKEVIRTUAL, type.name, "generateXFaces", "()V");
        if (prepare == null || neighbors == null
            || yz == null
            || x == null
            || !(nextInstruction(prepare) instanceof VarInsnNode flags)
            || flags.getOpcode() != Opcodes.ISTORE
            || flags.var != 2) return false;
        var cancelled = new LabelNode();
        method.instructions.insert(checkMeshOwner(type.name, cancelled));
        for (var stage : new AbstractInsnNode[] { flags, neighbors, yz, x })
            method.instructions.insert(stage, checkMeshOwner(type.name, cancelled));
        method.instructions.add(cancelled);
        method.instructions.add(new FrameNode(Opcodes.F_FULL, 2, new Object[] { type.name, section }, 0, null));
        method.instructions.add(new InsnNode(Opcodes.ACONST_NULL));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        return true;
    }

    private static InsnList checkMeshOwner(String mesher, LabelNode cancelled) {
        var check = new InsnList();
        check.add(new VarInsnNode(Opcodes.ALOAD, 0));
        check.add(new FieldInsnNode(Opcodes.GETFIELD, mesher, "world", "L" + ENGINE.replace('.', '/') + ";"));
        check.add(new VarInsnNode(Opcodes.ALOAD, 0));
        check.add(new FieldInsnNode(Opcodes.GETFIELD, mesher, "modelMan", "L" + MODEL_FACTORY.replace('.', '/') + ";"));
        check.add(
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                Type.getInternalName(RoxyResourceHandoff.class),
                "discardMesh",
                "(Ljava/lang/Object;Ljava/lang/Object;)Z",
                false));
        check.add(new JumpInsnNode(Opcodes.IFNE, cancelled));
        return check;
    }

    private static void observeReturnedStorage(ClassNode type, MethodNode method) {
        String texture = "me/cortex/voxy/client/core/gl/GlTexture";
        var hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new FieldInsnNode(Opcodes.GETSTATIC, type.name, "MODEL_TEXTURE_CACHE", "Ljava/util/ArrayList;"));
        hook.add(new FieldInsnNode(Opcodes.GETSTATIC, type.name, "GEOMETRY_BUFFER_CACHE", "Ljava/util/ArrayList;"));
        hook.add(new LdcInsnNode(new Handle(Opcodes.H_GETFIELD, texture, "id", "I")));
        hook.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, texture, "zero", "()L" + texture + ";")));
        hook.add(
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                Type.getInternalName(RoxyResourceHandoff.class),
                "returnedStorage",
                "(Ljava/lang/Object;Ljava/util/List;Ljava/util/List;" + HANDLE + HANDLE + ")V",
                false));
        beforeLastReturn(method, hook, 5);
    }

    private static void observeReturnedAtlas(ClassNode type) {
        String texture = "me/cortex/voxy/client/core/gl/GlTexture";
        String get = "()L" + texture + ";";
        for (var method : type.methods) {
            if (!"getOrCreateModelStoreTextureAtlas".equals(method.name) || !get.equals(method.desc)) continue;
            var clear = findCall(method, Opcodes.INVOKEVIRTUAL, texture, "zero", get);
            if (clear == null) return;
            var hook = new InsnList();
            hook.add(new InsnNode(Opcodes.DUP));
            hook.add(new FieldInsnNode(Opcodes.GETFIELD, texture, "id", "I"));
            hook.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, texture, "zero", get)));
            hook.add(
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    Type.getInternalName(RoxyResourceHandoff.class),
                    "clearAtlas",
                    "(Ljava/lang/Object;I" + HANDLE + ")Ljava/lang/Object;",
                    false));
            hook.add(new TypeInsnNode(Opcodes.CHECKCAST, texture));
            method.instructions.insertBefore(clear, hook);
            method.instructions.remove(clear);
            method.maxStack = Math.max(method.maxStack, 3);
            return;
        }
    }

    /*
     * Split fence submission from the native tick without consuming its callbacks.
     */
    private static void splitDownloadSubmission(ClassNode type) {
        for (var tick : type.methods) {
            if (!"tick".equals(tick.name) || !"()V".equals(tick.desc)) continue;
            var submit = new MethodNode(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNTHETIC,
                "ipclassic$submit",
                "()Z",
                null,
                null);
            tick.accept(submit);
            var clear = findCall(submit, Opcodes.INVOKEVIRTUAL, "java/util/ArrayList", "clear", "()V");
            if (clear == null) return;
            for (var instruction : submit.instructions.toArray()) {
                if (!(instruction instanceof JumpInsnNode branch) || branch.getOpcode() != Opcodes.IFNE) continue;
                var empty = branch.label;
                while (clear.getNext() != null) submit.instructions.remove(clear.getNext());
                submit.instructions.add(new InsnNode(Opcodes.ICONST_1));
                submit.instructions.add(new InsnNode(Opcodes.IRETURN));
                submit.instructions.add(empty);
                submit.instructions.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
                submit.instructions.add(new InsnNode(Opcodes.ICONST_0));
                submit.instructions.add(new InsnNode(Opcodes.IRETURN));
                submit.localVariables = null;
                String downloads = Type.getInternalName(RoxyResourceHandoff.Downloads.class);
                type.interfaces.add(downloads);
                type.methods.add(submit);
                var observe = new InsnList();
                observe.add(new VarInsnNode(Opcodes.ALOAD, 0));
                observe.add(
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        Type.getInternalName(RoxyResourceHandoff.class),
                        "downloads",
                        "(L" + downloads + ";)V",
                        false));
                tick.instructions.insert(observe);
                return;
            }
        }
    }

    private static void observeDownloadQueues(ClassNode type, MethodNode method) {
        var hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        readQueue(hook, type, "frames", "Ljava/util/Deque;");
        readQueue(hook, type, "thisFrameAllocations", "Lit/unimi/dsi/fastutil/longs/LongArrayList;");
        readQueue(hook, type, "downloadList", "Ljava/util/Deque;");
        readQueue(hook, type, "thisFrameDownloadList", "Ljava/util/ArrayList;");
        hook.add(
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                Type.getInternalName(RoxyResourceHandoff.class),
                "deferEmptyFlush",
                "(Ljava/lang/Object;" + "Ljava/util/Collection;".repeat(4) + ")Z",
                false));
        var original = new LabelNode();
        hook.add(new JumpInsnNode(Opcodes.IFEQ, original));
        hook.add(new InsnNode(Opcodes.RETURN));
        hook.add(original);
        hook.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        method.instructions.insert(hook);
        method.maxStack = Math.max(5, method.maxStack);
    }

    private static void readQueue(InsnList hook, ClassNode type, String field, String descriptor) {
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, field, descriptor));
    }

    /*
     * Only the render path publishes completed depth. prepare() can expose the same texture before it is cleared.
     */
    private static void observeTerrainDepth(ClassNode type) {
        for (var method : type.methods) {
            if (!"render".equals(method.name) || !"([F[FDDDIF)V".equals(method.desc)) continue;
            for (var instruction : method.instructions.toArray()) {
                if (!(instruction instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.PUTSTATIC
                    || !"net/rasanovum/roxy/legacy/shader/ShaderHooks".equals(field.owner)
                    || !"translucentDepth".equals(field.name)
                    || !"I".equals(field.desc)) continue;
                method.instructions.insertBefore(field, new InsnNode(Opcodes.DUP));
                method.instructions.insert(field, hierarchyCall("depthTexture", "(I)V"));
                method.maxStack++;
                return;
            }
        }
    }

    private static void observeTerrainFrames(ClassNode type) {
        for (var method : type.methods) {
            boolean constructor = "<init>".equals(method.name) && CONSTRUCTOR.equals(method.desc);
            if (!constructor
                && !("renderOpaque".equals(method.name) && ("(L" + RENDERING + "Viewport;II)V").equals(method.desc)))
                continue;
            var hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "renderDistanceTracker", "L" + TRACKER + ";"));
            if (constructor) {
                hook.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, TRACKER, "setCenterAndProcess", "(DD)Z")));
                hook.add(hierarchyCall("prime", "(Ljava/lang/Object;" + HANDLE + ")V"));
            } else {
                hook.add(hierarchyCall("rendered", "(Ljava/lang/Object;)V"));
            }
            beforeLastReturn(method, hook, 2);
        }
    }

    private static void observeNewLeaves(ClassNode type) {
        for (var method : type.methods) {
            var hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            if ("<init>".equals(method.name)) {
                hook.add(hierarchyCall("begin", "(Ljava/lang/Object;)V"));
                beforeLastReturn(method, hook, 1);
                continue;
            }
            if (!"finishRequest".equals(method.name)) continue;
            boolean root = ("(L" + TREE + "SingleNodeRequest;)V").equals(method.desc);
            if (!root && !("(IL" + TREE + "NodeChildRequest;)V").equals(method.desc)) continue;
            int slot = root ? 1 : 2;
            String request = TREE + (root ? "SingleNodeRequest" : "NodeChildRequest");
            hook.add(new VarInsnNode(Opcodes.ALOAD, slot));
            hook.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, request, "getPosition", "()J", false));
            hook.add(new VarInsnNode(Opcodes.ALOAD, slot));
            hook.add(
                new MethodInsnNode(
                    Opcodes.INVOKEVIRTUAL,
                    request,
                    root ? "getChildExistence" : "getMsk",
                    "()B",
                    false));
            if (root) {
                hook.add(new InsnNode(Opcodes.ACONST_NULL));
                hook.add(new InsnNode(Opcodes.ACONST_NULL));
            } else {
                hook.add(new VarInsnNode(Opcodes.ALOAD, slot));
                hook.add(
                    new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, request, "getChildChildExistence", "(I)B")));
            }
            hook.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKEVIRTUAL, type.name, "processRequest", "(J)V")));
            hook.add(new LdcInsnNode(new Handle(Opcodes.H_INVOKESTATIC, type.name, "makeChildPos", "(JI)J")));
            hook.add(
                hierarchyCall(
                    "completed",
                    "(Ljava/lang/Object;JBLjava/lang/Object;" + HANDLE + HANDLE + HANDLE + ")V"));
            beforeLastReturn(method, hook, 8);
        }
    }

    private static void observeNodeUploads(ClassNode type) {
        String results = type.name + "$SyncResults";
        String buffer = "me/cortex/voxy/common/util/MemoryBuffer";
        String locations = "Lit/unimi/dsi/fastutil/ints/Int2IntOpenHashMap;";
        for (var method : type.methods) {
            boolean stop = "stop".equals(method.name) && "()V".equals(method.desc);
            if (!stop && !"tick".equals(method.name)) continue;
            var hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "manager", "L" + TREE + "NodeManager;"));
            if (stop) {
                hook.add(hierarchyCall("stop", "(Ljava/lang/Object;)V"));
                method.instructions.insert(hook);
                continue;
            }
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (!(op instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.PUTFIELD
                    || !type.name.equals(field.owner)
                    || !"usedGeometryAmount".equals(field.name)) continue;
                /*
                 * The results in slot 3 still belong to the render thread until the following compareAndSet.
                 */
                hook.add(new VarInsnNode(Opcodes.ALOAD, 3));
                hook.add(new FieldInsnNode(Opcodes.GETFIELD, results, "scatterWriteLocationMap", locations));
                hook.add(new VarInsnNode(Opcodes.ALOAD, 3));
                hook.add(new FieldInsnNode(Opcodes.GETFIELD, results, "scatterWriteBuffer", "L" + buffer + ";"));
                hook.add(
                    new LdcInsnNode(
                        new Handle(Opcodes.H_INVOKEVIRTUAL, buffer, "asByteBuffer", "()Ljava/nio/ByteBuffer;")));
                hook.add(
                    hierarchyCall(
                        "uploaded",
                        "(Ljava/lang/Object;" + locations + "Ljava/lang/Object;" + HANDLE + ")V"));
                method.instructions.insert(op, hook);
                method.maxStack = Math.max(4, method.maxStack);
                break;
            }
        }
    }

    private static MethodInsnNode hierarchyCall(String name, String descriptor) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, HIERARCHY, name, descriptor, false);
    }

    private static void beforeLastReturn(MethodNode method, InsnList hook, int stack) {
        var exit = method.instructions.getLast();
        while (exit != null && exit.getOpcode() < 0) exit = exit.getPrevious();
        if (exit == null || exit.getOpcode() != Opcodes.RETURN) return;
        method.instructions.insertBefore(exit, hook);
        method.maxStack = Math.max(stack, method.maxStack);
    }

    private static void observePack(ClassNode type) {
        for (var method : type.methods) {
            if (!"<init>".equals(method.name) || !"(Ljava/lang/Object;)V".equals(method.desc)) continue;
            var provider = findCall(
                method,
                "net/rasanovum/roxy/legacy/shader/ShaderHooks",
                "sourcesFor",
                "(Ljava/lang/Object;)[Ljava/lang/Object;");
            if (provider == null) return;
            var lookup = new Handle(Opcodes.H_INVOKESTATIC, provider.owner, provider.name, provider.desc);
            var capture = new InsnList();
            capture.add(new InsnNode(Opcodes.DUP));
            capture.add(new LdcInsnNode(lookup));
            capture.add(
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    Type.getInternalName(RoxyShaderWarmup.class),
                    "primary",
                    "([Ljava/lang/Object;Ljava/lang/invoke/MethodHandle;)V",
                    false));
            method.instructions.insert(provider, capture);
            method.maxStack += 2;
            return;
        }
    }

    private static boolean observePrograms(ClassNode type, MethodNode method) {
        String gl = "org/lwjgl/opengl/GL20C";
        var create = findCall(method, gl, "glCreateProgram", "()I");
        var attach = findCall(method, gl, "glAttachShader", "(II)V");
        var compile = findCall(
            method,
            type.name,
            "createShader",
            "(Lme/cortex/voxy/client/core/gl/shader/ShaderType;Ljava/lang/String;)I");
        var link = findCall(method, gl, "glLinkProgram", "(I)V");
        var linked = findCall(method, type.name, "verifyProgramLinked", "(I)V");
        if (create == null || attach == null
            || compile == null
            || link == null
            || linked == null
            || (method.access & Opcodes.ACC_STATIC) != 0
            || method.instructions.indexOf(create) >= method.instructions.indexOf(compile)
            || method.instructions.indexOf(compile) >= method.instructions.indexOf(attach)
            || method.instructions.indexOf(attach) >= method.instructions.indexOf(link)
            || !(nextInstruction(create) instanceof VarInsnNode allocation)
            || allocation.getOpcode() != Opcodes.ISTORE
            || allocation.var != 1
            || !(previousInstruction(attach) instanceof VarInsnNode stage)
            || stage.getOpcode() != Opcodes.ILOAD
            || !(previousInstruction(stage) instanceof VarInsnNode target)
            || target.getOpcode() != Opcodes.ILOAD
            || target.var != allocation.var
            || !(previousInstruction(link) instanceof VarInsnNode program)
            || program.getOpcode() != Opcodes.ILOAD
            || program.var != allocation.var
            || !(nextInstruction(link) instanceof VarInsnNode shaders)
            || shaders.getOpcode() != Opcodes.ALOAD
            || shaders.var != 2) return false;
        String owner = Type.getInternalName(RoxyShaderWarmup.class);
        method.instructions.insert(new MethodInsnNode(Opcodes.INVOKESTATIC, owner, "begin", "()V", false));
        var sources = new InsnList();
        sources.add(new InsnNode(Opcodes.DUP2));
        sources.add(
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                owner,
                "source",
                "(Ljava/lang/Object;Ljava/lang/String;)V",
                false));
        method.instructions.insertBefore(compile, sources);
        if (!observeCompute(method, compile, link, linked)) return false;
        /*
         * The original builder has no external attribute or output bindings before link.
         */
        String stages = Type.getInternalName(RoxyComputeStages.class);
        var allocate = new Handle(Opcodes.H_INVOKESTATIC, create.owner, create.name, create.desc);
        var bind = new Handle(Opcodes.H_INVOKESTATIC, attach.owner, attach.name, attach.desc);
        var fallback = new Handle(Opcodes.H_INVOKESTATIC, link.owner, link.name, link.desc);
        method.instructions.insertBefore(create, new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.insertBefore(create, new LdcInsnNode(allocate));
        create.owner = stages;
        create.name = "createProgram";
        create.desc = "(Ljava/lang/Object;" + HANDLE + ")I";
        method.instructions.insertBefore(attach, new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.insertBefore(attach, new LdcInsnNode(bind));
        attach.owner = stages;
        attach.name = "attachShader";
        attach.desc = "(IILjava/lang/Object;" + HANDLE + ")V";
        method.instructions.insertBefore(link, new VarInsnNode(Opcodes.ALOAD, shaders.var));
        method.instructions.insertBefore(link, new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.insertBefore(link, new LdcInsnNode(allocate));
        method.instructions.insertBefore(link, new LdcInsnNode(bind));
        method.instructions.insertBefore(link, new LdcInsnNode(fallback));
        link.owner = stages;
        link.name = "finishProgram";
        link.desc = "(I[ILjava/lang/Object;" + HANDLE + HANDLE + HANDLE + ")I";
        method.instructions.insert(link, new VarInsnNode(Opcodes.ISTORE, program.var));
        method.instructions.insert(linked, new MethodInsnNode(Opcodes.INVOKESTATIC, owner, "linked", "()V", false));
        method.maxStack = Math.max(method.maxStack + 2, 6);
        return true;
    }

    private static boolean observeCompute(MethodNode method, MethodInsnNode compile, MethodInsnNode link,
        MethodInsnNode linked) {
        String gl = "org/lwjgl/opengl/GL20C";
        var detach = findCall(method, gl, "glDetachShader", "(II)V");
        var delete = findCall(method, gl, "glDeleteShader", "(I)V");
        if (detach == null || delete == null
            || method.instructions.indexOf(link) >= method.instructions.indexOf(detach)
            || method.instructions.indexOf(delete) >= method.instructions.indexOf(linked)
            || !(previousInstruction(delete) instanceof VarInsnNode slot)
            || slot.getOpcode() != Opcodes.ILOAD
            || previousInstruction(slot) != detach
            || !(previousInstruction(detach) instanceof VarInsnNode attached)
            || attached.getOpcode() != Opcodes.ILOAD
            || attached.var != slot.var) return false;
        String owner = Type.getInternalName(RoxyComputeStages.class);
        var original = new Handle(Opcodes.H_INVOKESTATIC, compile.owner, compile.name, compile.desc);
        var release = new Handle(Opcodes.H_INVOKESTATIC, delete.owner, delete.name, delete.desc);
        method.instructions.insertBefore(compile, new LdcInsnNode(original));
        method.instructions.insertBefore(compile, new LdcInsnNode(release));
        compile.owner = owner;
        compile.name = "compile";
        compile.desc = "(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/invoke/MethodHandle;Ljava/lang/invoke/MethodHandle;)I";
        method.instructions.insertBefore(delete, new LdcInsnNode(release));
        delete.owner = owner;
        delete.name = "detached";
        delete.desc = "(ILjava/lang/invoke/MethodHandle;)V";
        return true;
    }

    private static AbstractInsnNode previousInstruction(AbstractInsnNode node) {
        var previous = node.getPrevious();
        while (previous != null && previous.getOpcode() < 0) previous = previous.getPrevious();
        return previous;
    }

    private static AbstractInsnNode nextInstruction(AbstractInsnNode node) {
        var next = node.getNext();
        while (next != null && next.getOpcode() < 0) next = next.getNext();
        return next;
    }

    private static MethodInsnNode shaderCall(MethodNode method) {
        return findCall(
            method,
            "net/rasanovum/roxy/legacy/modern/ShaderReflection",
            "call",
            "(Ljava/lang/Object;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;");
    }

    private static void bindFlippedTargets(ClassNode type) {
        for (var method : type.methods) {
            if (!"lambda$images$2".equals(method.name) || !"()Ljava/lang/Object;".equals(method.desc)) continue;
            var call = shaderCall(method);
            if (call == null || !(call.getPrevious() instanceof TypeInsnNode array)
                || array.getOpcode() != Opcodes.ANEWARRAY
                || !"java/lang/Object".equals(array.desc)
                || !(array.getPrevious() instanceof InsnNode count)
                || count.getOpcode() != Opcodes.ICONST_0
                || !(count.getPrevious() instanceof LdcInsnNode name)
                || !"getFlippedAfterPrepare".equals(name.cst)) return;
            name.cst = new Handle(Opcodes.H_INVOKESTATIC, call.owner, call.name, call.desc);
            method.instructions.remove(count);
            method.instructions.remove(array);
            call.owner = BRIDGE;
            call.name = "flippedTargets";
            call.desc = "(Ljava/lang/Object;Ljava/lang/invoke/MethodHandle;)Ljava/lang/Object;";
            return;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static Object flippedTargets(Object owner, MethodHandle original) throws Throwable {
        /*
         * Buffer parity can change each frame, so the sampler must query the live pipeline.
         */
        if (owner instanceof DeferredWorldRenderingPipeline pipeline) return pipeline.getFlippedAfterPrepare();
        return original.invokeExact(owner, "getFlippedAfterPrepare", new Object[0]);
    }

    private static boolean patchTranslucent(MethodNode method) {
        var call = shaderCall(method);
        if (call == null || !(call.getNext() instanceof TypeInsnNode cast)
            || cast.getOpcode() != Opcodes.CHECKCAST
            || !"java/lang/String".equals(cast.desc)
            || cast.getNext()
                .getOpcode() != Opcodes.ARETURN)
            return false;
        method.instructions.insert(
            cast,
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                BRIDGE,
                "endReflection",
                "(Ljava/lang/String;)Ljava/lang/String;",
                false));
        return true;
    }

    /**
     * Complementary's End reflections import a composite helper without its fullscreen texCoord input.
     */
    public static String endReflection(String source) {
        if (source == null || !source.contains("float entityLinearDepth = texture(colortex13, texCoord).r;")
            || source.indexOf("texCoord") != source.lastIndexOf("texCoord")
            || !source.contains("vec4 GetVolumetricLight(")
            || !source.contains("vec3 enderStars = GetEnderStars(nViewPosR, RVdotU);")
            || !source.contains("void voxy_emitFragment(VoxyFragmentParameters parameters) {")
            || !source
                .contains("vec3 screenPos = vec3(gl_FragCoord.xy / vec2(viewWidth, viewHeight), gl_FragCoord.z);"))
            return source;
        // Use the entry point's own screen UV, before jitter. The pack and its other programs stay untouched.
        ImmersivePortals.LOG.debug("Resolved missing screen coordinates in the Voxy End reflection shader");
        return source.replace("texCoord", "gl_FragCoord.xy / vec2(viewWidth, viewHeight)");
    }

    private static void paceIngestion(ClassNode type) {
        for (var method : type.methods) {
            if (!"ingestCapacity".equals(method.name) || !"()I".equals(method.desc)) continue;
            var capacity = findCall(
                method,
                Opcodes.INVOKEINTERFACE,
                "java/util/concurrent/BlockingQueue",
                "remainingCapacity",
                "()I");
            if (capacity != null && nextInstruction(capacity).getOpcode() == Opcodes.IRETURN)
                method.instructions.insert(
                    capacity,
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        Type.getInternalName(RoxyWorldPreparation.class),
                        "ingestCapacity",
                        "(I)I",
                        false));
            return;
        }
    }

    private static void recycleStorage(ClassNode type) {
        for (var method : type.methods) {
            if (!"close".equals(method.name) || !"()V".equals(method.desc)) continue;
            var shutdown = findCall(method, Opcodes.INVOKEVIRTUAL, RENDERER.replace('.', '/'), "shutdown", "()V");
            if (shutdown == null) return;
            for (var instruction : method.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC
                    || !"me/cortex/voxy/client/core/RenderResourceReuse".equals(call.owner)
                    || !"clearResources".equals(call.name)
                    || !"()V".equals(call.desc)) continue;
                // Only the normal completion path. Leave the exceptional finally block untouched.
                MethodInsnNode close = null;
                for (var next = call.getNext(); next != null; next = next.getNext()) {
                    if (next instanceof MethodInsnNode invoke) {
                        close = invoke;
                        break;
                    }
                }
                if (close == null || close.getOpcode() != Opcodes.INVOKEVIRTUAL
                    || !WORLD.equals(close.owner)
                    || !"close".equals(close.name)
                    || !"()V".equals(close.desc)) return;
                var nativeShutdown = new Handle(Opcodes.H_INVOKEVIRTUAL, shutdown.owner, shutdown.name, shutdown.desc);
                method.instructions.insertBefore(shutdown, new LdcInsnNode(nativeShutdown));
                method.instructions.set(
                    shutdown,
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        Type.getInternalName(RoxyResourceHandoff.class),
                        "shutdown",
                        "(Ljava/lang/Object;Ljava/lang/invoke/MethodHandle;)V",
                        false));
                method.maxStack = Math.max(method.maxStack, 2);
                method.instructions.set(
                    close,
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        Type.getInternalName(RoxyWorldPreparation.class),
                        "retire",
                        "(Ljava/lang/AutoCloseable;)V",
                        false));
                var original = new Handle(Opcodes.H_INVOKESTATIC, call.owner, call.name, call.desc);
                method.instructions.insertBefore(call, new LdcInsnNode(original));
                method.instructions.set(
                    call,
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        Type.getInternalName(RoxyResourceHandoff.class),
                        "release",
                        "(Ljava/lang/invoke/MethodHandle;)V",
                        false));
                return;
            }
        }
    }

    private static boolean prepareWorld(MethodNode method) {
        if (System.getProperty("roxy.developmentBridgeJar") != null) return false;
        return RuntimeTypes.SUPPORTED && redirectWorld(method);
    }

    private static class RuntimeTypes {

        private static final boolean SUPPORTED = matches(WORLD, ROXY_051_WORLD_CRC)
            && matches(WORLD_MAPPER, ROXY_051_MAPPER_CRC);
    }

    private static boolean matches(String name, long crc) {
        try (var stream = RoxyTerrainHooks.class.getResourceAsStream("/" + name + ".class")) {
            if (stream == null) return false;
            var checksum = new CRC32();
            checksum.update(stream.readAllBytes());
            return checksum.getValue() == crc;
        } catch (IOException unavailable) {
            return false;
        }
    }

    /**
     * Keep Roxy's platform and GL initialization on its own thread. Only the CPU constructor can move.
     */
    private static boolean redirectWorld(MethodNode method) {
        for (var instruction : method.instructions.toArray()) {
            if (!(instruction instanceof TypeInsnNode allocation) || instruction.getOpcode() != Opcodes.NEW
                || !WORLD.equals(allocation.desc)) continue;
            var duplicate = allocation.getNext();
            if (duplicate.getOpcode() != Opcodes.DUP || !(duplicate.getNext() instanceof VarInsnNode path)
                || path.getOpcode() != Opcodes.ALOAD
                || path.var != 2
                || !(path.getNext() instanceof MethodInsnNode call)
                || call.getOpcode() != Opcodes.INVOKESPECIAL
                || !WORLD.equals(call.owner)
                || !"<init>".equals(call.name)
                || !"(Ljava/nio/file/Path;)V".equals(call.desc)) return false;
            var factory = new Handle(Opcodes.H_NEWINVOKESPECIAL, WORLD, call.name, call.desc);
            method.instructions.set(allocation, new LdcInsnNode(factory));
            method.instructions.remove(duplicate);
            method.instructions.insert(call, new TypeInsnNode(Opcodes.CHECKCAST, WORLD));
            method.instructions.set(
                call,
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    Type.getInternalName(RoxyWorldPreparation.class),
                    "open",
                    "(Ljava/lang/invoke/MethodHandle;Ljava/nio/file/Path;)Ljava/lang/Object;",
                    false));
            return true;
        }
        return false;
    }

    private static boolean reuseModelIds(ClassNode type, MethodNode method) {
        for (var instruction : method.instructions.toArray()) {
            if (!(instruction instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.PUTFIELD
                || !type.name.equals(field.owner)
                || !"idMappings".equals(field.name)
                || !"[I".equals(field.desc)) continue;
            if (!(field.getPrevious() instanceof IntInsnNode allocation) || allocation.getOpcode() != Opcodes.NEWARRAY
                || allocation.operand != Opcodes.T_INT) return false;
            if (!(nextInstruction(field) instanceof VarInsnNode self) || self.getOpcode() != Opcodes.ALOAD
                || self.var != 0
                || !(nextInstruction(self) instanceof FieldInsnNode read)
                || read.getOpcode() != Opcodes.GETFIELD
                || !read.owner.equals(field.owner)
                || !read.name.equals(field.name)
                || !(nextInstruction(read) instanceof InsnNode missing)
                || missing.getOpcode() != Opcodes.ICONST_M1
                || !(nextInstruction(missing) instanceof MethodInsnNode fill)
                || fill.getOpcode() != Opcodes.INVOKESTATIC
                || !"java/util/Arrays".equals(fill.owner)
                || !"fill".equals(fill.name)
                || !"([II)V".equals(fill.desc)) return false;
            method.instructions.remove(self);
            method.instructions.remove(read);
            method.instructions.remove(missing);
            method.instructions.remove(fill);
            method.instructions.insertBefore(allocation, new LdcInsnNode(Type.getObjectType(type.name)));
            method.instructions.set(
                allocation,
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    Type.getInternalName(RoxyResourceHandoff.class),
                    "acquireModelIds",
                    "(ILjava/lang/Class;)[I",
                    false));
            method.maxStack = Math.max(method.maxStack, 3);
            return true;
        }
        return false;
    }

    private static boolean initializeBuffer(ClassNode type, MethodNode method) {
        for (var instruction : method.instructions.toArray()) {
            if (!(instruction instanceof MethodInsnNode call) || !"zero".equals(call.name)
                || !type.name.equals(call.owner)
                || !(call.getPrevious() instanceof VarInsnNode self)
                || self.getOpcode() != Opcodes.ALOAD
                || self.var != 0) continue;
            var guard = self.getPrevious();
            while (guard != null && guard.getOpcode() < 0) guard = guard.getPrevious();
            if (!(guard instanceof JumpInsnNode skip) || skip.getOpcode() != Opcodes.IFEQ) return false;
            // Inside Voxy's existing non-sparse, zero-initialized branch. Leave later zero() and fill() calls alone.
            var clear = new InsnList();
            clear.add(new VarInsnNode(Opcodes.ALOAD, 0));
            clear.add(new FieldInsnNode(Opcodes.GETFIELD, type.name, "id", "I"));
            clear.add(new VarInsnNode(Opcodes.LLOAD, 1));
            clear.add(new VarInsnNode(Opcodes.ILOAD, 3));
            clear.add(new VarInsnNode(Opcodes.LLOAD, 5));
            clear.add(
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    Type.getInternalName(RoxyBufferClear.class),
                    "initialize",
                    "(IJIJ)Z",
                    false));
            clear.add(new JumpInsnNode(Opcodes.IFNE, skip.label));
            method.instructions.insertBefore(self, clear);
            method.maxStack = Math.max(method.maxStack, 6);
            return true;
        }
        return false;
    }

    private static boolean reuseShader(ClassNode type, MethodNode method) {
        var result = method.instructions.getLast();
        while (result != null && result.getOpcode() < 0) result = result.getPrevious();
        if (result == null || result.getOpcode() != Opcodes.ARETURN || (method.access & Opcodes.ACC_STATIC) == 0)
            return false;
        Type owner = Type.getObjectType(type.name);
        var lookup = new InsnList();
        lookup.add(new LdcInsnNode(owner));
        lookup.add(new VarInsnNode(Opcodes.ALOAD, 0));
        lookup.add(
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                BRIDGE,
                "shader",
                "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/String;",
                false));
        lookup.add(new InsnNode(Opcodes.DUP));
        var miss = new LabelNode();
        lookup.add(new JumpInsnNode(Opcodes.IFNULL, miss));
        lookup.add(new InsnNode(Opcodes.ARETURN));
        lookup.add(miss);
        lookup.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[] { "java/lang/String" }));
        lookup.add(new InsnNode(Opcodes.POP));
        method.instructions.insert(lookup);
        var save = new InsnList();
        save.add(new LdcInsnNode(owner));
        save.add(new VarInsnNode(Opcodes.ALOAD, 0));
        save.add(
            new MethodInsnNode(
                Opcodes.INVOKESTATIC,
                BRIDGE,
                "rememberShader",
                "(Ljava/lang/String;Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/String;",
                false));
        method.instructions.insertBefore(result, save);
        method.maxStack = Math.max(method.maxStack, 3);
        return true;
    }

    // Voxy expands imports from its own JAR here. Pack patches, uniforms and GL compilation follow later.
    public static synchronized String shader(Class<?> owner, String id) {
        if (!PortalConfig.prepareDimensions || !PortalHandoff.changingDimension()) return null;
        var sources = SOURCES.get(owner);
        return sources == null ? null : sources.get(id);
    }

    public static synchronized String rememberShader(String source, Class<?> owner, String id) {
        if (PortalConfig.prepareDimensions && id.startsWith("voxy:") && source.length() <= 65536) {
            var sources = SOURCES.computeIfAbsent(owner, key -> new HashMap<>());
            if (sources.size() < 64 || sources.containsKey(id)) sources.put(id, source);
        }
        return source;
    }

    public static synchronized void invalidateShaders() {
        SOURCES.clear();
        RoxyShaderWarmup.stop(true);
        RoxyModelCache.clear();
        RoxyBufferClear.release();
    }

    private static boolean reuseAtlas(MethodNode method) {
        var read = findCall(method, "org/lwjgl/opengl/GL45C", "glGetTextureImage", "(IIII[I)V");
        if (read == null) return false;
        IntInsnNode allocation = null;
        MethodInsnNode sampler = null;
        for (var instruction : method.instructions.toArray()) {
            if (instruction instanceof IntInsnNode array && array.getOpcode() == Opcodes.NEWARRAY
                && array.operand == Opcodes.T_INT
                && array.getNext() instanceof VarInsnNode store
                && store.getOpcode() == Opcodes.ASTORE
                && store.var == 4) {
                if (allocation != null) return false;
                allocation = array;
            }
            if (instruction instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKEVIRTUAL
                && RASTERIZER.equals(call.owner)
                && "setSamplerTexture".equals(call.name)
                && "([III)V".equals(call.desc)) {
                if (sampler != null) return false;
                sampler = call;
            }
        }
        if (allocation == null || sampler == null) return false;
        var product = allocation.getPrevious();
        if (product.getOpcode() != Opcodes.IMUL || !(product.getPrevious() instanceof VarInsnNode height)
            || height.getOpcode() != Opcodes.ILOAD
            || height.var != 3
            || !(height.getPrevious() instanceof VarInsnNode width)
            || width.getOpcode() != Opcodes.ILOAD
            || width.var != 2) return false;
        // Check after Roxy validates the dimensions. A miss runs its original allocation, read and pack restoration.
        var acquire = new InsnList();
        var remember = new InsnList();
        remember.add(new VarInsnNode(Opcodes.ALOAD, 4));
        for (int i = 1; i <= 3; i++) {
            acquire.add(new VarInsnNode(Opcodes.ILOAD, i));
            remember.add(new VarInsnNode(Opcodes.ILOAD, i));
        }
        var miss = new LabelNode();
        acquire.add(new MethodInsnNode(Opcodes.INVOKESTATIC, ATLAS, "acquire", "(III)[I", false));
        acquire.add(new InsnNode(Opcodes.DUP));
        acquire.add(new JumpInsnNode(Opcodes.IFNULL, miss));
        acquire.add(new VarInsnNode(Opcodes.ALOAD, 0));
        acquire.add(new InsnNode(Opcodes.SWAP));
        acquire.add(new VarInsnNode(Opcodes.ILOAD, 2));
        acquire.add(new VarInsnNode(Opcodes.ILOAD, 3));
        acquire.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, sampler.owner, sampler.name, sampler.desc, false));
        acquire.add(new InsnNode(Opcodes.RETURN));
        acquire.add(miss);
        acquire.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[] { "[I" }));
        acquire.add(new InsnNode(Opcodes.POP));
        remember.add(new MethodInsnNode(Opcodes.INVOKESTATIC, ATLAS, "remember", "([IIII)V", false));
        method.instructions.insertBefore(width, acquire);
        method.instructions.insert(sampler, remember);
        return true;
    }

    private static MethodInsnNode findCall(MethodNode method, String owner, String name, String descriptor) {
        return findCall(method, Opcodes.INVOKESTATIC, owner, name, descriptor);
    }

    private static MethodInsnNode findCall(MethodNode method, int opcode, String owner, String name,
        String descriptor) {
        MethodInsnNode result = null;
        for (var instruction : method.instructions.toArray()) {
            if (instruction instanceof MethodInsnNode call && call.getOpcode() == opcode
                && owner.equals(call.owner)
                && name.equals(call.name)
                && descriptor.equals(call.desc)) {
                if (result != null) return null;
                result = call;
            }
        }
        return result;
    }

    private static boolean wakeOnShutdown(ClassNode type, MethodNode method) {
        if (type.fields.stream()
            .noneMatch(
                field -> "running".equals(field.name) && "Z".equals(field.desc)
                    && (field.access & (Opcodes.ACC_STATIC | Opcodes.ACC_VOLATILE)) == Opcodes.ACC_VOLATILE))
            return false;
        var running = new Handle(Opcodes.H_GETFIELD, type.name, "running", "Z");
        int count = 0;
        for (var op : method.instructions.toArray()) {
            if (!(op instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC
                || !"java/lang/Thread".equals(call.owner)
                || !"sleep".equals(call.name)
                || !"(J)V".equals(call.desc)
                || !(call.getPrevious() instanceof LdcInsnNode delay)
                || !Long.valueOf(10)
                    .equals(delay.cst))
                continue;
            var arguments = new InsnList();
            arguments.add(new VarInsnNode(Opcodes.ALOAD, 0));
            arguments.add(new LdcInsnNode(running));
            method.instructions.insertBefore(call, arguments);
            method.instructions.set(
                call,
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    BRIDGE,
                    "awaitBatch",
                    "(JLjava/lang/Object;Ljava/lang/invoke/MethodHandle;)V",
                    false));
            count++;
        }
        method.maxStack = Math.max(method.maxStack, 4);
        return count == 2;
    }

    /**
     * Preserve batching until the native stop signal wakes the worker for shutdown.
     */
    public static void awaitBatch(long millis, Object worker, MethodHandle running) throws Throwable {
        if (!PortalConfig.fastTerrainShutdown) {
            Thread.sleep(millis);
            return;
        }
        if (Thread.interrupted()) throw new InterruptedException();
        long remaining = TimeUnit.MILLISECONDS.toNanos(millis);
        long deadline = System.nanoTime() + remaining;
        while (remaining > 0 && (boolean) running.invoke(worker)) {
            LockSupport.parkNanos(remaining);
            if (Thread.interrupted()) throw new InterruptedException();
            remaining = deadline - System.nanoTime();
        }
    }

    public static long shutdownPollMillis(long original) {
        return PortalConfig.fastTerrainShutdown
            && (RoxyWorldPreparation.background() || PortalHandoff.changingDimension()) ? 2L : original;
    }

    public static void collect() {
        if (PortalConfig.deferTerrainGc && PortalHandoff.changingDimension()) {
            ImmersivePortals.LOG.debug("Skipping Voxy's explicit GC during a portal dimension change");
            return;
        }
        System.gc();
    }
}
