package dev.immersiveportals.classic.coremod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Set;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public class PortalAreaTransformer {

    private static final String QUERY = "dev/immersiveportals/classic/portal/PortalAreaQuery";
    private static final String CONTEXT = "L" + QUERY + ";";
    private static final String OBJECT = "Ljava/lang/Object;";
    private static final String LIST = "Ljava/util/List;";
    private static final String WORLD = "Lnet/minecraft/world/World;";
    private static final String SERVER_WORLD = "Lnet/minecraft/world/WorldServer;";
    private static final String ENTITY = "Lnet/minecraft/entity/Entity;";
    private static final String STACK = "Lnet/minecraft/item/ItemStack;";
    private static final String DAMAGE = "Lnet/minecraft/util/DamageSource;";
    private static final String MERGE = "(Lnet/minecraft/entity/item/EntityItem;)Z";
    private static final String BOX = "Lnet/minecraft/util/AxisAlignedBB;";
    private static final String SELECTOR = "Lnet/minecraft/command/IEntitySelector;";
    private static final String TYPED = "(Ljava/lang/Class;" + BOX;
    private static final String EXCLUDED = "(" + ENTITY + BOX;
    private static final String LOOKUP = "(" + BOX + ")" + LIST;
    private static final String ARGUMENTS = "(" + LIST + WORLD + OBJECT + BOX + SELECTOR + OBJECT + OBJECT + "Z";

    private PortalAreaTransformer() {}

    public static void register(Set<String> descriptors) {
        descriptors.add(TYPED + ")" + LIST);
        descriptors.add(TYPED + SELECTOR + ")" + LIST);
        descriptors.add(EXCLUDED + ")" + LIST);
        descriptors.add(EXCLUDED + SELECTOR + ")" + LIST);
        descriptors.add(LOOKUP);
    }

    private static boolean search(MethodInsnNode call) {
        if (call.getOpcode() != Opcodes.INVOKEVIRTUAL
            || !call.owner.equals("net/minecraft/world/World") && !call.owner.equals("net/minecraft/world/WorldServer"))
            return false;
        return switch (call.name) {
            case "getEntitiesWithinAABB", "func_72872_a" -> call.desc.equals(TYPED + ")" + LIST);
            case "selectEntitiesWithinAABB", "func_82733_a" -> call.desc.equals(TYPED + SELECTOR + ")" + LIST);
            case "getEntitiesWithinAABBExcludingEntity", "func_72839_b", "func_94576_a" -> call.desc
                .equals(EXCLUDED + ")" + LIST) || call.desc.equals(EXCLUDED + SELECTOR + ")" + LIST);
            default -> false;
        };
    }

    /*
     * Leave collision, pickup and movement callbacks with their dedicated integrations.
     */
    private static boolean moves(AbstractInsnNode op) {
        if (op instanceof FieldInsnNode field && op.getOpcode() == Opcodes.PUTFIELD) return switch (field.name) {
            case "worldObj", "field_70170_p", "dimension", "field_71093_bK", "boundingBox", "field_70121_D", "posX", "posY", "posZ", "field_70165_t", "field_70163_u", "field_70161_v", "motionX", "motionY", "motionZ", "field_70159_w", "field_70181_x", "field_70179_y" -> true;
            default -> false;
        };
        if (!(op instanceof MethodInsnNode call)) return false;
        return call.owner.equals(QUERY) || switch (call.name) {
            case "moveEntity", "func_70091_d", "setPosition", "func_70107_b", "setPositionAndRotation", "func_70080_a", "setLocationAndAngles", "func_70012_b", "setVelocity", "func_70016_h", "mountEntity", "func_70078_a", "applyEntityCollision", "func_70108_f", "onCollideWithPlayer", "func_70100_b_", "setPositionAndUpdate", "func_70634_a" -> true;
            default -> false;
        };
    }

    public static boolean apply(MethodNode method) {
        return apply(null, method);
    }

    protected static boolean apply(ClassNode owner, MethodNode method) {
        if (method.name.startsWith("<") || method.maxStack > 65519 || method.maxLocals > 65527) return false;
        boolean found = false;
        for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
            if (op instanceof MethodInsnNode call && (search(call) || call.desc.equals(LOOKUP))) {
                found = true;
                break;
            }
        }
        if (!found) return false;
        var anchor = Anchor.read(method);
        var ops = method.instructions.toArray();
        int query = method.maxLocals;
        int searches = 0;
        boolean delegated = false;
        boolean eligible = anchor.caller() >= 0 || anchor.argument() >= 0 || anchor.world() >= 0;
        for (var op : ops) {
            if (moves(op) || op.getOpcode() == Opcodes.JSR || op.getOpcode() == Opcodes.RET) return false;
            if (op instanceof FrameNode frame && (frame.type != Opcodes.F_NEW || slots(frame) > query)) return false;
            if (op instanceof MethodInsnNode call && search(call)) {
                searches++;
                if (call.desc.startsWith(EXCLUDED)) eligible = true;
            } else if (op instanceof MethodInsnNode call && call.desc.equals(LOOKUP)) delegated = true;
        }
        if (!eligible && !delegated || query + searches + 7 > 65535) return false;
        var physical = new HashSet<MethodInsnNode>();
        var reads = projectedReads(owner, ops, query, physical);
        var code = method.instructions;
        boolean changed = false;
        for (var call : physical) {
            if (call.desc.equals(LOOKUP)) {
                code.insert(call, invoke("physical", "(" + LIST + ")" + LIST));
                changed = true;
            } else searches--;
        }
        if (!eligible || searches == 0) return changed;
        /*
         * Independent lists can be consumed out of order. Keep only the projections needed by later reads.
         */
        var contexts = new IdentityHashMap<MethodInsnNode, Integer>();
        var initialize = new InsnList();
        for (var op : ops) {
            var source = reads.get(op);
            if (source == null || !search(source) || contexts.containsKey(source)) continue;
            int slot = query + contexts.size();
            contexts.put(source, slot);
            initialize.add(new InsnNode(Opcodes.ACONST_NULL));
            initialize.add(new VarInsnNode(Opcodes.ASTORE, slot));
        }
        if (!contexts.isEmpty()) code.insert(initialize);
        int scratch = query + contexts.size() - 1;
        for (var op : ops) {
            if (op instanceof FrameNode frame && !contexts.isEmpty()) extend(frame, query, contexts.size());
            else if (op instanceof MethodInsnNode call && search(call)) {
                if (!physical.contains(call)) capture(code, call, anchor, contexts.get(call), scratch);
            } else {
                var slot = contexts.get(reads.get(op));
                if (slot == null) continue;
                if (op instanceof FieldInsnNode field) field(code, field, slot);
                else if (op instanceof MethodInsnNode call) distance(code, call, slot, scratch);
            }
        }
        method.maxLocals += contexts.size() + 7;
        method.maxStack += 16;
        return true;
    }

    private enum Origin {
        LIST,
        ITERATOR,
        ENTITY,
        STACK
    }

    private record Value(MethodInsnNode query, Origin origin) {}

    private static MethodInsnNode source(IdentityHashMap<AbstractInsnNode, Value> values, AbstractInsnNode op,
        int arguments, Origin expected) {
        var value = values.get(input(op, arguments));
        return value != null && value.origin() == expected ? value.query() : null;
    }

    /*
     * A merge can consume either item. World removals and transfers also require a physical local entity.
     */
    private static void keepLocal(Set<MethodInsnNode> queries, MethodInsnNode query) {
        if (query != null) queries.add(query);
    }

    /*
     * Count values above the affected entity on the operand stack, including wide arguments only once.
     */
    private static int physicalArgument(MethodInsnNode call) {
        return switch (call.name) {
            case "removeEntity", "func_72900_e", "removePlayerEntityDangerously", "func_72973_f" -> call.desc
                .equals("(" + ENTITY + ")V") ? 0 : -1;
            case "travelToDimension", "func_71027_c" -> call.getOpcode() != Opcodes.INVOKESTATIC
                && call.desc.equals("(I)V") ? 1 : -1;
            case "moveEntityToDimensionAtCoords" -> call.desc.equals("(" + ENTITY + "IDDD)Z") ? 4 : -1;
            default -> -1;
        };
    }

    /*
     * A collision handler can pass the actual hit to a private teleport routine. Follow each argument separately
     * so a helper that moves a different entity does not prevent a centered lookup from seeing through the gate.
     */
    private static void protectHelper(ClassNode owner, MethodInsnNode call,
        IdentityHashMap<AbstractInsnNode, Value> values, Set<MethodInsnNode> physical) {
        if (call.name.startsWith("<") || call.desc.startsWith("()")) return;
        var args = Type.getArgumentTypes(call.desc);
        int slot = call.getOpcode() == Opcodes.INVOKESTATIC ? 0 : 1;
        for (int i = 0; i < args.length; i++) {
            int parameter = slot;
            slot += args[i].getSize();
            if (args[i].getSort() != Type.OBJECT) continue;
            var query = source(values, call, args.length - 1 - i, Origin.ENTITY);
            if (query == null || physical.contains(query)) continue;
            for (var helper : owner.methods) {
                if (!helper.name.equals(call.name) || !helper.desc.equals(call.desc)) continue;
                if (call.getOpcode() != Opcodes.INVOKESPECIAL && (owner.access & Opcodes.ACC_FINAL) == 0
                    && (helper.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL)) == 0) return;
                if (movesArgument(helper, parameter)) physical.add(query);
                break;
            }
        }
    }

    private static boolean movesArgument(MethodNode helper, int slot) {
        var aliases = new BitSet();
        aliases.set(slot);
        for (var op = helper.instructions.getFirst(); op != null; op = op.getNext()) {
            int opcode = op.getOpcode();
            if (op instanceof VarInsnNode local && opcode >= Opcodes.ISTORE && opcode <= Opcodes.ASTORE) {
                aliases.set(local.var, opcode == Opcodes.ASTORE && alias(input(op, 0), aliases));
                if (opcode == Opcodes.LSTORE || opcode == Opcodes.DSTORE) aliases.clear(local.var + 1);
            } else if (op instanceof FieldInsnNode && moves(op) && alias(input(op, 1), aliases)) return true;
            else if (op instanceof MethodInsnNode call) {
                int argument = physicalArgument(call);
                if (argument >= 0 && alias(input(call, argument), aliases)) return true;
                if (opcode != Opcodes.INVOKESTATIC && moves(call)
                    && alias(input(call, Type.getArgumentTypes(call.desc).length), aliases)) return true;
            }
        }
        return false;
    }

    private static boolean alias(AbstractInsnNode op, BitSet aliases) {
        while (op != null && op.getOpcode() == Opcodes.CHECKCAST) op = input(op, 0);
        return op instanceof VarInsnNode local && op.getOpcode() == Opcodes.ALOAD && aliases.get(local.var);
    }

    private static AbstractInsnNode next(AbstractInsnNode op) {
        do {
            if (op == null) return null;
            op = op.getNext();
        } while (op != null && op.getOpcode() < 0);
        return op;
    }

    private static boolean loads(AbstractInsnNode op, int slot) {
        return op instanceof VarInsnNode local && local.getOpcode() == Opcodes.ALOAD && local.var == slot;
    }

    /*
     * Crowding counts the excluded body's physical neighbors of the same type. A centered box or a type
     * comparison alone is insufficient. The counter must enter the suffocation damage on that same body.
     */
    private static boolean crowding(MethodInsnNode query, MethodInsnNode type) {
        if (!query.desc.equals(EXCLUDED + ")" + LIST) || !(input(query, 1) instanceof VarInsnNode body)
            || body.getOpcode() != Opcodes.ALOAD) return false;
        var bounds = input(query, 0);
        if (bounds instanceof MethodInsnNode expand && expand.desc.equals("(DDD)" + BOX)
            && (expand.name.equals("expand") || expand.name.equals("func_72314_b"))) bounds = input(expand, 3);
        if (!(bounds instanceof FieldInsnNode field) || field.getOpcode() != Opcodes.GETFIELD
            || !field.desc.equals(BOX)
            || !field.name.equals("boundingBox") && !field.name.equals("field_70121_D")
            || !loads(input(field, 0), body.var)) return false;
        if (!(next(type) instanceof VarInsnNode expected) || expected.getOpcode() != Opcodes.ALOAD
            || !bodyType(query, expected, body.var)) return false;
        var branch = next(expected);
        if (branch == null || branch.getOpcode() != Opcodes.IF_ACMPNE
            || !(next(branch) instanceof IincInsnNode count)
            || count.incr != 1) return false;
        for (var op = count.getNext(); op != null; op = op.getNext()) {
            if (op instanceof VarInsnNode local && (local.var == count.var || local.var == body.var)
                && local.getOpcode() >= Opcodes.ISTORE
                && local.getOpcode() <= Opcodes.ASTORE) return false;
            if (!(op instanceof MethodInsnNode hit) || !hit.desc.equals("(" + DAMAGE + "F)Z")
                || !hit.name.equals("attackEntityFrom") && !hit.name.equals("func_70097_a")
                || !loads(input(hit, 2), body.var)) continue;
            if (!(input(hit, 1) instanceof FieldInsnNode cause) || cause.getOpcode() != Opcodes.GETSTATIC
                || !cause.owner.equals("net/minecraft/util/DamageSource")
                || !cause.name.equals("inWall") && !cause.name.equals("field_76368_d")) continue;
            for (var arg = cause.getNext(); arg != hit; arg = arg.getNext()) {
                if (arg instanceof VarInsnNode value && value.getOpcode() == Opcodes.ILOAD && value.var == count.var)
                    return true;
            }
        }
        return false;
    }

    private static boolean bodyType(MethodInsnNode query, VarInsnNode expected, int body) {
        for (var op = expected.getPrevious(); op != null && op != query; op = op.getPrevious()) {
            if (op instanceof VarInsnNode local && local.var == expected.var && local.getOpcode() == Opcodes.ASTORE) {
                return input(op, 0) instanceof MethodInsnNode type && type.name.equals("getClass")
                    && type.desc.equals("()Ljava/lang/Class;")
                    && loads(input(type, 0), body);
            }
        }
        return false;
    }

    /*
     * Only project values read from this list. Independent lookups must stay physical.
     */
    private static IdentityHashMap<AbstractInsnNode, MethodInsnNode> projectedReads(ClassNode owner,
        AbstractInsnNode[] ops, int size, Set<MethodInsnNode> physical) {
        var locals = new Value[size];
        var assigned = new boolean[size];
        var values = new IdentityHashMap<AbstractInsnNode, Value>();
        var reads = new IdentityHashMap<AbstractInsnNode, MethodInsnNode>();
        boolean tracking = false;
        for (var op : ops) {
            if (op instanceof MethodInsnNode call && (search(call) || call.desc.equals(LOOKUP))) {
                if (tracking) Arrays.fill(assigned, false);
                tracking = true;
                values.put(call, new Value(call, Origin.LIST));
                continue;
            }
            if (!tracking) continue;
            int opcode = op.getOpcode();
            if (op instanceof MethodInsnNode call) {
                int argument = physicalArgument(call);
                if (argument >= 0) keepLocal(physical, source(values, op, argument, Origin.ENTITY));
                else if (owner != null && call.owner.equals(owner.name)) protectHelper(owner, call, values, physical);
            }
            if (op instanceof VarInsnNode local) {
                if (opcode == Opcodes.ALOAD && locals[local.var] != null) values.put(op, locals[local.var]);
                else if (opcode >= Opcodes.ISTORE && opcode <= Opcodes.ASTORE) {
                    var producer = opcode == Opcodes.ASTORE ? input(op, 0) : null;
                    var incoming = values.get(producer);
                    locals[local.var] = assigned[local.var] && !Objects.equals(locals[local.var], incoming) ? null
                        : incoming;
                    assigned[local.var] |= producer == null || producer.getOpcode() != Opcodes.ACONST_NULL;
                    if (opcode == Opcodes.LSTORE || opcode == Opcodes.DSTORE) {
                        locals[local.var + 1] = null;
                        assigned[local.var + 1] = true;
                    }
                }
            } else if (opcode == Opcodes.CHECKCAST) {
                var previous = values.get(input(op, 0));
                if (previous != null) values.put(op, previous);
            } else if (op instanceof FieldInsnNode field && opcode == Opcodes.PUTFIELD
                && field.owner.equals("net/minecraft/item/ItemStack")
                && field.desc.equals("I")
                && (field.name.equals("stackSize") || field.name.equals("field_77994_a"))) {
                    keepLocal(physical, source(values, op, 1, Origin.STACK));
                } else if (opcode == Opcodes.GETFIELD) {
                    var from = source(values, op, 0, Origin.ENTITY);
                    if (from != null) reads.put(op, from);
                } else if (op instanceof MethodInsnNode call
                    && (opcode == Opcodes.INVOKEINTERFACE || opcode == Opcodes.INVOKEVIRTUAL)) {
                        switch (call.name + call.desc) {
                            case "iterator()Ljava/util/Iterator;" -> {
                                var list = source(values, op, 0, Origin.LIST);
                                if (list != null) values.put(op, new Value(list, Origin.ITERATOR));
                            }
                            case "next()Ljava/lang/Object;" -> {
                                var iterator = source(values, op, 0, Origin.ITERATOR);
                                if (iterator != null) values.put(op, new Value(iterator, Origin.ENTITY));
                            }
                            case "get(I)Ljava/lang/Object;" -> {
                                var list = source(values, op, 1, Origin.LIST);
                                if (list != null) values.put(op, new Value(list, Origin.ENTITY));
                            }
                            case "getEntityItem()" + STACK, "func_92059_d()" + STACK -> {
                                var entity = source(values, op, 0, Origin.ENTITY);
                                if (entity != null) values.put(op, new Value(entity, Origin.STACK));
                            }
                            case "getClass()Ljava/lang/Class;" -> {
                                var entity = source(values, op, 0, Origin.ENTITY);
                                if (entity != null && crowding(entity, call)) physical.add(entity);
                            }
                            case "combineItems" + MERGE, "func_70289_a" + MERGE -> {
                                keepLocal(physical, source(values, op, 0, Origin.ENTITY));
                                keepLocal(physical, source(values, op, 1, Origin.ENTITY));
                            }
                            default -> {
                                if (opcode != Opcodes.INVOKEVIRTUAL) continue;
                                if (call.desc.equals("(DDD)D")) {
                                    var from = source(values, op, 3, Origin.ENTITY);
                                    if (from != null) reads.put(op, from);
                                } else if (call.desc.startsWith("(" + ENTITY + ")")) {
                                    var from = source(values, op, 1, Origin.ENTITY);
                                    var to = source(values, op, 0, Origin.ENTITY);
                                    if (from == null && to != null) reads.put(op, to);
                                    else if (from != null && (to == null || from == to)) reads.put(op, from);
                                }
                            }
                        }
                    }
        }
        if (!physical.isEmpty()) reads.values()
            .removeIf(physical::contains);
        return reads;
    }

    /*
     * Trace arguments inside one basic block without loading the frame classes.
     */
    private static AbstractInsnNode input(AbstractInsnNode operation, int arguments) {
        for (var op = operation.getPrevious(); op != null; op = op.getPrevious()) {
            int opcode = op.getOpcode();
            if (op instanceof FrameNode) return null;
            if (opcode < 0 || opcode == Opcodes.IINC) continue;
            if (arguments == 0) return op;
            if (opcode >= Opcodes.ACONST_NULL && opcode <= Opcodes.ALOAD || opcode == Opcodes.GETSTATIC
                || opcode == Opcodes.DUP && arguments == 1) arguments--;
            else if (opcode >= Opcodes.IADD && opcode <= Opcodes.DREM) arguments++;
            else if (op instanceof MethodInsnNode call && !call.desc.endsWith(")V"))
                arguments += Type.getArgumentTypes(call.desc).length - (opcode == Opcodes.INVOKESTATIC ? 1 : 0);
            else if (opcode != Opcodes.GETFIELD && opcode != Opcodes.CHECKCAST
                && (opcode < Opcodes.INEG || opcode > Opcodes.DNEG)
                && (opcode < Opcodes.I2L || opcode > Opcodes.I2S)) return null;
        }
        return null;
    }

    /*
     * Expanded frames use one entry per wide value. Only the query local crosses branches.
     */
    private static int slots(FrameNode frame) {
        int size = 0;
        if (frame.local != null) {
            for (var local : frame.local) size += Opcodes.LONG.equals(local) || Opcodes.DOUBLE.equals(local) ? 2 : 1;
        }
        return size;
    }

    private static void extend(FrameNode frame, int query, int contexts) {
        int size = slots(frame);
        frame.local = frame.local == null ? new ArrayList<>() : new ArrayList<>(frame.local);
        while (size++ < query) frame.local.add(Opcodes.TOP);
        for (int i = 0; i < contexts; i++) frame.local.add(QUERY);
    }

    private record Anchor(int caller, int argument, int world, int center, Type coordinate, boolean item) {

        private static Anchor read(MethodNode method) {
            int caller = (method.access & Opcodes.ACC_STATIC) == 0 ? 0 : -1;
            int slot = caller + 1;
            int argument = -1, world = -1, center = -1;
            Type coordinate = null;
            var args = Type.getArgumentTypes(method.desc);
            for (int i = 0; i < args.length; i++) {
                var descriptor = args[i].getDescriptor();
                if (descriptor.startsWith("Lnet/minecraft/entity/")
                    || descriptor.startsWith("Lnet/minecraft/tileentity/")
                    || descriptor.equals("Lnet/minecraft/util/ChunkCoordinates;")
                    || descriptor.equals("Lnet/minecraft/world/ChunkPosition;")
                    || descriptor.equals("Lnet/minecraft/util/Vec3;")
                    || descriptor.equals("Lgregtech/api/interfaces/tileentity/IGregTechTileEntity;")
                    || descriptor.equals("Lgregtech/api/interfaces/metatileentity/IMetaTileEntity;"))
                    argument = argument == -1 ? slot : -2;
                if (descriptor.equals(WORLD) || descriptor.equals(SERVER_WORLD)) world = world == -1 ? slot : -2;
                var first = args[i];
                if (i + 2 < args.length && (i == 0 || args[i - 1] != first)
                    && (first == Type.INT_TYPE || first == Type.FLOAT_TYPE || first == Type.DOUBLE_TYPE)
                    && first == args[i + 1]
                    && first == args[i + 2]) {
                    center = center == -1 ? slot : -2;
                    coordinate = first;
                }
                slot += args[i].getSize();
            }
            if (center < 0) world = -1;
            for (var op = method.instructions.getFirst(); op != null; op = op.getNext()) {
                if (op instanceof FrameNode frame) {
                    if (caller >= 0 && !referenceAt(frame, caller)) caller = -1;
                    if (argument >= 0 && !referenceAt(frame, argument)) argument = -1;
                    if (world >= 0 && (!referenceAt(frame, world) || !coordinatesAt(frame, center, coordinate)))
                        world = -1;
                    continue;
                }
                int first;
                if (op instanceof VarInsnNode value && op.getOpcode() >= Opcodes.ISTORE
                    && op.getOpcode() <= Opcodes.ASTORE) first = value.var;
                else if (op instanceof IincInsnNode increment) first = increment.var;
                else continue;
                int last = first + (op.getOpcode() == Opcodes.DSTORE || op.getOpcode() == Opcodes.LSTORE ? 1 : 0);
                if (first <= caller && last >= caller) caller = -1;
                if (first <= argument && last >= argument) argument = -1;
                if (world >= 0
                    && (first <= world && last >= world || last >= center && first < center + 3 * coordinate.getSize()))
                    world = -1;
            }
            return new Anchor(
                caller,
                argument,
                world,
                center,
                coordinate,
                method.desc.contains("Lnet/minecraft/item/ItemStack;"));
        }

        private static Object local(FrameNode frame, int slot) {
            if (frame.local == null) return null;
            for (var value : frame.local) {
                if (slot == 0) return value;
                slot -= Opcodes.LONG.equals(value) || Opcodes.DOUBLE.equals(value) ? 2 : 1;
                if (slot < 0) break;
            }
            return null;
        }

        private static boolean referenceAt(FrameNode frame, int slot) {
            var value = local(frame, slot);
            return value instanceof String || Opcodes.NULL.equals(value);
        }

        private static boolean coordinatesAt(FrameNode frame, int first, Type type) {
            Integer expected = type == Type.INT_TYPE ? Opcodes.INTEGER
                : type == Type.FLOAT_TYPE ? Opcodes.FLOAT : Opcodes.DOUBLE;
            for (int i = 0; i < 3; i++) if (!expected.equals(local(frame, first + i * type.getSize()))) return false;
            return true;
        }

        private void append(InsnList hook) {
            reference(hook, caller);
            reference(hook, argument);
            hook.add(new InsnNode(item ? Opcodes.ICONST_1 : Opcodes.ICONST_0));
            if (world >= 0) {
                reference(hook, world);
                for (int i = 0; i < 3; i++) {
                    hook.add(new VarInsnNode(coordinate.getOpcode(Opcodes.ILOAD), center + i * coordinate.getSize()));
                    if (coordinate == Type.INT_TYPE) hook.add(new InsnNode(Opcodes.I2D));
                    if (coordinate == Type.FLOAT_TYPE) hook.add(new InsnNode(Opcodes.F2D));
                }
            }
            hook.add(invoke("scan", ARGUMENTS + (world < 0 ? "" : OBJECT + "DDD") + ")" + CONTEXT));
        }
    }

    private static MethodInsnNode invoke(String name, String descriptor) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, QUERY, name, descriptor, false);
    }

    private static void reference(InsnList code, int slot) {
        if (slot < 0) code.add(new InsnNode(Opcodes.ACONST_NULL));
        else code.add(new VarInsnNode(Opcodes.ALOAD, slot));
    }

    /*
     * Preserve the original invocation for other transformers. A native result is copied only when new hits exist.
     */
    private static void capture(InsnList code, MethodInsnNode call, Anchor anchor, Integer context, int scratch) {
        int count = call.desc.endsWith(SELECTOR + ")" + LIST) ? 4 : 3;
        var before = new InsnList();
        if (context != null) {
            before.add(new InsnNode(Opcodes.ACONST_NULL));
            before.add(new VarInsnNode(Opcodes.ASTORE, context));
        }
        for (int i = count; i > 0; i--) before.add(new VarInsnNode(Opcodes.ASTORE, scratch + i));
        for (int i = 1; i <= count; i++) reference(before, scratch + i);
        code.insertBefore(call, before);
        var hook = new InsnList();
        hook.add(new InsnNode(Opcodes.DUP));
        for (int i = 1; i <= count; i++) reference(hook, scratch + i);
        if (count < 4) hook.add(new InsnNode(Opcodes.ACONST_NULL));
        anchor.append(hook);
        if (context != null) {
            hook.add(new InsnNode(Opcodes.DUP));
            hook.add(new VarInsnNode(Opcodes.ASTORE, context));
        }
        hook.add(invoke("results", "(" + LIST + CONTEXT + ")" + LIST));
        code.insert(call, hook);
    }

    private static void field(InsnList code, FieldInsnNode field, int query) {
        int axis = switch (field.name + field.desc) {
            case "dimensionI", "field_71093_bKI" -> -1;
            case "posXD", "field_70165_tD" -> 0;
            case "posYD", "field_70163_uD" -> 1;
            case "posZD", "field_70161_vD" -> 2;
            default -> -2;
        };
        if (axis == -2 || !comparison(field, axis < 0)) return;
        code.insertBefore(field, new InsnNode(Opcodes.DUP));
        var hook = new InsnList();
        reference(hook, query);
        if (axis < 0) hook.add(invoke("dimension", "(" + OBJECT + "I" + CONTEXT + ")I"));
        else {
            hook.add(new InsnNode(Opcodes.ICONST_0 + axis));
            hook.add(invoke("coordinate", "(" + OBJECT + "D" + CONTEXT + "I)D"));
        }
        code.insert(field, hook);
    }

    private static boolean comparison(FieldInsnNode field, boolean dimension) {
        int remaining = 16;
        for (var op = field.getNext(); op != null && remaining > 0; op = op.getNext()) {
            int opcode = op.getOpcode();
            if (opcode < 0) continue;
            remaining--;
            if (opcode >= Opcodes.IF_ICMPEQ && opcode <= Opcodes.IF_ICMPLE || opcode == Opcodes.IFEQ
                || opcode == Opcodes.IFNE) return dimension;
            if (opcode == Opcodes.DSUB || opcode == Opcodes.DCMPG || opcode == Opcodes.DCMPL) return !dimension;
            if (opcode != Opcodes.GETFIELD && opcode != Opcodes.GETSTATIC
                && opcode != Opcodes.CHECKCAST
                && opcode != Opcodes.I2D
                && opcode != Opcodes.F2D
                && opcode != Opcodes.DADD
                && (opcode < Opcodes.ICONST_M1 || opcode > Opcodes.ALOAD)) return false;
        }
        return false;
    }

    private static void distance(InsnList code, MethodInsnNode call, int query, int scratch) {
        switch (call.name + call.desc) {
            case "getDistance(DDD)D", "func_70011_f(DDD)D" -> coordinates(code, call, query, scratch, false);
            case "getDistanceSq(DDD)D", "func_70092_e(DDD)D" -> coordinates(code, call, query, scratch, true);
            case "getDistanceToEntity(" + ENTITY + ")F", "func_70032_d(" + ENTITY
                + ")F" -> pair(code, call, query, "distanceTo", "F");
            case "getDistanceSqToEntity(" + ENTITY + ")D", "func_70068_e(" + ENTITY
                + ")D" -> pair(code, call, query, "distanceSquared", "D");
        }
    }

    private static void pair(InsnList code, MethodInsnNode call, int query, String name, String result) {
        code.insertBefore(call, new InsnNode(Opcodes.DUP2));
        var hook = new InsnList();
        reference(hook, query);
        hook.add(invoke(name, "(" + OBJECT + OBJECT + result + CONTEXT + ")" + result));
        code.insert(call, hook);
    }

    private static void arguments(InsnList code, int query) {
        reference(code, query + 1);
        for (int i = 2; i <= 6; i += 2) code.add(new VarInsnNode(Opcodes.DLOAD, query + i));
    }

    private static void coordinates(InsnList code, MethodInsnNode call, int query, int scratch, boolean squared) {
        var before = new InsnList();
        for (int i = 6; i >= 2; i -= 2) before.add(new VarInsnNode(Opcodes.DSTORE, scratch + i));
        before.add(new VarInsnNode(Opcodes.ASTORE, scratch + 1));
        arguments(before, scratch);
        code.insertBefore(call, before);
        var hook = new InsnList();
        arguments(hook, scratch);
        reference(hook, query);
        hook.add(new InsnNode(squared ? Opcodes.ICONST_1 : Opcodes.ICONST_0));
        hook.add(invoke("distance", "(D" + OBJECT + "DDD" + CONTEXT + "Z)D"));
        code.insert(call, hook);
    }
}
