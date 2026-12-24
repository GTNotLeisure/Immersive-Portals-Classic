package dev.immersiveportals.classic.client.model;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.item.ItemStack;
import net.minecraftforge.client.IItemRenderer;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.common.MinecraftForge;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import com.gtnewhorizon.gtnhlib.client.model.ItemContext;
import com.gtnewhorizon.gtnhlib.client.model.baked.BakedModel;
import com.gtnewhorizon.gtnhlib.client.model.loading.ModelDeserializer.Position;
import com.gtnewhorizon.gtnhlib.client.model.loading.ModelRegistry;
import com.gtnewhorizon.gtnhlib.client.model.loading.ResourceLoc.ModelLoc;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizon.gtnhlib.client.renderer.cel.api.util.NormI8;
import com.gtnewhorizon.gtnhlib.client.renderer.cel.model.quad.properties.ModelQuadFacing;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.frameless.DoorTool;

public class HandheldRenderer implements IItemRenderer {

    private final ModelLoc location;
    private final LauncherDisplay launcher;
    private final ItemContext context = new ItemContext();
    private BakedModel model;
    private boolean loaded;

    private HandheldRenderer(String name) {
        launcher = name.equals("portal_launcher") ? new LauncherDisplay() : null;
        location = new ModelLoc(ImmersivePortals.MOD_ID, "item/" + name);
    }

    public static void register() {
        ModelRegistry.registerModid(ImmersivePortals.MOD_ID);
        register("command_stick", "command_stick");
        for (var kind : DoorTool.Kind.values()) {
            if (kind == DoorTool.Kind.ANCHOR) continue;
            String name = "portal_" + kind.key();
            register(name, name);
        }
    }

    private static void register(String item, String model) {
        var renderer = new HandheldRenderer(model);
        MinecraftForge.EVENT_BUS.register(renderer);
        MinecraftForgeClient.registerItemRenderer(GameRegistry.findItem(ImmersivePortals.MOD_ID, item), renderer);
    }

    @SubscribeEvent
    public void onTextureStitch(TextureStitchEvent.Post event) {
        if (event.map.getTextureType() != 0) return;
        // The block atlas owns GTNHLib's model sprites. Wait until all reload listeners finish before baking.
        model = null;
        loaded = false;
    }

    @Override
    public boolean handleRenderType(ItemStack stack, ItemRenderType type) {
        if (type == ItemRenderType.FIRST_PERSON_MAP) return false;
        if (!loaded) {
            loaded = true;
            try {
                var source = new HandheldModel(ModelRegistry.getJSONModel(location));
                var baked = source.bake();
                var atlas = Minecraft.getMinecraft()
                    .getTextureMapBlocks();
                if (baked.getParticle(context) != atlas.getAtlasSprite("missingno")) {
                    if (launcher != null) launcher.bind(source, baked, context);
                    model = baked;
                } else {
                    ImmersivePortals.LOG.warn("Missing model sprite for {}, using item icon", location.path());
                }
            } catch (RuntimeException ex) {
                ImmersivePortals.LOG.warn("Could not bake {}, using item icon", location.path(), ex);
            }
        }
        return model != null;
    }

    @Override
    public boolean shouldUseRenderHelper(ItemRenderType type, ItemStack stack, ItemRendererHelper helper) {
        if (launcher != null && helper == ItemRendererHelper.EQUIPPED_BLOCK) return true;
        return type == ItemRenderType.ENTITY && (helper == ItemRendererHelper.ENTITY_BOBBING
            || (helper == ItemRendererHelper.ENTITY_ROTATION && !RenderItem.renderInFrame));
    }

    @Override
    public void renderItem(ItemRenderType type, ItemStack stack, Object... data) {
        var textures = Minecraft.getMinecraft()
            .getTextureManager();
        int mode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT);
        try {
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            textures.bindTexture(TextureMap.locationBlocksTexture);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            context.stack = stack;
            transform(type);
            draw();
            if (launcher != null) launcher.draw(type, stack);
            else if (stack.getItem() instanceof DoorTool && stack.hasEffect(0)) ModelSheen.draw(this::draw);
        } finally {
            context.reset();
            GL11.glPopAttrib();
            OpenGlHelper.setActiveTexture(active);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPopMatrix();
            GL11.glMatrixMode(mode);
        }
    }

    private void transform(ItemRenderType type) {
        Position position = switch (type) {
            case INVENTORY -> {
                GL11.glTranslatef(8, 8, 0);
                GL11.glScalef(16, -16, 16);
                yield Position.GUI;
            }
            case ENTITY -> RenderItem.renderInFrame ? Position.FIXED : Position.GROUND;
            default -> {
                if (launcher != null) launcherPose(type);
                else GL11.glTranslatef(0.5f, 0.5f, 0);
                yield type == ItemRenderType.EQUIPPED ? Position.THIRDPERSON_RIGHTHAND : Position.FIRSTPERSON_RIGHTHAND;
            }
        };
        var display = model.getDisplay(position, context);
        var t = display.translation();
        var r = display.rotation();
        var s = display.scale();
        GL11.glTranslatef(t.x / 16, t.y / 16, t.z / 16);
        GL11.glRotatef(r.x, 1, 0, 0);
        GL11.glRotatef(r.y, 0, 1, 0);
        GL11.glRotatef(r.z, 0, 0, 1);
        GL11.glScalef(s.x, s.y, s.z);
        GL11.glTranslatef(-0.5f, -0.5f, -0.5f);
    }

    private static void launcherPose(ItemRenderType type) {
        GL11.glTranslatef(.5f, .5f, .5f);
        GL11.glRotatef(-45, 0, 1, 0);
        if (type == ItemRenderType.EQUIPPED_FIRST_PERSON) {
            GL11.glTranslatef(-.42f, .36f, .18f);
            GL11.glScalef(1.5f, 1.5f, 1.5f);
        } else {
            // Account for the vanilla arm's full-3D grip before applying the model's own display transform.
            GL11.glRotatef(10, 1, 0, 0);
        }
    }

    private void draw() {
        var tessellator = TessellatorManager.get();
        tessellator.startDrawingQuads();
        for (var direction : ModelQuadFacing.VALUES) {
            context.quadFacing = direction;
            for (var quad : model.getQuads(context)) {
                if (launcher != null && launcher.rendersScreen(quad)) continue;
                int normal = quad.getComputedFaceNormal();
                tessellator.setNormal(NormI8.unpackX(normal), NormI8.unpackY(normal), NormI8.unpackZ(normal));
                for (int i = 0; i < 4; i++) {
                    tessellator
                        .addVertexWithUV(quad.getX(i), quad.getY(i), quad.getZ(i), quad.getTexU(i), quad.getTexV(i));
                }
            }
        }
        tessellator.draw();
    }
}
