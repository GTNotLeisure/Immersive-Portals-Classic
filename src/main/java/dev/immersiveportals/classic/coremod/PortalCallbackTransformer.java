package dev.immersiveportals.classic.coremod;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.launchwrapper.IClassTransformer;

import org.apache.logging.log4j.LogManager;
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
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import com.gtnewhorizon.gtnhlib.asm.ClassConstantPoolParser;

public class PortalCallbackTransformer implements IClassTransformer {

    private static final String WORLD = "Lnet/minecraft/world/World;";
    private static final String SERVER_WORLD = "Lnet/minecraft/world/WorldServer;";
    private static final String MULTI_WORLD = "Lnet/minecraft/world/WorldServerMulti;";
    private static final String CLIENT_WORLD = "Lnet/minecraft/client/multiplayer/WorldClient;";
    private static final String BLOCK_ACCESS = "Lnet/minecraft/world/IBlockAccess;";
    private static final String ENTITY = "Lnet/minecraft/entity/Entity;";
    private static final String PLAYER = "Lnet/minecraft/entity/player/EntityPlayer;";
    private static final String SERVER_PLAYER = "Lnet/minecraft/entity/player/EntityPlayerMP;";
    private static final String CLIENT_PLAYER = "Lnet/minecraft/client/entity/EntityClientPlayerMP;";
    private static final String PLAYER_INVENTORY = "Lnet/minecraft/entity/player/InventoryPlayer;";
    private static final String LIVING = "Lnet/minecraft/entity/EntityLivingBase;";
    private static final String STACK = "Lnet/minecraft/item/ItemStack;";
    private static final String VECTOR = "Lnet/minecraft/util/Vec3;";
    private static final String COORDINATES = "Lnet/minecraft/util/ChunkCoordinates;";
    private static final String HIT = "Lnet/minecraft/util/MovingObjectPosition;";
    private static final String RETRACE = "(" + WORLD + PLAYER + "III)" + HIT;
    private static final String PLACEMENT = "(" + PLAYER + HIT;
    private static final String SERVER_RETRACE = "(" + WORLD + SERVER_PLAYER + "III)" + HIT;
    private static final String COLLISION = "(" + WORLD + "III" + VECTOR + VECTOR + ")" + HIT;
    private static final String VECTOR_PAIR = "(" + VECTOR + VECTOR;
    private static final String CONTEXT = "Ldev/immersiveportals/classic/api/PortalContext;";
    private static final String READS = "dev/immersiveportals/classic/portal/PortalReads";
    private static final String MENU_CONTEXT = "(Ljava/lang/Object;Ljava/lang/Object;)" + CONTEXT;
    private static final String SLOT = "Lnet/minecraft/inventory/Slot;";
    private static final String CRAFTER = "Lnet/minecraft/inventory/ICrafting;";
    private static final Map<String, Callback> CALLBACKS = new HashMap<>();
    private static final Set<String> DELEGATES = Set.of(
        "onActivated",
        "onMachineActivated",
        "onBlockActivated",
        "onBlockClicked",
        "onItemUseFirst",
        "onItemUse",
        "onItemRightClick",
        "onLeftClickEntity",
        "itemInteractionForEntity",
        "hitEntity",
        "onRightClick",
        "onRightclick",
        "onLeftClick",
        "onLeftclick",
        "onUseWrench",
        "onWrenchClick",
        "onWrenchUsed",
        "wrenchUsed",
        "onToolClick",
        "onScrewdriverRightClick",
        "onUsedByWand",
        "onWandRightClick",
        "afterBlockPlaced",
        "getWailaInfo",
        "getMiningSpeed");
    private static final Set<String> TRACES = Set
        .of("getPlayerLookingTarget", "getMovingObjectPositionFromPlayer", "func_77621_a", "reTrace", "rayTrace");
    private static final ClassConstantPoolParser FILTER;

    static {
        register(5, 1, 2, "(" + WORLD + "III" + PLAYER + "IFFF)Z", "onBlockActivated", "func_149727_a");
        register(5, 1, 2, "(" + WORLD + "III" + PLAYER + ")V", "onBlockClicked", "func_149699_a");
        register(5, 1, 2, "(" + WORLD + "III" + PLAYER + ")Z", "doesSneakBypassUse");
        register(5, 1, 2, "(" + WORLD + "III" + LIVING + STACK + ")V", "onBlockPlacedBy", "func_149689_a");
        register(6, 1, 2, "(" + WORLD + "IIII" + PLAYER + ")V", "onBlockHarvested", "func_149681_a");
        register(6, 1, 2, "(" + WORLD + "IIII" + PLAYER + STACK + ")Z", "func_150936_a");
        register(2, 1, 3, "(" + WORLD + PLAYER + "IIII)V", "harvestBlock", "func_149636_a");
        register(2, 1, 3, "(" + WORLD + PLAYER + "IIII)Z", "canSilkHarvest");
        register(2, 1, 3, "(" + WORLD + PLAYER + "IIIZ)Z", "removedByPlayer");
        register(2, 1, 3, "(" + WORLD + PLAYER + "III)Z", "removedByPlayer");
        register(1, 2, 3, "(" + PLAYER + WORLD + "III)F", "getPlayerRelativeBlockHardness", "func_149737_a");
        register(2, 3, 4, "(" + STACK + PLAYER + WORLD + "IIIIFFF)Z", "onItemUse", "func_77648_a", "onItemUseFirst");
        register(2, 3, 4, "(" + STACK + PLAYER + WORLD + "IIIIFFFI)Z", "placeBlockAt");
        register(3, 2, 0, "(" + STACK + WORLD + PLAYER + ")" + STACK, "onItemRightClick", "func_77659_a");
        register(
            7,
            2,
            4,
            "(" + STACK + WORLD + "Lnet/minecraft/block/Block;III" + LIVING + ")Z",
            "onBlockDestroyed",
            "func_150894_a");
        register(
            2,
            3,
            4,
            "(I" + PLAYER + WORLD + "III)Ljava/lang/Object;",
            "getServerGuiElement",
            "getClientGuiElement");
        register(
            6,
            2,
            3,
            "(Lnet/minecraft/util/MovingObjectPosition;" + WORLD + "III" + PLAYER + ")" + STACK,
            "getPickBlock");
        subject(
            1,
            0,
            "(" + PLAYER + ")Z",
            "interactFirst",
            "func_130002_c",
            "interact",
            "func_70085_c",
            "isUseableByPlayer",
            "func_70300_a",
            "canInteractWith",
            "func_75145_c");
        subject(2, 3, "(" + STACK + PLAYER + LIVING + ")Z", "itemInteractionForEntity", "func_111207_a");
        subject(2, 3, "(" + STACK + PLAYER + ENTITY + ")Z", "onLeftClickEntity");
        subject(3, 2, "(" + STACK + LIVING + LIVING + ")Z", "hitEntity", "func_77644_a");
        subject(1, 0, "(" + PLAYER + "I)Z", "canHarvestBlock");
        subject(1, 0, "(" + LIVING + STACK + ")V", "onBlockPlacedBy");
        subject(
            1,
            0,
            "(" + PLAYER + "Lnet/minecraftforge/common/util/ForgeDirection;" + STACK + "FFF)V",
            "onBlockPlacedBy");
        menu(4, "(III" + PLAYER + ")" + STACK, "slotClick", "func_75144_a");
        menu(4, "(IIZ" + PLAYER + ")V", "retrySlotClick", "func_75133_b");
        menu(1, "(" + PLAYER + "I)" + STACK, "transferStackInSlot", "func_82846_b");
        menu(1, "(" + PLAYER + "I)Z", "enchantItem", "func_75140_a");
        menu(1, "(" + PLAYER + ")Z", "isPlayerNotUsingContainer", "func_75129_b");
        menu(1, "(" + PLAYER + "Z)V", "setPlayerIsPresent", "func_75128_a");
        menu(1, "(" + CRAFTER + ")V", "addCraftingToCrafters", "func_75132_a");
        menu(1, "(" + CRAFTER + ")V", "removeCraftingFromCrafters", "func_82847_b");
        menu(1, "(" + PLAYER + ")Z", "canTakeStack", "func_82869_a");
        menu(1, "(" + PLAYER + STACK + ")V", "onPickupFromSlot", "func_82870_a");
        menu(-1, "(" + STACK + "IIZ)Z", "mergeItemStack", "func_75135_a");
        menu(-1, "(" + STACK + SLOT + ")Z", "func_94530_a");
        menu(-1, "(" + SLOT + ")Z", "canDragIntoSlot", "func_94531_b");
        menu(-1, "()" + STACK, "getStack", "func_75211_c");
        menu(-1, "(I)" + STACK, "decrStackSize", "func_75209_a");
        menu(-1, "()Z", "getHasStack", "func_75216_d");
        menu(-1, "()I", "getSlotStackLimit", "func_75219_a");
        menu(-1, "()V", "detectAndSendChanges", "func_75142_b", "onSlotChanged", "func_75218_e");
        menu(-1, "(Lnet/minecraft/inventory/IInventory;)V", "onCraftMatrixChanged", "func_75130_a");
        menu(-1, "(" + STACK + ")V", "onCrafting", "func_75208_c");
        menu(-1, "(" + STACK + "I)V", "onCrafting", "func_75210_a");
        menu(-1, "(" + STACK + STACK + ")V", "onSlotChange", "func_75220_a");
        menu(-1, "(" + STACK + ")Z", "isItemValid", "func_75214_a");
        menu(-1, "(" + STACK + ")V", "putStack", "func_75215_d");
        menu(-1, "(I" + STACK + ")V", "putStackInSlot", "func_75141_a");
        menu(-1, "([" + STACK + ")V", "putStacksInSlots", "func_75131_a");
        menu(-1, "(II)V", "updateProgressBar", "func_75137_b");
        menu(-1, "()" + WORLD, "getWorld");
        menu(-1, "(IIF)V", "drawScreen", "func_73863_a");
        menu(-1, "(FII)V", "drawGuiContainerBackgroundLayer", "func_146976_a");
        menu(-1, "(II)V", "drawGuiContainerForegroundLayer", "func_146979_b");
        menu(-1, "(III)V", "mouseClicked", "func_73864_a");
        menu(-1, "(CI)V", "keyTyped", "func_73869_a");
        menu(-1, "()V", "initGui", "func_73866_w_", "updateScreen", "func_73876_c");
        menu(-1, "()V", "handleMouseInput", "func_146274_d", "handleKeyboardInput", "func_146282_l");
        menu(-1, "(Lnet/minecraft/client/gui/GuiButton;)V", "actionPerformed", "func_146284_a");
        var descriptors = new HashSet<String>();
        for (var callback : CALLBACKS.values()) {
            if (callback.actor() >= 0) descriptors.add(callback.descriptor());
        }
        descriptors.add(PLAYER);
        descriptors.add(SERVER_PLAYER);
        descriptors.add(CLIENT_PLAYER);
        descriptors.add(RETRACE);
        descriptors.add(SERVER_RETRACE);
        descriptors.add(PLACEMENT);
        descriptors.addAll(DELEGATES);
        PortalStructureTransformer.register(descriptors);
        PortalAreaTransformer.register(descriptors);
        PortalWeatherTransformer.register(descriptors);
        descriptors.addAll(TRACES);
        FILTER = new ClassConstantPoolParser(descriptors.toArray(new String[0]));
    }

    private static void register(int actor, int world, int x, String descriptor, String... names) {
        var binding = new Callback(actor, world, x, descriptor, x == 0 ? Kind.ITEM_WORLD : Kind.BLOCK);
        for (var name : names) CALLBACKS.put(name + descriptor, binding);
    }

    private static void subject(int actor, int target, String descriptor, String... names) {
        var binding = new Callback(actor, target, 0, descriptor, Kind.SUBJECT);
        for (var name : names) CALLBACKS.put(name + descriptor, binding);
    }

    private static void menu(int actor, String descriptor, String... names) {
        var binding = new Callback(actor, 0, 0, descriptor, Kind.MENU);
        for (var name : names) CALLBACKS.put(name + descriptor, binding);
    }

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || transformedName == null
            || transformedName.startsWith("net.minecraft.")
            || transformedName.startsWith("dev.immersiveportals.classic.")) return bytes;
        try {
            return FILTER.find(bytes, true) ? transformCallbacks(bytes) : bytes;
        } catch (RuntimeException | LinkageError failure) {
            LogManager.getLogger("ipclassic/Callbacks")
                .warn("Keeping the original callbacks for {}", transformedName, failure);
            return bytes;
        }
    }

    private static byte[] transformCallbacks(byte[] bytes) {
        var reader = new ClassReader(bytes);
        var type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        if ((type.access & Opcodes.ACC_INTERFACE) != 0
            || type.invisibleAnnotations != null && type.invisibleAnnotations.stream()
                .anyMatch(annotation -> annotation.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")))
            return bytes;
        var helpers = entityHelpers(type);
        boolean modified = false;
        for (var method : type.methods) {
            if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) continue;
            if (PortalStructureTransformer.apply(type, method)) modified = true;
            if (PortalWeatherTransformer.apply(type, method)) modified = true;
            if (method.name.equals("retraceBlock")
                && (method.desc.equals(RETRACE) || method.desc.equals(SERVER_RETRACE))) {
                if (retrace(method)) modified = true;
                continue;
            }
            if (method.desc.endsWith(")" + HIT) && TRACES.contains(method.name)) {
                if (traces(method)) modified = true;
                continue;
            }
            if (method.name.equals("<init>") && method.desc.startsWith(PLACEMENT)) {
                if (placement(method)) modified = true;
                continue;
            }
            if (method.name.equals("<init>") && method.desc.startsWith("(" + PLAYER_INVENTORY) && menuWorld(method))
                modified = true;
            var binding = (method.access & Opcodes.ACC_STATIC) == 0 ? CALLBACKS.get(method.name + method.desc) : null;
            if (binding == null && DELEGATES.contains(method.name)) binding = delegate(method);
            if (binding == null) binding = helpers.get(method);
            if (binding != null) {
                if (binding.apply(method)) modified = true;
            } else if (PortalAreaTransformer.apply(type, method)) modified = true;
        }
        if (!modified) return bytes;
        var writer = new ClassWriter(reader, 0);
        type.accept(writer);
        return writer.toByteArray();
    }

    /*
     * Some factories pass only the inventory and the address. These constructors retain the world for later crafts.
     */
    private static boolean menuWorld(MethodNode method) {
        var args = Type.getArgumentTypes(method.desc);
        boolean coordinates = method.desc.equals("(" + PLAYER_INVENTORY + "III)V");
        if (!coordinates && (args.length != 2 || args[1].getSort() != Type.OBJECT)) return false;
        int parameters = coordinates ? 5 : 3;
        for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
            if (op instanceof VarInsnNode local && local.var < parameters
                && op.getOpcode() >= Opcodes.ISTORE
                && op.getOpcode() <= Opcodes.ASTORE) return false;
        }
        boolean changed = false;
        for (var op : method.instructions.toArray()) {
            if (!(op instanceof FieldInsnNode field) || op.getOpcode() != Opcodes.GETFIELD
                || !"world".equals(Callback.accessor(field))
                || !(op.getPrevious() instanceof FieldInsnNode player)
                || player.getOpcode() != Opcodes.GETFIELD
                || !PLAYER.equals(player.desc)
                || !PLAYER_INVENTORY.equals("L" + player.owner + ";")
                || !(player.getPrevious() instanceof VarInsnNode source)
                || source.getOpcode() != Opcodes.ALOAD
                || source.var != 1
                || Callback.identityComparison(op)) continue;
            method.instructions.insertBefore(op, new InsnNode(Opcodes.DUP));
            var hook = new InsnList();
            hook.add(new InsnNode(Opcodes.SWAP));
            if (coordinates) {
                for (int i = 2; i < parameters; i++) hook.add(new VarInsnNode(Opcodes.ILOAD, i));
            } else hook.add(new VarInsnNode(Opcodes.ALOAD, 2));
            String descriptor = "(" + WORLD + PLAYER + (coordinates ? "III" : "Ljava/lang/Object;") + ")" + WORLD;
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, READS, "menuWorld", descriptor, false));
            method.instructions.insert(op, hook);
            changed = true;
        }
        if (changed) method.maxStack += parameters - 1;
        return changed;
    }

    /*
     * Only a private helper whose callers all pass the same actor and target can inherit an entity callback.
     */
    private static Map<MethodNode, Callback> entityHelpers(ClassNode type) {
        Map<MethodNode, Callback> roots = null;
        for (var method : type.methods) {
            if ((method.access & Opcodes.ACC_STATIC) != 0) continue;
            var entry = CALLBACKS.get(method.name + method.desc);
            if (entry == null || entry.kind != Kind.SUBJECT || entry.receiver <= 0 || !entry.stable(method)) continue;
            if (roots == null) roots = new IdentityHashMap<>();
            roots.put(method, entry);
        }
        if (roots == null) return Map.of();
        var candidates = new HashMap<String, Callback>();
        for (var method : type.methods) {
            var entry = roots.get(method);
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (op instanceof MethodInsnNode call && type.name.equals(call.owner)) {
                    var key = call.name + call.desc;
                    var next = entry == null ? null : entry.forward(call);
                    if (candidates.containsKey(key) && !Objects.equals(candidates.get(key), next)) next = null;
                    candidates.put(key, next);
                } else if (op instanceof InvokeDynamicInsnNode dynamic) {
                    for (var argument : dynamic.bsmArgs) excludeHandle(candidates, type.name, argument);
                } else if (op instanceof LdcInsnNode constant) excludeHandle(candidates, type.name, constant.cst);
            }
        }
        var helpers = new IdentityHashMap<MethodNode, Callback>();
        for (var method : type.methods) {
            if ((method.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC | Opcodes.ACC_BRIDGE))
                != Opcodes.ACC_PRIVATE || method.name.startsWith("<")) continue;
            var binding = candidates.get(method.name + method.desc);
            if (binding != null && binding.stable(method)) helpers.put(method, binding);
        }
        return helpers;
    }

    private static void excludeHandle(Map<String, Callback> candidates, String owner, Object value) {
        if (value instanceof Handle handle && owner.equals(handle.getOwner()))
            candidates.put(handle.getName() + handle.getDesc(), null);
    }

    /*
     * A delegated activation can carry extra tool or machine arguments before the native parameters.
     */
    private static Callback delegate(MethodNode method) {
        boolean instance = (method.access & Opcodes.ACC_STATIC) == 0;
        int slot = instance ? 1 : 0;
        int player = -1, world = -1, x = -1;
        var parameters = Type.getArgumentTypes(method.desc);
        /*
         * Item behaviors receive their owning item before the native arguments.
         */
        switch (method.name) {
            case "onItemRightClick", "onLeftClickEntity", "itemInteractionForEntity", "hitEntity" -> {
                if (parameters.length != 4 || parameters[0].getSort() != Type.OBJECT) return null;
                var descriptor = "(" + method.desc.substring(
                    1 + parameters[0].getDescriptor()
                        .length());
                var nativeCall = CALLBACKS.get(method.name + descriptor);
                if (nativeCall == null) return null;
                var kind = nativeCall.kind == Kind.ITEM_WORLD ? Kind.ITEM_WORLD : Kind.ITEM_ENTITY;
                return new Callback(nativeCall.actor + slot, nativeCall.receiver + slot, slot, method.desc, kind);
            }
        }
        for (int i = 0; i < parameters.length; i++) {
            var type = parameters[i];
            var descriptor = type.getDescriptor();
            if (PLAYER.equals(descriptor) || SERVER_PLAYER.equals(descriptor)) {
                if (player >= 0) return null;
                player = slot;
            } else if (BLOCK_ACCESS.equals(descriptor)) return null;
            else if (worldType(descriptor)) {
                if (world >= 0) return null;
                world = slot;
            } else if (world >= 0 && x < 0 && type == Type.INT_TYPE) {
                if (i + 2 >= parameters.length || parameters[i + 1] != Type.INT_TYPE
                    || parameters[i + 2] != Type.INT_TYPE) return null;
                x = slot;
            }
            slot += type.getSize();
        }
        if (player < 0) return null;
        if (world >= 0) return x < 0 ? null : new Callback(player, world, x, method.desc, Kind.BLOCK);
        if (instance && player == 1) return new Callback(player, 0, 0, method.desc, Kind.SUBJECT);
        int first = instance ? 1 : 0;
        if (player != first + 1 || parameters[0].getSort() != Type.OBJECT) return null;
        return new Callback(player, first, 0, method.desc, Kind.SUBJECT);
    }

    private static boolean retrace(MethodNode method) {
        int actor = (method.access & Opcodes.ACC_STATIC) == 0 ? 2 : 1;
        MethodInsnNode operation = null;
        for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
            if (op instanceof VarInsnNode local && local.var == actor
                && op.getOpcode() >= Opcodes.ISTORE
                && op.getOpcode() <= Opcodes.ASTORE) return false;
            if (!(op instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKEVIRTUAL
                || !call.owner.equals("net/minecraft/block/Block")
                || !call.desc.equals(COLLISION)
                || !call.name.equals("collisionRayTrace") && !call.name.equals("func_149731_a")) continue;
            if (operation != null) return false;
            operation = call;
        }
        if (operation == null) return false;
        method.instructions.insertBefore(operation, new VarInsnNode(Opcodes.ALOAD, actor));
        var descriptor = "(Lnet/minecraft/block/Block;" + WORLD + "III" + VECTOR + VECTOR + PLAYER + ")" + HIT;
        method.instructions
            .set(operation, new MethodInsnNode(Opcodes.INVOKESTATIC, READS, "retrace", descriptor, false));
        method.maxStack++;
        return true;
    }

    private static boolean worldType(String descriptor) {
        return switch (descriptor) {
            case WORLD, SERVER_WORLD, MULTI_WORLD, CLIENT_WORLD -> true;
            default -> false;
        };
    }

    private static boolean worldTrace(MethodInsnNode call) {
        if (call.getOpcode() != Opcodes.INVOKEVIRTUAL) return false;
        boolean matches = switch (call.name) {
            case "rayTraceBlocks" -> call.desc.equals(VECTOR_PAIR + ")" + HIT)
                || call.desc.equals(VECTOR_PAIR + "Z)" + HIT)
                || call.desc.equals(VECTOR_PAIR + "ZZZ)" + HIT);
            case "func_72933_a" -> call.desc.equals(VECTOR_PAIR + ")" + HIT);
            case "func_72901_a" -> call.desc.equals(VECTOR_PAIR + "Z)" + HIT);
            case "func_147447_a" -> call.desc.equals(VECTOR_PAIR + "ZZZ)" + HIT);
            default -> false;
        };
        return matches && worldType("L" + call.owner + ";");
    }

    private static void trace(MethodNode method, MethodInsnNode operation, InsnList context, boolean previous) {
        var args = operation.desc.substring(1, operation.desc.indexOf(')'));
        var descriptor = "(" + WORLD + args + CONTEXT + "Z)" + HIT;
        context.add(new InsnNode(previous ? Opcodes.ICONST_1 : Opcodes.ICONST_0));
        method.instructions.insertBefore(operation, context);
        method.instructions.set(operation, new MethodInsnNode(Opcodes.INVOKESTATIC, READS, "trace", descriptor, false));
    }

    private static boolean traces(MethodNode method) {
        int actor = -1, world = -1;
        int slot = (method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        for (var type : Type.getArgumentTypes(method.desc)) {
            var descriptor = type.getDescriptor();
            if (PLAYER.equals(descriptor) || SERVER_PLAYER.equals(descriptor) || LIVING.equals(descriptor)) {
                if (actor >= 0) return false;
                actor = slot;
            } else if (BLOCK_ACCESS.equals(descriptor)) return false;
            else if (worldType(descriptor)) {
                if (world >= 0) return false;
                world = slot;
            }
            slot += type.getSize();
        }
        if (actor < 0) return false;
        MethodInsnNode operation = null;
        boolean previous = false;
        int observations = 0;
        for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
            if (op instanceof VarInsnNode local && local.var < slot
                && op.getOpcode() >= Opcodes.ISTORE
                && op.getOpcode() <= Opcodes.ASTORE) return false;
            if (!(op instanceof MethodInsnNode call)) continue;
            if (call.getOpcode() == Opcodes.INVOKEVIRTUAL && call.desc.equals("(F)" + VECTOR)
                && (call.name.equals("getLook") || call.name.equals("func_70676_i"))) {
                var input = op.getPrevious();
                observations++;
                previous = operation == null && input != null
                    && input.getOpcode() == Opcodes.FCONST_0
                    && input.getPrevious() instanceof VarInsnNode value
                    && value.getOpcode() == Opcodes.ALOAD
                    && value.var == actor;
            }
            if (!worldTrace(call)) continue;
            if (operation != null) return false;
            operation = call;
        }
        if (operation == null) return false;
        var context = new InsnList();
        context.add(new VarInsnNode(Opcodes.ALOAD, actor));
        if (world >= 0) context.add(new VarInsnNode(Opcodes.ALOAD, world));
        var binding = "(" + ENTITY + (world < 0 ? "" : WORLD) + ")" + CONTEXT;
        context.add(new MethodInsnNode(Opcodes.INVOKESTATIC, READS, "tracing", binding, false));
        trace(method, operation, context, previous && observations == 1);
        method.maxStack += 2;
        return true;
    }

    private static boolean placement(MethodNode method) {
        for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
            if (op instanceof MethodInsnNode call && READS.equals(call.owner)) return false;
            if (op instanceof VarInsnNode local && local.var <= 2
                && op.getOpcode() >= Opcodes.ISTORE
                && op.getOpcode() <= Opcodes.ASTORE) return false;
        }
        boolean modified = false;
        for (var op : method.instructions.toArray()) {
            if (!(op instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.GETFIELD
                || !field.owner.equals("net/minecraft/entity/player/EntityPlayer")
                || !"world".equals(Callback.accessor(field))
                || Callback.identityComparison(op)) continue;
            method.instructions.insertBefore(op, new InsnNode(Opcodes.DUP));
            var hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
            hook.add(new VarInsnNode(Opcodes.ALOAD, 2));
            hook.add(
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    READS,
                    "placementWorld",
                    "(" + PLAYER + WORLD + PLAYER + HIT + ")" + WORLD,
                    false));
            method.instructions.insert(op, hook);
            modified = true;
        }
        if (modified) method.maxStack += 3;
        return modified;
    }

    private enum Kind {
        BLOCK,
        SUBJECT,
        ENTITY_HELPER,
        ITEM_WORLD,
        ITEM_ENTITY,
        MENU
    }

    private record Callback(int actor, int receiver, int address, String descriptor, Kind kind) {

        private static boolean entity(String descriptor) {
            return ENTITY.equals(descriptor) || LIVING.equals(descriptor)
                || PLAYER.equals(descriptor)
                || SERVER_PLAYER.equals(descriptor);
        }

        private boolean stable(MethodNode method) {
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (op instanceof FrameNode frame) {
                    if (frame.type != Opcodes.F_NEW || frame.local == null) return false;
                    int slot = 0, found = 0;
                    for (var value : frame.local) {
                        if ((slot == actor || slot == receiver) && value instanceof String name
                            && entity("L" + name + ";")) found++;
                        slot += Opcodes.LONG.equals(value) || Opcodes.DOUBLE.equals(value) ? 2 : 1;
                    }
                    if (found != 2) return false;
                } else if (op instanceof VarInsnNode store && op.getOpcode() >= Opcodes.ISTORE
                    && op.getOpcode() <= Opcodes.ASTORE) {
                        int end = store.var
                            + (op.getOpcode() == Opcodes.DSTORE || op.getOpcode() == Opcodes.LSTORE ? 1 : 0);
                        if (store.var <= actor && end >= actor || store.var <= receiver && end >= receiver)
                            return false;
                    }
            }
            return true;
        }

        /*
         * Follow direct parameter loads in one straight line. Wide arguments consume two local slots.
         */
        private Callback forward(MethodInsnNode call) {
            var types = Type.getArgumentTypes(call.desc);
            int position = Type.getArgumentsAndReturnSizes(call.desc) >> 2;
            if (call.getOpcode() == Opcodes.INVOKESTATIC) position--;
            int player = -1, target = -1;
            var op = call.getPrevious();
            for (int i = types.length - 1; i >= 0; i--) {
                position -= types[i].getSize();
                op = origin(op);
                if (op == null || op.getOpcode() < Opcodes.ACONST_NULL || op.getOpcode() > Opcodes.ALOAD) return null;
                if (entity(types[i].getDescriptor())) {
                    if (!(op instanceof VarInsnNode load) || op.getOpcode() != Opcodes.ALOAD) return null;
                    if (load.var == actor && player < 0) player = position;
                    else if (load.var == receiver && target < 0) target = position;
                    else return null;
                } else if (op instanceof VarInsnNode load && (load.var == actor || load.var == receiver)) return null;
                op = op.getPrevious();
            }
            if (player < 0 || target < 0) return null;
            if (position != 0
                && (!(op instanceof VarInsnNode owner) || op.getOpcode() != Opcodes.ALOAD || owner.var != 0))
                return null;
            return new Callback(player, target, 0, call.desc, Kind.ENTITY_HELPER);
        }

        private boolean apply(MethodNode method) {
            boolean item = kind == Kind.ITEM_WORLD || kind == Kind.ITEM_ENTITY;
            boolean harvest = kind == Kind.SUBJECT && method.name.equals("canHarvestBlock");
            int parameters = Type.getArgumentsAndReturnSizes(descriptor) >> 2;
            if ((method.access & Opcodes.ACC_STATIC) != 0) parameters--;
            boolean[] actors = new boolean[method.maxLocals];
            boolean access = kind == Kind.SUBJECT && receiver == 0 && switch (method.name) {
                case "isUseableByPlayer", "func_70300_a", "canInteractWith", "func_75145_c" -> true;
                default -> false;
            };
            boolean[] storedPlayers = kind == Kind.MENU || access ? new boolean[method.maxLocals] : null;
            boolean[] assigned = new boolean[method.maxLocals];
            if (actor >= 0) actors[actor] = true;
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (op instanceof MethodInsnNode call && READS.equals(call.owner)) return false;
                if (op instanceof FieldInsnNode field && op.getOpcode() == Opcodes.PUTFIELD && accessor(field) != null)
                    return false;
                if (!(op instanceof VarInsnNode local) || op.getOpcode() < Opcodes.ISTORE
                    || op.getOpcode() > Opcodes.ASTORE) continue;
                int slot = local.var;
                if (slot == actor || slot == receiver
                    || harvest && slot == 2
                    || item && (slot == address || slot == address + 1)
                    || kind == Kind.BLOCK && slot >= address && slot <= address + 2 && op.getOpcode() != Opcodes.ISTORE)
                    return false;
                if (op.getOpcode() == Opcodes.DSTORE || op.getOpcode() == Opcodes.LSTORE) {
                    if (slot < parameters) return false;
                    actors[slot + 1] = false;
                    if (storedPlayers != null) storedPlayers[slot + 1] = false;
                    assigned[slot + 1] = true;
                }
                if (slot < parameters) continue;
                var input = origin(op.getPrevious());
                boolean single = !assigned[slot] && op.getOpcode() == Opcodes.ASTORE;
                actors[slot] = single && input instanceof VarInsnNode value
                    && value.getOpcode() == Opcodes.ALOAD
                    && value.var == actor;
                if (storedPlayers != null) storedPlayers[slot] = single && playerField(input);
                assigned[slot] = true;
            }
            boolean changed = false;
            for (var op : method.instructions.toArray()) {
                if (actor >= 0 && op instanceof MethodInsnNode call && worldTrace(call)) {
                    trace(method, call, lookup(method, harvest), false);
                    changed = true;
                    continue;
                }
                String read;
                String result;
                var input = op.getPrevious();
                if (op instanceof FieldInsnNode field && op.getOpcode() == Opcodes.GETFIELD) {
                    read = accessor(field);
                    if (read == null) continue;
                    result = field.desc;
                } else if (op instanceof MethodInsnNode call) {
                    read = accessor(call);
                    if (read == null) continue;
                    if (call.desc.equals("(F)" + VECTOR)) input = input.getPrevious();
                    result = Type.getReturnType(call.desc)
                        .getDescriptor();
                } else continue;
                boolean stored = storedPlayers != null && (playerField(input) || fromActor(input, storedPlayers));
                if (!stored && !fromActor(input, actors)) continue;
                if ((result.equals(WORLD) || result.equals(SERVER_WORLD)) && identityComparison(op)) continue;
                var hook = stored ? storedPlayer(method, input, result, access) : lookup(method, harvest);
                hook.add(
                    new MethodInsnNode(
                        Opcodes.INVOKESTATIC,
                        READS,
                        read,
                        "(" + result + CONTEXT + ")" + result,
                        false));
                method.instructions.insert(op, hook);
                changed = true;
            }
            if (changed) method.maxStack += switch (kind) {
                case BLOCK -> 5;
                case ITEM_WORLD, ITEM_ENTITY -> 4;
                case SUBJECT, ENTITY_HELPER -> harvest || access ? 3 : 2;
                case MENU -> 3;
            };
            return changed;
        }

        /*
         * Keep a copy of the exact player receiver to avoid evaluating a getter twice.
         */
        private static InsnList storedPlayer(MethodNode method, AbstractInsnNode input, String result, boolean access) {
            method.instructions.insert(input, new InsnNode(Opcodes.DUP));
            var hook = new InsnList();
            if (result.equals("D")) {
                hook.add(new InsnNode(Opcodes.DUP2_X1));
                hook.add(new InsnNode(Opcodes.POP2));
            } else hook.add(new InsnNode(Opcodes.SWAP));
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, READS, access ? "access" : "menu", MENU_CONTEXT, false));
            return hook;
        }

        private InsnList lookup(MethodNode method, boolean harvest) {
            var hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, actor));
            hook.add(new VarInsnNode(Opcodes.ALOAD, receiver));
            if (kind == Kind.MENU) {
                hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, READS, "menu", MENU_CONTEXT, false));
                return hook;
            }
            String arguments;
            if (harvest) {
                hook.add(new VarInsnNode(Opcodes.ILOAD, 2));
                arguments = "Ljava/lang/Object;I";
            } else if (kind == Kind.SUBJECT || kind == Kind.ENTITY_HELPER) arguments = "Ljava/lang/Object;";
            else if (kind == Kind.ITEM_WORLD || kind == Kind.ITEM_ENTITY) {
                hook.add(new VarInsnNode(Opcodes.ALOAD, address + 1));
                hook.add(new VarInsnNode(Opcodes.ALOAD, address));
                arguments = (kind == Kind.ITEM_WORLD ? WORLD : ENTITY) + STACK + "Ljava/lang/Object;";
            } else {
                for (int i = address; i < address + 3; i++) hook.add(new VarInsnNode(Opcodes.ILOAD, i));
                arguments = WORLD + "III";
            }
            var lookup = kind == Kind.SUBJECT && method.name.equals("onBlockPlacedBy") ? "placed" : "at";
            hook.add(
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    READS,
                    lookup,
                    "(" + ENTITY + arguments + ")" + CONTEXT,
                    false));
            return hook;
        }

        private static AbstractInsnNode origin(AbstractInsnNode op) {
            return op instanceof TypeInsnNode && op.getOpcode() == Opcodes.CHECKCAST ? op.getPrevious() : op;
        }

        private static boolean fromActor(AbstractInsnNode op, boolean[] actors) {
            return origin(op) instanceof VarInsnNode var && var.getOpcode() == Opcodes.ALOAD && actors[var.var];
        }

        private static boolean playerField(AbstractInsnNode input) {
            return origin(input) instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD
                && (PLAYER.equals(field.desc) || SERVER_PLAYER.equals(field.desc) || CLIENT_PLAYER.equals(field.desc));
        }

        private static boolean identityComparison(AbstractInsnNode op) {
            var next = following(op);
            if (next != null && next.getOpcode() == Opcodes.ALOAD) {
                next = following(next);
                while (next instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETFIELD
                    && field.desc.startsWith("L") || next instanceof MethodInsnNode call && call.desc.startsWith("()L"))
                    next = following(next);
            }
            return next != null && (next.getOpcode() == Opcodes.IF_ACMPEQ || next.getOpcode() == Opcodes.IF_ACMPNE);
        }

        private static AbstractInsnNode following(AbstractInsnNode op) {
            var next = op.getNext();
            while (next != null && next.getOpcode() < 0) next = next.getNext();
            return next;
        }

        private static String accessor(MethodInsnNode call) {
            if (call.getOpcode() != Opcodes.INVOKEVIRTUAL && call.getOpcode() != Opcodes.INVOKEINTERFACE) return null;
            var before = call.getPrevious();
            if (call.desc.equals("(F)" + VECTOR) && before != null
                && (before.getOpcode() == Opcodes.FCONST_1 || before.getOpcode() == Opcodes.FCONST_0
                    || before.getOpcode() == Opcodes.FLOAD))
                return switch (call.name) {
                case "getLook", "func_70676_i" -> before.getOpcode() == Opcodes.FCONST_1 ? "look" : "interpolatedLook";
                case "getPosition", "func_70666_h" -> before.getOpcode() == Opcodes.FCONST_1 ? "eye"
                    : "interpolatedEye";
                default -> null;
                };
            return switch (call.name + call.desc) {
                case "getLookVec()" + VECTOR, "func_70040_Z()" + VECTOR -> "look";
                case "getEntityWorld()" + WORLD, "func_130014_f_()" + WORLD -> "world";
                case "getServerForPlayer()" + SERVER_WORLD, "func_71121_q()" + SERVER_WORLD -> "serverWorld";
                case "getPlayerCoordinates()" + COORDINATES, "getCommandSenderPosition()"
                    + COORDINATES, "func_82114_b()" + COORDINATES -> "coordinates";
                case "getRotationYawHead()F", "func_70079_am()F" -> "headYaw";
                default -> null;
            };
        }

        private static String accessor(FieldInsnNode field) {
            return switch (field.name + field.desc) {
                case "worldObj" + WORLD, "field_70170_p" + WORLD -> "world";
                case "dimensionI", "field_71093_bKI" -> "dimension";
                case "rotationYawF", "field_70177_zF" -> "yaw";
                case "rotationPitchF", "field_70125_AF" -> "pitch";
                case "rotationYawHeadF", "field_70759_asF" -> "headYaw";
                case "prevRotationYawF", "field_70126_BF" -> "previousYaw";
                case "prevRotationPitchF", "field_70127_CF" -> "previousPitch";
                case "posXD", "field_70165_tD" -> "x";
                case "posYD", "field_70163_uD" -> "y";
                case "posZD", "field_70161_vD" -> "z";
                case "prevPosXD", "field_70169_qD" -> "previousX";
                case "prevPosYD", "field_70167_rD" -> "previousY";
                case "prevPosZD", "field_70166_sD" -> "previousZ";
                default -> null;
            };
        }
    }
}
