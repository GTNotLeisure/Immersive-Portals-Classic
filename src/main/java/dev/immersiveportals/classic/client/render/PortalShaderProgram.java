package dev.immersiveportals.classic.client.render;

import java.util.regex.Pattern;

import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.shaderpack.ShaderPack;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.compat.Mods;

public class PortalShaderProgram {

    private static final Pattern VOXY_MARGIN = Pattern.compile(
        "\\bfloat\\s+renderDistance\\s*=\\s*vxRenderDistance\\s*\\*\\s*16(?:\\.0+)?\\s*-\\s*256(?:\\.0+)?\\s*;");
    private static final ThreadLocal<Integer> TARGET = new ThreadLocal<>();
    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");

    private PortalShaderProgram() {}

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static ProgramSet resolve(ShaderPack pack, String name, int dimension) {
        var previous = TARGET.get();
        TARGET.set(dimension);
        try {
            return pack.getProgramSet(name);
        } finally {
            if (previous == null) TARGET.remove();
            else TARGET.set(previous);
        }
    }

    /**
     * Inspect the active, preprocessed expression once, independently of pack names and inactive branches.
     */
    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static boolean subtractsViewMargin(ProgramSet programs) {
        return subtractsViewMargin(programs.getDeferred()) || subtractsViewMargin(programs.getComposite());
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean subtractsViewMargin(ProgramSource[] programs) {
        for (var program : programs) {
            if (program == null) continue;
            var fragment = program.getFragmentSource()
                .orElse("");
            if (matchesMargin(fragment)) return true;
        }
        return false;
    }

    private static boolean matchesMargin(String fragment) {
        if (!fragment.contains("vxRenderDistance")) return false;
        int offset = fragment.indexOf("renderDistance");
        if (offset < 0) return false;
        var matcher = VOXY_MARGIN.matcher(fragment)
            .useTransparentBounds(true);
        do {
            int end = offset;
            while (end > 0 && Character.isWhitespace(fragment.charAt(end - 1))) end--;
            if (end >= 5 && end < offset
                && matcher.region(end - 5, fragment.length())
                    .lookingAt())
                return true;
            offset = fragment.indexOf("renderDistance", offset + 1);
        } while (offset >= 0);
        return false;
    }

    public static int dimension(int fallback) {
        var requested = TARGET.get();
        return requested == null ? fallback : requested;
    }

    public static void reportSource(String folder) {
        if (TRACE && PortalShaderView.rendering()) ImmersivePortals.LOG
            .info("Portal shader source dimension={} folder={}", TARGET.get(), folder == null ? "<base>" : folder);
    }
}
