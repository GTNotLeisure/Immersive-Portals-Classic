package dev.immersiveportals.classic.client.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GLContext;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class VortexProgram {

    private static final String FRAGMENT = """
        #version 130
        uniform vec4 dimensions;
        uniform vec4 motion;
        uniform vec2 clockPhase;
        uniform vec3 horizontal;
        uniform vec3 vertical;
        uniform ivec3 coarseCell;
        uniform ivec3 fineCell;
        uniform vec3 coarsePhase;
        uniform vec3 finePhase;
        uniform int glints;

        float randomCell(ivec3 cell) {
            uvec3 p = uvec3(cell);
            uint h = p.x * 754391u + p.y * 19349663u + p.z * 83492791u;
            h = (h ^ (h >> 16u)) * 0x7feb352du;
            h = (h ^ (h >> 15u)) * 0x846ca68bu;
            return float((h ^ (h >> 16u)) >> 8u) * (1.0 / 16777216.0);
        }

        float plane(ivec3 id, vec2 st) {
            float a = mix(randomCell(id), randomCell(id + ivec3(1,0,0)), st.x);
            float b = mix(randomCell(id + ivec3(0,1,0)), randomCell(id + ivec3(1,1,0)), st.x);
            return mix(a, b, st.y);
        }

        float field(ivec3 origin, vec3 delta) {
            ivec3 id = origin + ivec3(floor(delta));
            vec3 t = smoothstep(vec3(0.0), vec3(1.0), fract(delta));
            return mix(plane(id, t.xy), plane(id + ivec3(0,0,1), t.xy), t.z);
        }

        const vec3 base = vec3(0.065, 0.012, 0.15);
        const vec3 blue = vec3(0.30, 0.11, 0.82);
        const vec3 pink = vec3(0.74, 0.18, 0.86);
        const vec3 violet = vec3(0.90, 0.74, 1.0);
        const vec3 edge = vec3(0.78, 0.43, 1.0);
        const vec3 core = vec3(1.0, 0.94, 1.0);

        void main() {
            vec2 id = floor(gl_TexCoord[0].xy * 16.0 + dimensions.zw);
            vec2 p = (id + 0.5 - dimensions.zw) / 16.0;
            vec2 v = p / dimensions.xy;
            float radius = length(v);
            float hole = motion.x;
            if (radius > 1.0 || radius < hole * 0.70) discard;
            if (radius > 0.70 || hole > 0.0) {
                vec3 delta = horizontal * p.x + vertical * p.y;
                float coarse = field(coarseCell, coarsePhase + delta * 0.55);
                float fine = field(fineCell, finePhase + delta * 2.10);
                radius /= 0.70 + 0.21 * coarse + 0.09 * fine;
                if (radius > 1.0 || radius < hole) discard;
            }
            float a = radius > 0.00001 ? atan(v.y, v.x) : 0.0;
            float phase = a - motion.y + 1.7 * radius;
            vec3 arms = 0.5 + 0.5 * cos(vec3(phase * 3.0 + 1.9 * radius,
                phase * 5.0 - 9.0 * radius + 0.52 * motion.y, radius * 28.0 + clockPhase.x));
            float strength = floor(12.0 * dot(vec3(0.64, 0.19, 0.17), vec3(arms.xy * arms.xy, arms.z)) + 0.5) / 12.0;
            vec3 tint = strength < 0.38 ? mix(base, blue, strength / 0.38) :
                (strength < 0.77 ? mix(blue, pink, (strength - 0.38) / 0.39) : mix(pink, violet, (strength - 0.77) / 0.23));
            tint = mix(tint, core, 1.0 - smoothstep(0.0, clockPhase.y, radius));
            tint = mix(tint, edge, smoothstep(0.86, 1.0, radius) * 0.78);
            tint = mix(tint, violet, clamp((radius - 0.955) / 0.045, 0.0, 1.0));
            if (randomCell(ivec3(ivec2(id), glints)) > 0.995) tint = core;
            if (hole > 0.0 && radius - hole < 0.045) tint = mix(core, violet, (radius - hole) / 0.045);
            tint = mix(tint, vec3(1.0, 0.21, 0.14), motion.w);
            gl_FragColor = vec4(tint * motion.z, 0.91);
        }
        """;

    private static VortexProgram current;
    private static boolean unsupported;
    private final EffectProgram program = new EffectProgram(FRAGMENT);
    private final int dimensions = program.uniform("dimensions");
    private final int motion = program.uniform("motion");
    private final int clockPhase = program.uniform("clockPhase");
    private final int horizontal = program.uniform("horizontal");
    private final int vertical = program.uniform("vertical");
    private final int glints = program.uniform("glints");
    private final int coarseCell = program.uniform("coarseCell");
    private final int fineCell = program.uniform("fineCell");
    private final int coarsePhase = program.uniform("coarsePhase");
    private final int finePhase = program.uniform("finePhase");

    private VortexProgram() {}

    public static boolean draw(Frame3D frame, Frame3D relative, FramelessShape door, double bias, Vortex.State state) {
        if (unsupported || !GLContext.getCapabilities().OpenGL30) return false;
        int previous = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        try {
            if (current == null) current = new VortexProgram();
            current.render(frame, relative, door, bias, state);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            release();
            unsupported = true;
            ImmersivePortals.LOG.warn("Using the geometry fallback for portal formation", failure);
            return false;
        } finally {
            GL20.glUseProgram(previous);
        }
    }

    private static float fraction(double x) {
        return (float) (x - Math.floor(x));
    }

    private static void vector(int id, Vec3D p) {
        GL20.glUniform3f(id, (float) p.x(), (float) p.y(), (float) p.z());
    }

    private static void noise(Vec3D center, double scale, double offset, int cell, int phase) {
        double x = center.x() * scale, y = center.y() * scale + offset, z = center.z() * scale;
        GL20.glUniform3i(cell, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        GL20.glUniform3f(phase, fraction(x), fraction(y), fraction(z));
    }

    private void render(Frame3D frame, Frame3D basis, FramelessShape door, double bias, Vortex.State state) {
        double rx = state.size() * door.radiusU(), ry = state.size() * door.radiusV();
        double seconds = state.seconds();
        program.bind();
        vector(horizontal, frame.axisU());
        vector(vertical, frame.axisV());
        var center = frame.origin();
        noise(center, .55, .30 * seconds, coarseCell, coarsePhase);
        noise(center, 2.1, -.60 * seconds, fineCell, finePhase);
        GL20.glUniform4f(
            dimensions,
            (float) rx,
            (float) ry,
            fraction(16 * center.dot(frame.axisU())),
            fraction(16 * center.dot(frame.axisV())));
        GL20.glUniform4f(
            motion,
            (float) state.hole(),
            (float) (state.spin() % (50 * Math.PI)),
            (float) state.brightness(),
            (float) state.red());
        GL20.glUniform2f(
            clockPhase,
            (float) ((5 * seconds) % (Math.PI * 2)),
            (float) (.20 + .035 * Math.sin(seconds * Math.PI * 2)));
        GL20.glUniform1i(glints, (int) Math.floor(seconds * 1.43));
        double bottom = Math.max(door.bottom(), -ry);
        GL11.glBegin(GL11.GL_QUADS);
        try {
            point(basis, -rx, bottom, bias);
            point(basis, rx, bottom, bias);
            point(basis, rx, ry, bias);
            point(basis, -rx, ry, bias);
        } finally {
            GL11.glEnd();
        }
    }

    private static void point(Frame3D basis, double x, double y, double bias) {
        var p = basis.toWorld(x, y, bias);
        GL11.glTexCoord2f((float) x, (float) y);
        GL11.glVertex3d(p.x(), p.y(), p.z());
    }

    public static void release() {
        if (current != null) current.program.close();
        current = null;
        unsupported = false;
    }
}
