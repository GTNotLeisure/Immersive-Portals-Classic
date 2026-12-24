package dev.immersiveportals.classic.client.render;

import static com.gtnewhorizon.gtnhlib.client.opengl.GLCaps.FBO;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.OpenGlHelper;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalRim implements AutoCloseable {

    private static final String FRAGMENT = """
        #version 120
        uniform sampler2D aperture;
        uniform sampler2D foreground;
        uniform vec4 viewport;
        uniform vec4 lens;
        uniform vec4 animation;
        uniform vec4 layerBounds;
        uniform vec4 depthTexel;
        uniform vec4 depthPlane;

        float randomCell(vec2 p) {
            vec3 q = fract(vec3(p.xyx) * vec3(0.1031, 0.0973, 0.1137));
            q += dot(q, q.yzx + 31.32);
            return fract((q.x + q.y) * q.z);
        }

        float depthAt(vec2 xy) {
            vec2 p = clamp(xy, vec2(0.5), viewport.zw - 0.5);
            return texture2D(aperture, p * depthTexel.xy).r;
        }

        float neighbor(vec2 p, vec2 stepTo, bool project) {
            vec2 source = clamp(p + stepTo, vec2(0.5), viewport.zw - 0.5);
            float d = texture2D(aperture, source * depthTexel.xy).r;
            if (!project || d >= 1.0) return d;
            d -= dot(depthPlane.xy, (source - p) / viewport.zw);
            return d < 0.0 ? 1.0 : min(d, 1.0);
        }

        vec4 neighbors(vec2 p, vec2 a, vec2 b, bool project) {
            return vec4(neighbor(p, a, project), neighbor(p, -a, project),
                        neighbor(p, b, project), neighbor(p, -b, project));
        }

        vec2 toward(vec4 samples, float depth, vec2 a, vec2 b) {
            if (samples.x == depth) return a;
            if (samples.y == depth) return -a;
            return samples.z == depth ? b : -b;
        }

        vec4 crossings(vec2 p) {
            if (animation.z < 0.5) return vec4(1.0);
            if (layerBounds.z <= 0.0) return vec4(texture2D(foreground, p * depthTexel.zw).r, vec3(1.0));
            vec2 uv = (p - layerBounds.xy) / layerBounds.zw;
            if (any(lessThan(uv,vec2(0.0))) || any(greaterThanEqual(uv,vec2(1.0)))) return vec4(1.0);
            vec4 mask = texture2D(foreground, uv);
            mask.x = mask.x * 2.0 - 1.0;
            return mask;
        }

        float layerAt(vec4 switches, float depth) {
            return dot(step(abs(switches) + vec4(0.0000002), vec4(depth)), vec4(1.0));
        }

        bool reversedAt(vec2 p, float nearest) {
            if (any(lessThan(p,vec2(0.0))) || any(greaterThanEqual(p,viewport.zw))) return false;
            float other = crossings(p).x;
            return nearest * other < 0.0 && abs(other) < 1.0 && abs(abs(other) - depthAt(p)) < 0.0000002;
        }

        float offsetAtFragment() {
            vec2 ndc = 2.0 * (gl_FragCoord.xy - viewport.xy) / viewport.zw - 1.0;
            return lens.y - dot(depthPlane.xy, ndc);
        }

        float distanceAt(float depth) {
            return lens.z / min(-0.000001, depth * 2.0 - 1.0 + offsetAtFragment());
        }

        float widthAt(float depth) {
            return clamp(lens.x / max(distanceAt(depth), 0.05), 1.0, 6.0);
        }

        float band(int i) {
            if (i < 3) return float(i + 1);
            if (i == 3) return 4.5;
            return 2.0 * float(i) - 2.0;
        }

        float radiusAt(int i, float width) {
            if (i > 6) return 65.0;
            return max(float(i + 1), floor(width * band(i) + 0.5));
        }

        void main() {
            vec2 p = gl_FragCoord.xy - viewport.xy;
            float depth = depthAt(p);
            bool inside = depth < 1.0;
            float unit = inside ? widthAt(depth) : lens.w;
            float edge = -1.0;
            vec4 switches = crossings(p);
            float layer = inside ? layerAt(switches, depth) : 0.0;
            if (layer >= 4.0) discard;
            bool full = layer < 0.5;
            if (animation.w > 0.5 && inside && full) {
                vec2 d = vec2(1.0, 0.0);
                if (reversedAt(p + d, switches.x) || reversedAt(p - d, switches.x)
                    || reversedAt(p + d.yx, switches.x) || reversedAt(p - d.yx, switches.x)) edge = 1.0;
            }
            bool project = !inside && (depthPlane.x != 0.0 || depthPlane.y != 0.0);
            int distant = 0;
            int close = inside || depthPlane.w == unit ? 7 : 0;
            for (int stepIndex = -1; stepIndex < 14; stepIndex++) {
                if (edge >= 0.0 || (!full && distant > 1)) break;
                float outer = radiusAt(distant, unit);
                float inner = radiusAt(close, depthPlane.w);
                float radius = min(outer, inner);
                if (radius > 64.0) break;
                int i = outer <= inner ? distant : close;
                if (stepIndex < 0) {
                    if (radius < 1.5) continue;
                    radius = 1.0;
                    i = -1;
                } else {
                    if (outer <= inner) distant++;
                    if (inner <= outer) close++;
                }
                vec2 dx = vec2(radius, 0.0);
                vec2 dy = dx.yx;
                vec2 da = vec2(floor(radius * 0.707107 + 0.5));
                vec2 db = vec2(da.x, -da.y);
                bool both = i >= 0 && (i < 3 || (!inside && radius <= 3.0 * depthPlane.w));
                bool diagonal = !both && (i == 3 || i == 5);
                vec2 a = diagonal ? da : dx;
                vec2 b = diagonal ? db : dy;
                vec4 first = neighbors(p, a, b, project);
                vec4 second = first;
                if (both) second = neighbors(p, da, db, project);
                vec4 range = inside ? max(first, second) : min(first, second);
                float other = inside ? max(max(range.x, range.y), max(range.z, range.w))
                                     : min(min(range.x, range.y), min(range.z, range.w));
                if (inside != (other < 1.0)) {
                    if (!inside) {
                        depth = other;
                        unit = widthAt(depth);
                        if (animation.z > 0.5) {
                            vec2 hit = any(equal(first, vec4(depth))) ? toward(first, depth, a, b)
                                                                      : toward(second, depth, da, db);
                            vec2 source = clamp(p + hit, vec2(0.5), viewport.zw - 0.5);
                            float sourceDepth = project ? depthAt(source) : depth;
                            layer = max(layerAt(switches, depth), layerAt(crossings(source), sourceDepth));
                        }
                        full = layer < 0.5;
                        if (layer >= 4.0 || (!full && radius > floor(2.0 * unit + 0.5))) discard;
                    }
                    edge = radius;
                    break;
                }
            }
            if (edge < 0.0) discard;

            float w = unit;
            float cellSize = max(1.0, floor(w + 0.5));
            float x = edge <= cellSize ? 1.0 : (edge <= floor(2.0 * w + 0.5) ? 2.0 : edge / w);
            float t = animation.x;
            vec2 cell = floor(p / cellSize);
            float tick = floor(t * 14.0);
            float flicker = 0.78 + 0.44 * randomCell(cell + tick * vec2(13.0, 71.0));

            vec3 base = vec3(1.0, 0.62, 0.12);
            vec3 hot = mix(base, vec3(1.0, 0.97, 0.80), 0.75);
            vec3 light = vec3(0.0);
            if (x <= 1.01) {
                light = hot * (1.15 * flicker);
            } else if (full || x <= 2.01) {
                if (x <= 5.0) {
                    float g = exp(-(x - 1.0) * 0.85);
                    light = mix(base * vec3(1.0, 0.55, 0.35), base, g) * (g * 0.85 * flicker);
                }
                if (full && x <= 10.0) {
                    float fall = floor(t * 22.0);
                    vec2 sc = floor((p + vec2(floor(fall / 3.0), fall) * cellSize) / cellSize);
                    float life = 1.0 - x / 10.0;
                    if (randomCell(sc + vec2(91.0, 17.0)) > 1.0 - 0.10 * life) {
                        float twinkle = 0.6 + 0.4 * randomCell(sc.yx + tick * vec2(37.0, 53.0));
                        light += mix(base, hot, life) * (life * twinkle * 0.9);
                    }
                }
            }
            if (light.r + light.g + light.b < 0.01) discard;
            float z = max(0.05, distanceAt(depth) - 0.03 * depthPlane.z);
            gl_FragDepth = clamp((lens.z / z - offsetAtFragment() + 1.0) * 0.5, 0.0, depth);
            gl_FragColor = vec4(light * animation.y, 1.0);
        }
        """;

    private final IntBuffer viewport = BufferUtils.createIntBuffer(16);
    private final FloatBuffer projection = BufferUtils.createFloatBuffer(16);
    private final List<PortalSurface> pool = new ArrayList<>();
    private final Map<PortalSnapshot, PortalSurface> surfaces = new IdentityHashMap<>();
    private final ApertureDepth aperture = new ApertureDepth();
    private final ApertureDepth foreground = new ApertureDepth();
    private final ApertureLayers layers = new ApertureLayers(aperture, foreground);
    private boolean multiple;
    private boolean layered;
    private boolean deferred;
    private int idleFrames;

    /**
     * Project each visible aperture once and resolve overlaps in the current camera's depth space.
     */
    public void beginFrame(PortalCamera camera, List<ViewPlanner.Node> roots) {
        beginFrame(camera, roots, false);
    }

    public void beginFrame(PortalCamera camera, List<ViewPlanner.Node> roots, boolean deferred) {
        this.deferred = deferred;
        surfaces.clear();
        multiple = layered = false;
        boolean folded = false;
        for (var node : roots) {
            var portal = node.portal();
            if (surfaces.containsKey(portal)) continue;
            int index = surfaces.size();
            if (pool.size() == index) pool.add(new PortalSurface());
            var projected = pool.get(index);
            if (projected.project(camera, portal, deferred)) {
                surfaces.put(portal, projected);
                folded |= projected.folded();
            }
        }
        if (surfaces.isEmpty()) return;
        viewport.clear();
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        if (surfaces.size() < 2 && !folded) return;
        int width = viewport.get(2), height = viewport.get(3);
        if (width <= 0 || height <= 0) return;
        var projected = pool.subList(0, surfaces.size());
        if (!layers.region(projected, width, height, folded)) return;
        try (var state = new PortalRenderState()) {
            prepare();
            boolean nested = roots.get(0)
                .parent() != null;
            layered = layers.project(camera, projected, nested, deferred);
            multiple = layered || surfaces.size() > 1;
            if (layered || !multiple) return;
            prepare();
            boolean first = true;
            for (var surface : surfaces.values()) {
                foreground.project(surface, width, height, true, first);
                first = false;
            }
        }
    }

    public void endFrame() {
        surfaces.clear();
        if (layered) idleFrames = 0;
        else if (++idleFrames == 300) {
            layers.releaseTargets();
            if (!multiple) foreground.close();
        }
    }

    private static void prepare() {
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadIdentity();
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadIdentity();
        PortalSurface.disableWorldPlanes();
        GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_BLEND);
        GL20.glUseProgram(0);
        OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
    }

    private EffectProgram program;
    private int viewportLocation;
    private int lensLocation;
    private int animationLocation;
    private int depthPlaneLocation;
    private int layerBoundsLocation;
    private int depthTexelLocation;

    private void initialize() {
        program = new EffectProgram(FRAGMENT);
        viewportLocation = program.uniform("viewport");
        lensLocation = program.uniform("lens");
        animationLocation = program.uniform("animation");
        depthPlaneLocation = program.uniform("depthPlane");
        layerBoundsLocation = program.uniform("layerBounds");
        depthTexelLocation = program.uniform("depthTexel");
        program.bind();
        GL20.glUniform1i(program.uniform("aperture"), OpenGlHelper.defaultTexUnit - GL13.GL_TEXTURE0);
        GL20.glUniform1i(program.uniform("foreground"), OpenGlHelper.lightmapTexUnit - GL13.GL_TEXTURE0);
        GL20.glUseProgram(0);
    }

    public void draw(PortalCamera camera, PortalSnapshot portal, double seconds, float strength) {
        var surface = surfaces.get(portal);
        if (surface == null) return;
        float scale = camera.writeDepthLens(projection, deferred);
        float slopeX = projection.get(2) / projection.get(0);
        float slopeY = projection.get(6) / projection.get(5);
        float offset = projection.get(10) - slopeX * projection.get(8) - slopeY * projection.get(9);
        boolean stencil = GL11.glIsEnabled(GL11.GL_STENCIL_TEST);
        int x = viewport.get(0), y = viewport.get(1), width = viewport.get(2), height = viewport.get(3);
        if (width <= 0 || height <= 0) return;
        float focal = Math.abs(projection.get(5)) * height * scale / 32F;
        float narrow = Math.min(6, Math.max(1, focal / Math.max(.05F, surface.maximumW())));
        float wide = Math.min(6, Math.max(1, focal / Math.max(.05F, surface.minimumW())));
        try (var state = new PortalRenderState()) {
            if (program == null) initialize();
            prepare();
            aperture.project(surface, width, height, false, false);

            FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, state.framebuffer());
            GL11.glViewport(x, y, width, height);
            surface.scissor(width, height, (int) Math.ceil(10 * wide), x, y);
            if (stencil) {
                GL11.glEnable(GL11.GL_STENCIL_TEST);
                GL11.glStencilMask(0);
            }
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendEquation(GL14.GL_FUNC_ADD);
            GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
            GL11.glColorMask(true, true, true, false);
            program.bind();
            if (multiple) {
                OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
                if (layered) layers.bind(layerBoundsLocation);
                else {
                    foreground.bind();
                    GL20.glUniform4f(layerBoundsLocation, 0, 0, 0, 0);
                }
                OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            }
            aperture.bind();
            GL20.glUniform4f(viewportLocation, x, y, width, height);
            GL20.glUniform4f(
                depthTexelLocation,
                aperture.texelWidth(),
                aperture.texelHeight(),
                foreground.texelWidth(),
                foreground.texelHeight());
            GL20.glUniform4f(lensLocation, focal, offset, projection.get(14), narrow);
            GL20.glUniform4f(depthPlaneLocation, slopeX, slopeY, scale, wide);
            GL20.glUniform4f(
                animationLocation,
                (float) (seconds % 21600),
                strength,
                multiple ? 1 : 0,
                layered && surface.folded() ? 1 : 0);
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glVertex2f(-1, -1);
            GL11.glVertex2f(1, -1);
            GL11.glVertex2f(1, 1);
            GL11.glVertex2f(-1, 1);
            GL11.glEnd();
        }
    }

    @Override
    public void close() {
        surfaces.clear();
        pool.clear();
        layers.close();
        aperture.close();
        foreground.close();
        if (program != null) program.close();
        program = null;
    }
}
