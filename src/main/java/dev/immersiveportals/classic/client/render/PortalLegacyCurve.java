package dev.immersiveportals.classic.client.render;

import java.nio.FloatBuffer;

import net.minecraft.client.renderer.OpenGlHelper;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;

import dev.immersiveportals.classic.ImmersivePortals;

public class PortalLegacyCurve {

    private static int program;
    private static int clip;
    private static int fog;
    private static int texture;
    private static int lighting;
    private static int activeFog;
    private static boolean activeTexture;
    private static boolean activeLighting;
    private static Thread owner;
    private static boolean unsupported;

    private PortalLegacyCurve() {}

    public static boolean bind(FloatBuffer values, boolean textured, boolean lit) {
        if (unsupported || !OpenGlHelper.openGL21 || GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) != 0) return false;
        try {
            if (program == 0) initialize();
            GL20.glUseProgram(program);
            GL20.glUniform4(clip, values);
            update(textured, lit, true);
            owner = Thread.currentThread();
            return true;
        } catch (RuntimeException failure) {
            GL20.glUseProgram(0);
            release();
            unsupported = true;
            ImmersivePortals.LOG.warn("Compatibility renderer cannot clip curved portal geometry", failure);
            return false;
        }
    }

    protected static boolean replace(FloatBuffer values) {
        if (owner != Thread.currentThread() || GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) != program) return false;
        GL20.glUniform4(clip, values);
        return true;
    }

    /**
     * A custom renderer can turn off its texture or lightmap between tessellator draws.
     */
    public static void beforeTessellator() {
        if (owner == null || owner != Thread.currentThread() || GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) != program)
            return;
        int previous = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        try {
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            boolean textured = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            update(textured, GL11.glIsEnabled(GL11.GL_TEXTURE_2D), false);
        } finally {
            OpenGlHelper.setActiveTexture(previous);
        }
    }

    private static void update(boolean textured, boolean lit, boolean force) {
        int mode = !GL11.glIsEnabled(GL11.GL_FOG) ? 0 : switch (GL11.glGetInteger(GL11.GL_FOG_MODE)) {
            case GL11.GL_EXP -> 2;
            case GL11.GL_EXP2 -> 3;
            default -> 1;
        };
        if (force || textured != activeTexture) GL20.glUniform1i(texture, textured ? 1 : 0);
        if (force || lit != activeLighting) GL20.glUniform1i(lighting, lit ? 1 : 0);
        if (force || mode != activeFog) GL20.glUniform1i(fog, mode);
        activeTexture = textured;
        activeLighting = lit;
        activeFog = mode;
    }

    public static void unbind() {
        owner = null;
        GL20.glUseProgram(0);
    }

    private static void initialize() {
        int base = OpenGlHelper.defaultTexUnit - GL13.GL_TEXTURE0;
        int lightmap = OpenGlHelper.lightmapTexUnit - GL13.GL_TEXTURE0;
        int fragment = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            GL20.glShaderSource(fragment, PortalCurveShader.compatibility(base, lightmap));
            GL20.glCompileShader(fragment);
            if (GL20.glGetShaderi(fragment, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE)
                throw new IllegalStateException(GL20.glGetShaderInfoLog(fragment, 4096));
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, fragment);
            GL20.glLinkProgram(program);
            GL20.glDetachShader(program, fragment);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE)
                throw new IllegalStateException(GL20.glGetProgramInfoLog(program, 4096));
            clip = GL20.glGetUniformLocation(program, PortalCurveShader.UNIFORM);
            fog = GL20.glGetUniformLocation(program, "ipcFog");
            texture = GL20.glGetUniformLocation(program, "ipcTextured");
            lighting = GL20.glGetUniformLocation(program, "ipcLit");
            GL20.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "ipcAtlas"), base);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "ipcLight"), lightmap);
        } finally {
            GL20.glDeleteShader(fragment);
        }
    }

    public static void release() {
        if (owner != null) unbind();
        if (program != 0) GL20.glDeleteProgram(program);
        program = 0;
        unsupported = false;
    }
}
