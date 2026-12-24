package dev.immersiveportals.classic.coremod.rfb;

import java.util.jar.Manifest;
import java.util.zip.CRC32;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import com.gtnewhorizons.retrofuturabootstrap.api.ClassNodeHandle;
import com.gtnewhorizons.retrofuturabootstrap.api.ExtensibleClassLoader;
import com.gtnewhorizons.retrofuturabootstrap.api.RfbClassTransformer;
import com.gtnewhorizons.retrofuturabootstrap.api.RfbPlugin;

public class PortalRfbPlugin implements RfbPlugin, RfbClassTransformer {

    private static final String LOADER = "net.rasanovum.roxy.legacy.loader.ExternalVoxyLoader";
    private static final String PLATFORM = "net/rasanovum/roxy/legacy/loader/VoxyPlatformPatch";
    private static final String BRIDGE = "dev/immersiveportals/classic/compat/roxy/RoxyTerrainHooks";
    private static final long ROXY_051_LOADER_CRC = 0xA23D2F4FL;

    @Override
    public RfbClassTransformer[] makeTransformers() {
        return new RfbClassTransformer[] { this, new PortalFluidCallbacks() };
    }

    @Override
    public String id() {
        return "roxy-terrain";
    }

    @Override
    public boolean shouldTransformClass(ExtensibleClassLoader loader, Context context, Manifest manifest, String name,
        ClassNodeHandle handle) {
        if (!LOADER.equals(name) || context != Context.LCL_NO_TRANSFORMS || !handle.isPresent()) return false;
        byte[] source = handle.getOriginalBytes();
        if (source == null) return false;
        var checksum = new CRC32();
        checksum.update(source, 0, source.length);
        return checksum.getValue() == ROXY_051_LOADER_CRC;
    }

    @Override
    public boolean transformClassIfNeeded(ExtensibleClassLoader loader, Context context, Manifest manifest, String name,
        ClassNodeHandle handle) {
        var type = handle.getNode();
        if (type == null || !LOADER.replace('.', '/')
            .equals(type.name)) return false;
        for (var method : type.methods) {
            if (!"loadClass".equals(method.name) || !"(Ljava/lang/String;Z)Ljava/lang/Class;".equals(method.desc))
                continue;
            MethodInsnNode platform = null;
            for (var instruction : method.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC) continue;
                if (BRIDGE.equals(call.owner)) return false;
                if (PLATFORM.equals(call.owner) && "apply".equals(call.name) && "([B)[B".equals(call.desc)) {
                    if (platform != null) return false;
                    platform = call;
                }
            }
            if (platform == null) return false;
            // Keep Roxy's remapping and all subsequent patches intact. Inspect the original bytes first.
            var hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, BRIDGE, "transform", "([BLjava/lang/String;)[B", false));
            method.instructions.insertBefore(platform, hook);
            handle.computeMaxs();
            return true;
        }
        return false;
    }
}
