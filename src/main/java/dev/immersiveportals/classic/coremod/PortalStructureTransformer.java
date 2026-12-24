package dev.immersiveportals.classic.coremod;

import java.util.Set;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

public class PortalStructureTransformer {

    private static final String BASE = "gregtech/api/interfaces/tileentity/IGregTechTileEntity";
    private static final String CONTROLLER = "()L" + BASE + ";";
    private static final String WORLD = "net/minecraft/world/World";
    private static final String BLOCK = "Lnet/minecraft/block/Block;";
    private static final String LIQUID = "Lnet/minecraft/block/BlockLiquid;";
    private static final String CELL = "(L" + WORLD + ";III";
    private static final String SCAN = "dev/immersiveportals/classic/compat/GtOffsetScan";

    private PortalStructureTransformer() {}

    public static void register(Set<String> descriptors) {
        descriptors.add(CONTROLLER);
    }

    private record Conversion(MethodNode method, MethodInsnNode read, MethodInsnNode write, MethodInsnNode factory,
        boolean opening) {

        private void install() {
            route(method, read, "waterBlock", CELL + "Ljava/lang/Object;)" + BLOCK);
            route(
                method,
                write,
                factory == null ? "fillWater" : "convertPortal",
                CELL + BLOCK + "IILjava/lang/Object;)Z");
            method.maxStack++;
        }
    }

    /*
     * Reversible portal changes require both paths to call the same static block supplier.
     */
    public static boolean apply(MethodNode method) {
        return apply(null, method);
    }

    protected static boolean apply(ClassNode type, MethodNode method) {
        var conversion = identify(method);
        if (conversion == null) return false;
        var supplier = conversion.factory();
        if (supplier != null) {
            if (type == null || !type.name.equals(supplier.owner)) return false;
            Conversion inverse = null;
            for (var other : type.methods) {
                if (other == method) continue;
                var match = identify(other);
                if (match == null || match.factory() == null
                    || !type.name.equals(match.factory().owner)
                    || !supplier.name.equals(match.factory().name)) continue;
                if (inverse != null || match.opening() == conversion.opening()) return false;
                inverse = match;
            }
            if (inverse == null) return false;
            inverse.install();
        }
        conversion.install();
        return true;
    }

    private static Conversion identify(MethodNode method) {
        if ((method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0
            || !method.desc.equals("()V")
            || method.name.startsWith("<")
            || method.maxStack >= 65535) return null;
        var first = instruction(method.instructions.getFirst());
        if (slot(first, Opcodes.ALOAD) != 0 || !(next(first) instanceof MethodInsnNode base)
            || base.getOpcode() != Opcodes.INVOKEVIRTUAL
            || !base.name.equals("getBaseMetaTileEntity")
            || !base.desc.equals(CONTROLLER)) return null;
        var store = next(base);
        int tile = slot(store, Opcodes.ASTORE);
        if (tile < 1 || slot(next(store), Opcodes.ALOAD) != tile
            || !(next(next(store)) instanceof MethodInsnNode get)
            || get.getOpcode() != Opcodes.INVOKEINTERFACE
            || !get.owner.equals(BASE)
            || !get.name.equals("getWorld")
            || !get.desc.equals("()L" + WORLD + ";")) return null;
        int world = slot(next(get), Opcodes.ASTORE);
        if (world < 1) return null;
        MethodInsnNode read = null;
        MethodInsnNode write = null;
        for (var node = next(next(get)); node != null; node = node.getNext()) {
            if (slot(node, Opcodes.ASTORE) == world) return null;
            if (!(node instanceof MethodInsnNode call) || !call.owner.equals(WORLD)) continue;
            if (call.getOpcode() != Opcodes.INVOKEVIRTUAL) return null;
            if (read == null && (call.name.equals("getBlock") || call.name.equals("func_147439_a"))
                && call.desc.equals("(III)" + BLOCK)) read = call;
            else if (read != null && write == null
                && (call.name.equals("setBlock") || call.name.equals("func_147465_d"))
                && call.desc.equals("(III" + BLOCK + "II)Z")) write = call;
            else return null;
        }
        return write == null ? null : conditional(method, read, write, world);
    }

    private static Conversion conditional(MethodNode method, MethodInsnNode read, MethodInsnNode write, int world) {
        var z = previous(read);
        var y = previous(z);
        var x = previous(y);
        if (slot(previous(x), Opcodes.ALOAD) != world) return null;
        var store = next(read);
        int value = slot(store, Opcodes.ASTORE);
        if (value < 1 || value == world || slot(next(store), Opcodes.ALOAD) != value) return null;
        var first = next(next(store));
        if (!(next(first) instanceof JumpInsnNode fill) || fill.getOpcode() != Opcodes.IF_ACMPEQ
            || slot(next(fill), Opcodes.ALOAD) != value) return null;
        var second = next(next(fill));
        if (!(next(second) instanceof JumpInsnNode skip) || skip.getOpcode() != Opcodes.IF_ACMPNE) return null;
        var target = next(skip);
        if (target != next(fill.label) || slot(target, Opcodes.ALOAD) != world) return null;
        for (var original : new AbstractInsnNode[] { x, y, z }) {
            target = next(target);
            int coordinate = slot(original, Opcodes.ILOAD);
            if (coordinate < 1 || slot(target, Opcodes.ILOAD) != coordinate) return null;
        }
        var source = next(target);
        if (!opcode(next(source), Opcodes.ICONST_0) || !opcode(next(next(source)), Opcodes.ICONST_3)
            || next(next(next(source))) != write
            || !opcode(next(write), Opcodes.POP)
            || next(next(write)) != next(skip.label)) return null;
        boolean water = field(source, "water", "field_150355_j", BLOCK);
        if (field(second, "flowing_water", "field_150358_i", LIQUID)) {
            if (water && field(first, "air", "field_150350_a", BLOCK))
                return new Conversion(method, read, write, null, false);
            int local = slot(source, Opcodes.ALOAD);
            if (local < 1 || local == value || !field(first, "water", "field_150355_j", BLOCK)) return null;
            MethodInsnNode supplier = null;
            for (var op = method.instructions.getFirst(); op != read; op = op.getNext()) {
                if (slot(op, Opcodes.ASTORE) != local) continue;
                if (supplier != null) return null;
                supplier = factory(previous(op));
                if (supplier == null) return null;
            }
            return supplier == null ? null : new Conversion(method, read, write, supplier, true);
        }
        var supplier = factory(second);
        return water && field(first, "end_portal", "field_150384_bq", BLOCK) && supplier != null
            ? new Conversion(method, read, write, supplier, false)
            : null;
    }

    private static MethodInsnNode factory(AbstractInsnNode op) {
        return op instanceof MethodInsnNode call && call.getOpcode() == Opcodes.INVOKESTATIC
            && call.desc.equals("()" + BLOCK) ? call : null;
    }

    private static boolean field(AbstractInsnNode node, String name, String mapped, String descriptor) {
        return node instanceof FieldInsnNode field && node.getOpcode() == Opcodes.GETSTATIC
            && field.owner.equals("net/minecraft/init/Blocks")
            && field.desc.equals(descriptor)
            && (field.name.equals(name) || field.name.equals(mapped));
    }

    private static void route(MethodNode method, MethodInsnNode call, String name, String descriptor) {
        method.instructions.insertBefore(call, new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.set(call, new MethodInsnNode(Opcodes.INVOKESTATIC, SCAN, name, descriptor, false));
    }

    private static boolean opcode(AbstractInsnNode node, int opcode) {
        return node != null && node.getOpcode() == opcode;
    }

    private static int slot(AbstractInsnNode node, int opcode) {
        return node instanceof VarInsnNode variable && node.getOpcode() == opcode ? variable.var : -1;
    }

    private static AbstractInsnNode instruction(AbstractInsnNode node) {
        while (node != null && node.getOpcode() < 0) node = node.getNext();
        return node;
    }

    private static AbstractInsnNode next(AbstractInsnNode node) {
        return node == null ? null : instruction(node.getNext());
    }

    private static AbstractInsnNode previous(AbstractInsnNode node) {
        if (node == null) return null;
        node = node.getPrevious();
        while (node != null && node.getOpcode() < 0) node = node.getPrevious();
        return node;
    }
}
