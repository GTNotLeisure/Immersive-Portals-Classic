package dev.immersiveportals.classic.coremod.rfb;

import java.util.jar.Manifest;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import com.gtnewhorizons.retrofuturabootstrap.api.ClassNodeHandle;
import com.gtnewhorizons.retrofuturabootstrap.api.ExtensibleClassLoader;
import com.gtnewhorizons.retrofuturabootstrap.api.RfbClassTransformer;

public class PortalFluidCallbacks implements RfbClassTransformer {

    private static final String LIQUID = "net.minecraft.block.BlockDynamicLiquid";
    private static final String OWNER = LIQUID.replace('.', '/');
    private static final String WORLD = "Lnet/minecraft/world/World;";
    private static final String CALLBACK = "org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable";
    private static final String FLUIDS = "dev/immersiveportals/classic/server/PortalFluids";

    @Override
    public String id() {
        return "fluid-callbacks";
    }

    @Override
    public boolean shouldTransformClass(ExtensibleClassLoader loader, Context context, Manifest manifest, String name,
        ClassNodeHandle handle) {
        return LIQUID.equals(name) && context == Context.LCL_WITH_TRANSFORMS && handle.isPresent();
    }

    @Override
    public boolean transformClassIfNeeded(ExtensibleClassLoader loader, Context context, Manifest manifest, String name,
        ClassNodeHandle handle) {
        var type = handle.getNode();
        if (type == null || !OWNER.equals(type.name)) return false;
        boolean changed = false;
        for (var method : type.methods) {
            if ((method.access & Opcodes.ACC_STATIC) != 0) continue;
            if ("func_149807_p".equals(method.name) && ("(" + WORLD + "III)Z").equals(method.desc))
                changed |= guard(method, "ipclassic$blocked", 4, "Z");
            if ("func_149812_c".equals(method.name) && ("(" + WORLD + "IIIII)I").equals(method.desc))
                changed |= guard(method, "ipclassic$dropCost", 6, "I");
        }
        return changed;
    }

    /*
     * Only bypass our own complete cancellable injection. Any different sequence keeps the original callbacks.
     */
    private static boolean guard(MethodNode method, String id, int arguments, String result) {
        var code = method.instructions.toArray();
        String signature = method.desc.substring(0, method.desc.length() - 2) + "L" + CALLBACK + ";)V";
        for (int start = 0; start + arguments + 16 <= code.length; start++) {
            int i = start;
            if (!(code[i++] instanceof TypeInsnNode type) || type.getOpcode() != Opcodes.NEW
                || !CALLBACK.equals(type.desc)
                || code[i++].getOpcode() != Opcodes.DUP
                || !(code[i++] instanceof LdcInsnNode marker)
                || !id.equals(marker.cst)
                || code[i++].getOpcode() != Opcodes.ICONST_1
                || !callback(code[i++], "<init>", "(Ljava/lang/String;Z)V")
                || !(code[i++] instanceof VarInsnNode slot)
                || slot.getOpcode() != Opcodes.ASTORE
                || slot.var <= arguments) continue;
            for (int local = 0; local <= arguments; local++) if (!load(code[i++], local, local < 2)) return false;
            if (!load(code[i++], slot.var, true) || !(code[i++] instanceof MethodInsnNode call)
                || !call.name.endsWith("$" + id)
                || !OWNER.equals(call.owner)
                || !signature.equals(call.desc)
                || !load(code[i++], slot.var, true)
                || !callback(code[i++], "isCancelled", "()Z")
                || !(code[i++] instanceof JumpInsnNode resume)
                || resume.getOpcode() != Opcodes.IFEQ
                || !load(code[i++], slot.var, true)
                || !callback(code[i++], "getReturnValue" + result, "()" + result)
                || code[i++].getOpcode() != Opcodes.IRETURN
                || code[i] != resume.label) return false;
            if (start > 0 && code[start - 1] instanceof JumpInsnNode previous && previous.label == resume.label)
                return false;
            /*
             * Match the existing non-cancelled stack frame without recomputing frames for other mods.
             */
            var before = new InsnList();
            before.add(new InsnNode(Opcodes.ACONST_NULL));
            before.add(new VarInsnNode(Opcodes.ASTORE, slot.var));
            before.add(new VarInsnNode(Opcodes.ALOAD, 1));
            before.add(
                new MethodInsnNode(
                    Opcodes.INVOKESTATIC,
                    FLUIDS,
                    "source",
                    "(" + WORLD + ")L" + FLUIDS + "$Source;",
                    false));
            before.add(new JumpInsnNode(Opcodes.IFNULL, resume.label));
            method.instructions.insertBefore(type, before);
            return true;
        }
        return false;
    }

    private static boolean load(AbstractInsnNode node, int local, boolean reference) {
        return node instanceof VarInsnNode load && load.var == local
            && load.getOpcode() == (reference ? Opcodes.ALOAD : Opcodes.ILOAD);
    }

    private static boolean callback(AbstractInsnNode node, String name, String descriptor) {
        return node instanceof MethodInsnNode call && CALLBACK.equals(call.owner)
            && name.equals(call.name)
            && descriptor.equals(call.desc);
    }
}
