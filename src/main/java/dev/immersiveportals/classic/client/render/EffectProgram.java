package dev.immersiveportals.classic.client.render;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

public class EffectProgram implements AutoCloseable {

    private final int id;

    public EffectProgram(String source) {
        int shader = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE)
                throw new IllegalStateException(GL20.glGetShaderInfoLog(shader, 4096));
            id = GL20.glCreateProgram();
            GL20.glAttachShader(id, shader);
            GL20.glLinkProgram(id);
            GL20.glDetachShader(id, shader);
            if (GL20.glGetProgrami(id, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                String error = GL20.glGetProgramInfoLog(id, 4096);
                GL20.glDeleteProgram(id);
                throw new IllegalStateException(error);
            }
        } finally {
            GL20.glDeleteShader(shader);
        }
    }

    public int uniform(String name) {
        return GL20.glGetUniformLocation(id, name);
    }

    public void bind() {
        GL20.glUseProgram(id);
    }

    @Override
    public void close() {
        GL20.glDeleteProgram(id);
    }
}
