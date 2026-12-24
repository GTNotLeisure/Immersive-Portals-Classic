package dev.immersiveportals.classic.client.render;

import java.util.regex.Pattern;

import org.joml.Matrix4f;
import org.joml.Vector4f;

import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalCurveShader {

    public static final String UNIFORM = "ipclassic_Curve[0]";
    public static final String SHADOW_AXES = "ipclassic_ActorAxes[0]";
    public static final int STRIDE = 24;
    public static final int FLOATS = 2 * STRIDE;
    private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");

    /*
     * Modes 1 to 3 clip rays and 4 to 9 clip bodies. Bit 16 complements the finite volume.
     */
    private static final String BODY_POSITION = """
        vec3 ipclassic_bodyPosition(vec4 u, vec4 v, vec4 n) {
            vec4 p = vec4(gl_FragCoord.xyz, 1.0);
            return vec3(dot(u,p),dot(v,p),dot(n,p)) / gl_FragCoord.w;
        }
        """;
    private static final String SHADOW_POSITION = """
        in vec4 ipclassic_ActorView;
        uniform vec4 ipclassic_ActorAxes[3];
        vec3 ipclassic_bodyPosition(vec4 u, vec4 v, vec4 n) {
            return vec3(dot(ipclassic_ActorAxes[0],ipclassic_ActorView),
                dot(ipclassic_ActorAxes[1],ipclassic_ActorView),dot(ipclassic_ActorAxes[2],ipclassic_ActorView));
        }
        """;
    private static final String DECLARATION = """
        uniform vec4 ipclassic_Curve[12];
        bool ipclassic_bodySide(float z, float mode) {
            return sign(mode) * z <= (abs(mode) > 16.0 ? -0.0005 : 0.0005);
        }
        bool ipclassic_crosses(vec2 p, vec2 a, vec2 b) {
            if ((a.y > p.y) == (b.y > p.y)) return false;
            vec2 lo = a.y < b.y ? a : b;
            vec2 hi = a.y < b.y ? b : a;
            return (p.x - lo.x) * (hi.y - lo.y) < (hi.x - lo.x) * (p.y - lo.y);
        }
        bool ipclassic_inOutline(vec4 spec) {
            vec3 local = spec.yzw + ipclassic_bodyPosition(ipclassic_Curve[1],ipclassic_Curve[2],ipclassic_Curve[3]);
            if (!ipclassic_bodySide(local.z,spec.x)) return false;
            float shape = mod(abs(spec.x),16.0);
            if (shape > 8.5) {
                vec4 ellipse = ipclassic_Curve[4];
                vec2 q = local.xy * ellipse.xy;
                float r2 = dot(q,q);
                if (r2 <= ellipse.w * ellipse.w) return true;
                if (r2 > 1.0) return false;
                float theta = mod(atan(q.y,q.x),ellipse.z) - 0.5 * ellipse.z;
                return sqrt(r2) * cos(theta) <= ellipse.w;
            }
            if (shape > 7.5) {
                for (int i = 4; i < 12; ++i) {
                    vec4 rect = ipclassic_Curve[i];
                    if (all(greaterThanEqual(local.xy,rect.xy)) && all(lessThan(local.xy,rect.zw))) return true;
                }
                return false;
            }
            vec2 a = ipclassic_Curve[11].zw;
            bool inside = false;
            for (int i = 4; i < 12; ++i) {
                vec4 pair = ipclassic_Curve[i];
                inside = inside != ipclassic_crosses(local.xy,a,pair.xy);
                inside = inside != ipclassic_crosses(local.xy,pair.xy,pair.zw);
                a = pair.zw;
            }
            return inside;
        }
        bool ipclassic_inArc(vec3 p, vec4 e, vec4 spec) {
            float edge = e.w * sign(spec.y) * (p.z + spec.y) - spec.w * abs(p.x);
            return abs(p.y) <= spec.z + 0.0005 && edge >= -0.0005;
        }
        bool ipclassic_arc(float t, vec4 e, vec3 d, vec4 spec) {
            return t > 0.0 && ipclassic_inArc(e.xyz + t * d, e, spec);
        }
        bool ipclassic_inBody(vec4 spec, vec4 e, vec3 body) {
            float shape = mod(abs(spec.x),16.0);
            if (shape > 4.5) {
                if (!ipclassic_inArc(body, e, spec)) return false;
                vec2 offset = vec2(body.x, body.z + spec.y);
                float rho = length(offset);
                float side = sign(spec.y) * (dot(body.xz, body.xz) + 2.0 * spec.y * body.z)
                    / (rho + abs(spec.y));
                if (shape > 5.5) {
                    float eyeSide = rho < 1e-9 ? e.z
                        : side + sign(spec.y) * dot(e.xz - body.xz, offset) / rho;
                    if (eyeSide < 0.0) side = -side;
                }
                return ipclassic_bodySide(side,spec.x);
            }
            vec2 radial = body.xy * spec.yz;
            float r2 = dot(radial,radial);
            return ipclassic_bodySide(body.z,spec.x) && body.y >= e.w && r2 >= spec.w && r2 <= 1.0;
        }
        bool ipclassic_keep(vec4 spec, vec4 e, vec4 u, vec4 v, vec4 n, vec4 w) {
            if (abs(spec.x) > 3.5) {
                bool within = ipclassic_inBody(spec,e,e.xyz + ipclassic_bodyPosition(u,v,n));
                return within != (abs(spec.x) > 16.0);
            }
            vec4 p = vec4(gl_FragCoord.xyz, 1.0);
            float invW = dot(w,w) == 0.0 ? gl_FragCoord.w : dot(w,p);
            if (!(invW > 0.0)) return false;
            vec3 d = vec3(dot(u,p), dot(v,p), dot(n,p));
            float epsilon = 0.0005 * invW / max(0.0005 * invW, length(d));
            if (abs(spec.x) > 2.5) {
                if (!(d.z < 0.0)) return false;
                float t = -e.z / d.z;
                vec2 ring = (e.xy + t * d.xy) * spec.yz;
                float r2 = dot(ring, ring);
                return t > 0.0 && t * invW >= 1.0 - epsilon && r2 >= spec.w && r2 <= 1.0;
            }
            float a = dot(d.xz, d.xz);
            float b = dot(e.xz, d.xz) + spec.y * d.z;
            float c = dot(e.xz, e.xz) + 2.0 * spec.y * e.z;
            float disc = b * b - a * c;
            if (!(a > 0.0 && disc > 0.0)) return false;
            bool both = abs(spec.x) > 1.5;
            float s = (both ? 1.0 : sign(spec.y)) * sqrt(disc);
            float t = b * s < 0.0 ? c / (s - b) : -(b + s) / a;
            if (!ipclassic_arc(t,e,d,spec)) {
                if (!both) return false;
                t = b * s > 0.0 ? -c / (s + b) : (s - b) / a;
                if (!ipclassic_arc(t,e,d,spec)) return false;
            }
            return spec.x > 0.0 ? t * invW <= 1.0 + epsilon : t * invW >= 1.0 - epsilon;
        }
        """;
    private static final String DISCARD = """
        if (ipclassic_Curve[0].x != 0.0) {
            if (mod(abs(ipclassic_Curve[0].x),16.0) > 6.5) {
                if (ipclassic_inOutline(ipclassic_Curve[0]) == (abs(ipclassic_Curve[0].x) > 16.0)) discard;
            } else {
                if (!ipclassic_keep(ipclassic_Curve[0],ipclassic_Curve[1],ipclassic_Curve[2],
                    ipclassic_Curve[3],ipclassic_Curve[4],ipclassic_Curve[5])) discard;
                if (ipclassic_Curve[6].x != 0.0 && !ipclassic_keep(ipclassic_Curve[6],ipclassic_Curve[7],
                    ipclassic_Curve[8],ipclassic_Curve[9],ipclassic_Curve[10],ipclassic_Curve[11])) discard;
            }
        }
        """;

    private PortalCurveShader() {}

    /**
     * Insert after pack transformation and before binary-cache lookup. Preserve all original material logic.
     */
    public static String fragment(String source) {
        return fragment(source, false);
    }

    public static String fragment(String source, boolean shadow) {
        if (source == null || source.contains("ipclassic_Curve")) return source;
        int offset = source.indexOf("void");
        if (offset < 0) return source;
        var main = MAIN.matcher(source)
            .useTransparentBounds(true);
        int start = -1, body = -1;
        while (offset >= 0) {
            if (main.region(offset, source.length())
                .lookingAt()) {
                if (start >= 0) return source;
                start = offset;
                body = main.end();
            }
            offset = source.indexOf("void", Math.max(offset + 4, body));
        }
        if (start < 0) return source;
        return source.substring(0, start) + (shadow ? SHADOW_POSITION : BODY_POSITION)
            + DECLARATION
            + source.substring(start, body)
            + DISCARD
            + source.substring(body);
    }

    /**
     * Shadow packs can distort projected XY and Z. Interpolate the undistorted eye position instead.
     */
    public static String shadowVertex(String source) {
        if (source == null || !source.contains("iris_ModelViewMatrix")
            || !source.contains("iris_Vertex")
            || source.contains("ipclassic_ActorView")) return source;
        var main = MAIN.matcher(source);
        if (!main.find()) return source;
        int start = main.start(), body = main.end();
        if (main.find()) return source;
        return source.substring(0, start) + "out vec4 ipclassic_ActorView;\nvoid ipclassic_ActorSource() {"
            + source.substring(body)
            + "\nvoid main() { ipclassic_ActorSource();"
            + " ipclassic_ActorView = iris_ModelViewMatrix * iris_Vertex; }\n";
    }

    /**
     * A fragment-only compatibility program leaves vanilla's vertex lighting and texture matrices in place.
     */
    public static String compatibility(int texture, int lightmap) {
        return fragment("""
            #version 120
            uniform sampler2D ipcAtlas;
            uniform sampler2D ipcLight;
            uniform bool ipcTextured;
            uniform bool ipcLit;
            uniform int ipcFog;
            void main() {
                vec4 base = gl_Color;
                if (ipcTextured) base *= texture2D(ipcAtlas,gl_TexCoord[%d].st);
                if (ipcLit) base.rgb *= texture2D(ipcLight,gl_TexCoord[%d].st).rgb;
                if (ipcFog != 0) {
                    float depth = abs(gl_FogFragCoord);
                    float extinction = gl_Fog.density * depth;
                    float visibility = ipcFog == 1 ? clamp((gl_Fog.end - depth) * gl_Fog.scale, 0.0, 1.0)
                        : exp(ipcFog == 2 ? -extinction : -extinction * extinction);
                    base.rgb = mix(gl_Fog.color.rgb,base.rgb,visibility);
                }
                gl_FragColor = base;
            }
            """.formatted(texture, lightmap));
    }

    public static void encode(float[] values, int first, PortalSnapshot portal, Vec3D eye, boolean foreground,
        Matrix4f viewProjection, int x, int y, int width, int height, boolean projected) {
        var frame = portal.frame();
        var bounds = portal.shape()
            .bounds();
        var transform = foreground ? Warp.IDENTITY : portal.warp();
        var local = frame.toLocal(
            foreground ? eye
                : transform.inverse()
                    .applyPoint(eye));
        if (portal.shape() instanceof AnnulusShape || portal.shape() instanceof FramelessShape) {
            values[first] = -3;
            values[first + 1] = (float) (2 / bounds.width());
            values[first + 2] = (float) (2 / bounds.height());
            values[first + 3] = portal.shape() instanceof AnnulusShape ring
                ? (float) (ring.innerRatio() * ring.innerRatio())
                : 0;
        } else {
            var cylinder = (CylinderShape) portal.shape();
            double half = .5 * Math.abs(cylinder.angleRadians());
            values[first] = (foreground ? -1 : 1) * (portal.drawsBothSides() ? 2 : 1);
            values[first + 1] = (float) cylinder.radius();
            values[first + 2] = (float) (bounds.height() * .5);
            // Compare against a radial edge, even for an almost flat strip whose sag is below tolerance.
            values[first + 3] = (float) Math.cos(half);
            values[first + 7] = (float) Math.sin(half);
        }
        values[first + 4] = (float) (local.x() - bounds.centerU());
        values[first + 5] = (float) (local.y() - bounds.centerV());
        values[first + 6] = (float) local.z();
        // Fold viewport normalization into the inverse, so custom projections and resolution changes agree.
        // gl_FragCoord.w avoids cancellation near the far plane when recovering the fragment distance.
        var inverse = inverse(viewProjection, x, y, width, height);
        axis(values, first + 8, inverse, transform, frame.axisU());
        axis(values, first + 12, inverse, transform, frame.axisV());
        axis(values, first + 16, inverse, transform, frame.normal());
        // Screen-space child surfaces have already divided by W. Recover their original reciprocal W.
        if (projected) row(values, first + 20, inverse.transform(new Vector4f(0, 0, 0, 1)));
    }

    public static void viewport(float[] values, int first, int x, int y, int width, int height) {
        for (int i = first + 8; i < first + STRIDE; i += 4) {
            values[i] /= width;
            values[i + 1] /= height;
            values[i + 3] -= values[i] * x + values[i + 1] * y;
        }
    }

    protected static Matrix4f inverse(Matrix4f viewProjection, int x, int y, int width, int height) {
        return new Matrix4f(viewProjection).invert()
            .translate(-1f - 2f * x / width, -1f - 2f * y / height, -1)
            .scale(2f / width, 2f / height, 2)
            .transpose();
    }

    public static void outline(float[] values, PortalSnapshot portal, PortalBodyClip.Part part, Vec3D eye,
        Matrix4f viewProjection, int x, int y, int width, int height) {
        outline(values, portal, part, eye, Warp.IDENTITY, inverse(viewProjection, x, y, width, height));
    }

    protected static void outline(float[] values, PortalSnapshot portal, PortalBodyClip.Part part, Vec3D eye, Warp warp,
        Matrix4f inverse) {
        var frame = portal.frame();
        var center = portal.shape()
            .bounds();
        var local = frame.toLocal(
            warp == Warp.IDENTITY ? eye
                : warp.inverse()
                    .applyPoint(eye));
        values[0] = part.rectangles() ? -8 : -7;
        values[1] = (float) (local.x() - center.centerU());
        values[2] = (float) (local.y() - center.centerV());
        values[3] = (float) local.z();
        axis(values, 4, inverse, warp, frame.axisU());
        axis(values, 8, inverse, warp, frame.axisV());
        axis(values, 12, inverse, warp, frame.normal());
        if (part.ellipseStep() > 0) {
            values[0] = -9;
            values[16] = (float) (2 / center.width());
            values[17] = (float) (2 / center.height());
            values[18] = (float) part.ellipseStep();
            values[19] = (float) Math.cos(.5 * part.ellipseStep());
            return;
        }
        // Padding repeats the last rectangle or adds zero-length edges at the last vertex.
        var xy = part.coordinates();
        int stride = part.rectangles() ? 4 : 2;
        for (int i = 0; i < PortalBodyClip.COORDINATES; i += stride) {
            int j = Math.min(i, xy.length - stride);
            for (int k = 0; k < stride; k += 2) {
                values[16 + i + k] = (float) (xy[j + k] - center.centerU());
                values[17 + i + k] = (float) (xy[j + k + 1] - center.centerV());
            }
        }
    }

    protected static float[] shadowAxes(PortalSnapshot portal, Warp warp, Matrix4f model) {
        var axes = new float[12];
        var inverse = model.invert()
            .transpose();
        var frame = portal.frame();
        axis(axes, 0, inverse, warp, frame.axisU());
        axis(axes, 4, inverse, warp, frame.axisV());
        axis(axes, 8, inverse, warp, frame.normal());
        return axes;
    }

    /** A protruding body is clipped at its own position. Glass replay instead follows the ray to the aperture. */
    public static void body(float[] values, int first, PortalSnapshot portal) {
        if (portal.curved()) {
            values[first] = portal.drawsBothSides() ? -6 : -5;
            return;
        }
        values[first] = -4;
        if (portal.shape() instanceof FramelessShape door) {
            values[first + 1] /= FramelessShape.ADMISSION;
            values[first + 2] /= FramelessShape.ADMISSION;
            values[first + 7] = (float) door.bottom();
        } else values[first + 7] = (float) (-portal.shape()
            .bounds()
            .height() * .5);
    }

    private static void axis(float[] values, int first, Matrix4f inverse, Warp warp, Vec3D axis) {
        var direction = warp.applyDirection(axis)
            .div(warp.scale());
        row(
            values,
            first,
            inverse.transform(new Vector4f((float) direction.x(), (float) direction.y(), (float) direction.z(), 0)));
    }

    private static void row(float[] values, int first, Vector4f row) {
        values[first] = row.x;
        values[first + 1] = row.y;
        values[first + 2] = row.z;
        values[first + 3] = row.w;
    }
}
