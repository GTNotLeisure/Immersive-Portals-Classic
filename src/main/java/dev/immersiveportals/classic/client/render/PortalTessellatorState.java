package dev.immersiveportals.classic.client.render;

import net.minecraft.client.renderer.Tessellator;

import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;

import dev.immersiveportals.classic.mixins.early.AccessorPortalTessellator;

public class PortalTessellatorState implements AutoCloseable {

    private final Tessellator tessellator;
    private final AccessorPortalTessellator state;
    private final int depth = TessellatorManager.getDirectCaptureDepth();
    private final boolean drawing;
    private final double x;
    private final double y;
    private final double z;

    public PortalTessellatorState(Tessellator tessellator) {
        this.tessellator = tessellator;
        state = (AccessorPortalTessellator) tessellator;
        drawing = state.ipclassic$drawing();
        x = state.ipclassic$offsetX();
        y = state.ipclassic$offsetY();
        z = state.ipclassic$offsetZ();
    }

    /** Start an independent batch only if the caller left the tessellator idle. */
    public boolean prepare() {
        if (drawing) return false;
        if (x != 0 || y != 0 || z != 0) tessellator.setTranslation(0, 0, 0);
        return true;
    }

    public boolean drawing() {
        return state.ipclassic$drawing();
    }

    public static void unwind(int depth) {
        while (TessellatorManager.getDirectCaptureDepth() > depth) TessellatorManager.stopCapturingDirect();
    }

    /** Can also be used between independent renderers that share the same baseline. */
    public void restore() {
        try {
            unwind(depth);
        } finally {
            if (!drawing && state.ipclassic$drawing()) TessellatorManager.discardTessellator(tessellator);
            if (state.ipclassic$offsetX() != x || state.ipclassic$offsetY() != y || state.ipclassic$offsetZ() != z)
                tessellator.setTranslation(x, y, z);
        }
    }

    @Override
    public void close() {
        restore();
    }
}
