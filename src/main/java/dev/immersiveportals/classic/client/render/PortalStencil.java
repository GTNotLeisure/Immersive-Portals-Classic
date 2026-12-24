package dev.immersiveportals.classic.client.render;

import java.nio.DoubleBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.shader.Framebuffer;
import net.minecraftforge.client.MinecraftForgeClient;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalStencil implements AutoCloseable {

    /*
     * Draw cached terrain only through gaps left by both the main view and the shader's independent depth.
     */
    public static class Landing implements AutoCloseable {

        private static final String FRAGMENT = """
            #version 130
            uniform sampler2D terrainDepth;
            void main() {
                ivec2 size = textureSize(terrainDepth, 0);
                ivec2 p = clamp(ivec2(gl_TexCoord[0].xy * vec2(size)), ivec2(0), size - 1);
                float depth = texelFetch(terrainDepth, p, 0).r;
                if (depth > 0.0 && depth < 1.0) discard;
                gl_FragColor = vec4(0.0);
            }
            """;

        private EffectProgram depth;
        private int bit = -1;
        private boolean unsupported;
        private Framebuffer main;
        private int mainTarget;
        private int mainDepth;
        private int mainBits;

        private boolean matches(Framebuffer framebuffer) {
            return main == framebuffer && framebuffer.framebufferObject == mainTarget
                && framebuffer.depthBuffer == mainDepth;
        }

        protected void warmMain(Framebuffer framebuffer) {
            if (framebuffer == null || framebuffer.framebufferObject <= 0
                || framebuffer.depthBuffer <= 0
                || matches(framebuffer)) return;
            if (GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING) == framebuffer.framebufferObject) remember(framebuffer);
        }

        private int remember(Framebuffer framebuffer) {
            mainBits = GL11.glGetInteger(GL11.GL_STENCIL_BITS);
            mainTarget = framebuffer.framebufferObject;
            mainDepth = framebuffer.depthBuffer;
            main = framebuffer;
            return mainBits;
        }

        protected void warm() {
            if (unsupported || depth != null) return;
            try {
                depth = new EffectProgram(FRAGMENT);
            } catch (RuntimeException | LinkageError failure) {
                unsupported = true;
                ImmersivePortals.LOG.warn("Using main terrain depth for distant portal arrivals", failure);
            }
        }

        protected void prepare(int texture) {
            prepare(texture, null);
        }

        /*
         * Shader targets may change attachments inside a frame. Cache only the main depth renderbuffer.
         */
        protected void prepareMain(Framebuffer framebuffer, int bound) {
            prepare(
                0,
                framebuffer != null && bound > 0
                    && framebuffer.framebufferObject == bound
                    && framebuffer.depthBuffer > 0 ? framebuffer : null);
        }

        private void prepare(int texture, Framebuffer framebuffer) {
            release();
            bit = MinecraftForgeClient.reserveStencilBit();
            if (bit < 0) return;
            int bits = framebuffer == null ? GL11.glGetInteger(GL11.GL_STENCIL_BITS)
                : matches(framebuffer) ? mainBits : remember(framebuffer);
            if (bit >= bits) {
                release();
                return;
            }
            int mask = 1 << bit;
            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            GL11.glMatrixMode(GL11.GL_PROJECTION);
            GL11.glPushMatrix();
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPushMatrix();
            try {
                PortalSurface.disableWorldPlanes();
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL11.glDisable(GL11.GL_ALPHA_TEST);
                GL11.glDisable(GL11.GL_CULL_FACE);
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                GL11.glColorMask(false, false, false, false);
                GL11.glEnable(GL11.GL_DEPTH_TEST);
                GL11.glDepthMask(false);
                GL11.glDepthRange(0, 1);
                GL11.glDepthFunc(GL11.GL_EQUAL);
                GL11.glEnable(GL11.GL_STENCIL_TEST);
                GL11.glStencilMask(mask);
                GL11.glClearStencil(0);
                GL11.glClear(GL11.GL_STENCIL_BUFFER_BIT);
                GL11.glStencilFunc(GL11.GL_ALWAYS, mask, mask);
                GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_REPLACE);
                GL11.glMatrixMode(GL11.GL_PROJECTION);
                GL11.glLoadIdentity();
                GL11.glMatrixMode(GL11.GL_MODELVIEW);
                GL11.glLoadIdentity();
                if (texture != 0) warm();
                if (texture != 0 && depth != null) masked(texture);
                else triangle();
            } finally {
                GL11.glMatrixMode(GL11.GL_MODELVIEW);
                GL11.glPopMatrix();
                GL11.glMatrixMode(GL11.GL_PROJECTION);
                GL11.glPopMatrix();
                GL11.glPopAttrib();
            }
        }

        private void masked(int texture) {
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            int sampler = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
            int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            try {
                if (sampler != 0) GL33.glBindSampler(0, 0);
                GL11.glEnable(GL11.GL_TEXTURE_2D);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                depth.bind();
                triangle();
            } finally {
                GL20.glUseProgram(program);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
                if (sampler != 0) GL33.glBindSampler(0, sampler);
            }
        }

        private static void triangle() {
            GL11.glBegin(GL11.GL_TRIANGLES);
            try {
                GL11.glTexCoord2f(0, 0);
                GL11.glVertex3f(-1, -1, 1);
                GL11.glTexCoord2f(2, 0);
                GL11.glVertex3f(3, -1, 1);
                GL11.glTexCoord2f(0, 2);
                GL11.glVertex3f(-1, 3, 1);
            } finally {
                GL11.glEnd();
            }
        }

        protected void select() {
            if (bit < 0) return;
            int mask = 1 << bit;
            GL11.glEnable(GL11.GL_STENCIL_TEST);
            GL11.glStencilMask(0);
            GL11.glStencilFunc(GL11.GL_EQUAL, mask, mask);
            GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
        }

        protected void release() {
            if (bit < 0) return;
            MinecraftForgeClient.releaseStencilBit(bit);
            bit = -1;
        }

        @Override
        public void close() {
            release();
            main = null;
            if (depth != null) depth.close();
            depth = null;
            unsupported = false;
        }
    }

    public record Opening(PortalSurface surface, PortalSurface parent, PortalSnapshot portal, Vec3D eye) {

        private void clipForeground(DoubleBuffer equation) {
            // The current model-view matrix takes positions relative to the parent camera.
            if (portal.curved()) {
                GL11.glDisable(GL11.GL_CLIP_PLANE1);
                return;
            }
            GL11.glEnable(GL11.GL_CLIP_PLANE1);
            var frame = portal.frame();
            var normal = frame.normal();
            double front = normal.dot(eye.sub(frame.origin()));
            equation.clear();
            equation.put(normal.x())
                .put(normal.y())
                .put(normal.z())
                .put(front - 0.0005)
                .flip();
            GL11.glClipPlane(GL11.GL_CLIP_PLANE1, equation);
        }
    }

    private final List<Opening> openings = new ArrayList<>();
    private final BitSet drawn = new BitSet();
    private final BitSet assigned = new BitSet();
    private int[] subtreeEnd = new int[0];
    private int mask;
    private int stencilBits = -1;
    private int target;
    private int width;
    private int height;

    public boolean prepare(Framebuffer framebuffer, List<Opening> plan) {
        openings.clear();
        drawn.clear();
        assigned.clear();
        for (var opening : plan) {
            if (opening.surface() == null || indexOf(opening.surface()) >= 0
                || opening.parent() != null && indexOf(opening.parent()) < 0) return false;
            openings.add(opening);
        }
        if (!indexSubtrees()) return false;
        int bits = Integer.SIZE - Integer.numberOfLeadingZeros(openings.size());
        if (stencilBits < 0) stencilBits = GL11.glGetInteger(GL11.GL_STENCIL_BITS);
        if (bits == 0 || !reserve(bits)) return false;
        target = framebuffer.framebufferObject;
        width = framebuffer.framebufferWidth;
        height = framebuffer.framebufferHeight;
        // Keep the existing sky. Source terrain and actors can still write in front of these planes.
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        writeEntrances(null);
        return true;
    }

    // In preorder each subtree occupies a contiguous interval of stencil IDs.
    private boolean indexSubtrees() {
        int count = openings.size();
        if (subtreeEnd.length < count) subtreeEnd = new int[count];
        for (int i = count - 1; i >= 0; i--) {
            var surface = openings.get(i)
                .surface();
            int end = i + 1;
            while (end < count && openings.get(end)
                .parent() == surface) end = subtreeEnd[end];
            subtreeEnd[i] = end;
        }
        for (int i = 0; i < count; i = subtreeEnd[i]) {
            if (openings.get(i)
                .parent() != null) return false;
        }
        return true;
    }

    public boolean hasChildren(PortalSurface surface) {
        int index = indexOf(surface);
        return index >= 0 && subtreeEnd[index] > index + 1;
    }

    private int indexOf(PortalSurface surface) {
        for (int i = 0; i < openings.size(); i++) {
            if (openings.get(i)
                .surface() == surface) return i;
        }
        return -1;
    }

    private void writeEntrances(PortalSurface parent) {
        for (var opening : openings) {
            if (opening.parent() == parent) opening.surface()
                .depthMask(false);
        }
    }

    private boolean reserve(int bits) {
        while (Integer.bitCount(mask) > bits) {
            int index = Integer.SIZE - 1 - Integer.numberOfLeadingZeros(mask);
            MinecraftForgeClient.releaseStencilBit(index);
            mask &= ~(1 << index);
        }
        while (Integer.bitCount(mask) < bits) {
            int index = MinecraftForgeClient.reserveStencilBit();
            if (index < 0) {
                close();
                return false;
            }
            mask |= 1 << index;
        }
        if (Integer.SIZE - Integer.numberOfLeadingZeros(mask) > stencilBits) {
            close();
            return false;
        }
        return true;
    }

    // ID zero belongs to the source world. Forge can return non-adjacent bits.
    private int reference(int index) {
        return spread(index + 1);
    }

    private int spread(int value) {
        int available = mask;
        int reference = 0;
        while (value != 0) {
            if ((value & 1) != 0) reference |= Integer.lowestOneBit(available);
            available &= available - 1;
            value >>>= 1;
        }
        return reference;
    }

    /**
     * Render parent glass in front of each child without replacing the child's opaque or hand depth.
     */
    public void drawForeground(PortalSurface surface, DoubleBuffer equation, Runnable terrain) {
        int parent = indexOf(surface);
        try {
            for (int i = parent + 1; i < subtreeEnd[parent]; i = subtreeEnd[i]) {
                if (!drawn.get(i)) continue;
                var child = openings.get(i);
                child.clipForeground(equation);
                child.surface()
                    .scissor(width, height);
                try (var clip = PortalCurveClip.enter(child.portal(), child.eye(), true)) {
                    // Mask aligned ranges of descendant IDs together. A leaf always needs exactly one draw.
                    int first = i + 1;
                    int limit = subtreeEnd[i] + 1;
                    while (first < limit) {
                        int count = Math.min(Integer.lowestOneBit(first), Integer.highestOneBit(limit - first));
                        GL11.glStencilFunc(GL11.GL_EQUAL, spread(first), mask & ~spread(count - 1));
                        terrain.run();
                        first += count;
                    }
                }
            }
        } finally {
            GL11.glDisable(GL11.GL_CLIP_PLANE1);
            GL11.glStencilFunc(GL11.GL_EQUAL, reference(parent), mask);
            surface.scissor(width, height);
        }
    }

    private void assign(PortalSurface parent, int parentIndex) {
        if (parent == null) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glStencilMask(mask);
            GL11.glClearStencil(0);
            GL11.glClear(GL11.GL_STENCIL_BUFFER_BIT);
        } else {
            parent.scissor(width, height);
        }
        int owner = reference(parentIndex);
        GL11.glStencilFunc(GL11.GL_EQUAL, owner, mask);
        // GL_REPLACE would write the same reference used for comparison. Flip just the differing owned bits.
        GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_INVERT);
        // Resolve every sibling against the same parent depth before clearing any child's depth.
        for (int i = openings.size() - 1; i > parentIndex; i--) {
            var opening = openings.get(i);
            if (opening.parent() != parent) continue;
            GL11.glStencilMask(owner ^ reference(i));
            opening.surface()
                .depthMask(false);
        }
        assigned.set(parentIndex + 1);
    }

    public void select(Framebuffer framebuffer, PortalSurface surface, boolean translucent) {
        int index = indexOf(surface);
        if (index < 0 || framebuffer.framebufferObject != target
            || framebuffer.framebufferWidth != width
            || framebuffer.framebufferHeight != height
            || translucent != drawn.get(index))
            throw new IllegalStateException("Portal stencil no longer matches the prepared view");
        GL11.glEnable(GL11.GL_STENCIL_TEST);
        if (!translucent) {
            var parent = openings.get(index)
                .parent();
            int parentIndex = indexOf(parent);
            if (parent != null && (parentIndex < 0 || !drawn.get(parentIndex)))
                throw new IllegalStateException("Portal child selected before its parent");
            if (!assigned.get(parentIndex + 1)) assign(parent, parentIndex);
        }
        surface.scissor(width, height);
        GL11.glStencilFunc(GL11.GL_EQUAL, reference(index), mask);
        GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
        GL11.glStencilMask(0);
        // The later pass keeps the opaque destination geometry, intervening hand depth and exact view ID.
        if (!translucent) {
            surface.depthMask(true);
            writeEntrances(surface);
            drawn.set(index);
        }
    }

    /**
     * A separately shaded sibling reserved its aperture depth but never replaced it with destination geometry.
     */
    public void selectOutput(Framebuffer framebuffer, PortalSurface surface) {
        int index = indexOf(surface);
        if (index < 0 || drawn.get(index)
            || framebuffer.framebufferObject != target
            || framebuffer.framebufferWidth != width
            || framebuffer.framebufferHeight != height)
            throw new IllegalStateException("Portal output no longer matches its reserved aperture");
        GL11.glEnable(GL11.GL_STENCIL_TEST);
        GL11.glStencilFunc(GL11.GL_EQUAL, reference(index), mask);
        GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
        GL11.glStencilMask(0);
    }

    @Override
    public void close() {
        while (mask != 0) {
            MinecraftForgeClient.releaseStencilBit(Integer.numberOfTrailingZeros(mask));
            mask &= mask - 1;
        }
        openings.clear();
        drawn.clear();
        assigned.clear();
        stencilBits = -1;
    }
}
