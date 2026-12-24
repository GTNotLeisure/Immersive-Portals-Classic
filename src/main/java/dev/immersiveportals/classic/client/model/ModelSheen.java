package dev.immersiveportals.classic.client.model;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.util.ResourceLocation;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.client.render.PortalCompatibility;

public class ModelSheen {

    private static final ResourceLocation GLINT = new ResourceLocation("textures/misc/enchanted_item_glint.png");

    private ModelSheen() {}

    public static void draw(Runnable model) {
        if (PortalCompatibility.renderingShadows()) return;
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int mode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_TEXTURE_BIT
                | GL11.GL_COLOR_BUFFER_BIT);
        try {
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            Minecraft.getMinecraft()
                .getTextureManager()
                .bindTexture(GLINT);
            GL11.glDepthFunc(GL11.GL_EQUAL);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_COLOR, GL11.GL_ONE);
            GL11.glColor4f(.5F, .34F, .8F, 1);
            for (int layer = 0; layer < 2; layer++) {
                GL11.glMatrixMode(GL11.GL_TEXTURE);
                GL11.glPushMatrix();
                try {
                    double time = FormationEffects.time();
                    GL11.glLoadIdentity();
                    GL11.glTranslated(layer == 0 ? time / 3 % 1 : -time / 4.8 % 1, 0, 0);
                    GL11.glRotatef(layer == 0 ? -42 : 18, 0, 0, 1);
                    GL11.glScalef(24, 24, 1);
                    GL11.glMatrixMode(GL11.GL_MODELVIEW);
                    model.run();
                } finally {
                    GL11.glMatrixMode(GL11.GL_TEXTURE);
                    GL11.glPopMatrix();
                }
            }
        } finally {
            GL11.glMatrixMode(mode);
            GL11.glPopAttrib();
            OpenGlHelper.setActiveTexture(active);
        }
    }
}
