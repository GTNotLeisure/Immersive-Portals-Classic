package dev.immersiveportals.classic.client.render;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelChest;
import net.minecraft.client.model.ModelLargeChest;
import net.minecraft.client.model.ModelSign;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.IBlockAccess;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.SceneLights;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public record PortalStaticTile(Block block, int metadata, int light, Box3D bounds, float lidAngle) {

    private static final ModelChest CHEST = new ModelChest();
    private static final ModelChest DOUBLE_CHEST = new ModelLargeChest();
    private static final ModelSign SIGN = new ModelSign();
    private static final ResourceLocation NORMAL = new ResourceLocation("textures/entity/chest/normal.png");
    private static final ResourceLocation NORMAL_DOUBLE = new ResourceLocation(
        "textures/entity/chest/normal_double.png");
    private static final ResourceLocation TRAPPED = new ResourceLocation("textures/entity/chest/trapped.png");
    private static final ResourceLocation TRAPPED_DOUBLE = new ResourceLocation(
        "textures/entity/chest/trapped_double.png");
    private static final ResourceLocation ENDER = new ResourceLocation("textures/entity/chest/ender.png");
    private static final ResourceLocation WOOD = new ResourceLocation("textures/entity/sign.png");

    public PortalStaticTile(Block block, int metadata, int light, Box3D bounds) {
        this(block, metadata, light, bounds, 0);
    }

    public static boolean supported(Block block) {
        return block == Blocks.chest || block == Blocks.trapped_chest
            || block == Blocks.ender_chest
            || block == Blocks.standing_sign
            || block == Blocks.wall_sign;
    }

    public static PortalStaticTile capture(IBlockAccess blocks, Block block, int x, int y, int z) {
        return capture(blocks, block, x, y, z, null);
    }

    protected static PortalStaticTile capture(IBlockAccess blocks, Block block, int x, int y, int z, TileEntity tile) {
        int metadata = blocks.getBlockMetadata(x, y, z);
        int width = 1;
        int depth = 1;
        if (block == Blocks.chest || block == Blocks.trapped_chest) {
            // Only the negative end of a double chest owns the model, even across a section boundary.
            int dx = metadata == 4 || metadata == 5 ? 0 : 1;
            int dz = 1 - dx;
            if (blocks.getBlock(x - dx, y, z - dz) == block) return null;
            if (blocks.getBlock(x + dx, y, z + dz) == block) {
                width += dx;
                depth += dz;
            }
        }
        int light = SceneLights.sample(blocks, x, y, z, block.getLightValue(blocks, x, y, z));
        float angle = tile instanceof TileEntityChest chest ? chest.lidAngle
            : tile instanceof TileEntityEnderChest ender ? ender.field_145972_a : 0;
        return new PortalStaticTile(block, metadata, light, new Box3D(x, y, z, x + width, y + 1, z + depth), angle);
    }

    /*
     * The adjacent column may already own the other half of a double chest.
     */
    protected PortalStaticTile pending(RemoteBlocks blocks) {
        int x = (int) bounds.minX(), y = (int) bounds.minY(), z = (int) bounds.minZ();
        int endX = (int) bounds.maxX() - 1, endZ = (int) bounds.maxZ() - 1;
        if (x == endX && z == endZ || !blocks.blockExists(endX, y, endZ)) return this;
        return new PortalStaticTile(block, metadata, light, new Box3D(x, y, z, x + 1, y + 1, z + 1), lidAngle);
    }

    public void draw(Vec3D eye) {
        GL11.glPushMatrix();
        try {
            GL11.glEnable(GL12.GL_RESCALE_NORMAL);
            GL11.glColor4f(1, 1, 1, 1);
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light & 65535, light >>> 16);
            GL11.glTranslated(
                (bounds.minX() + bounds.maxX()) * 0.5 - eye.x(),
                bounds.minY() + 0.5 - eye.y(),
                (bounds.minZ() + bounds.maxZ()) * 0.5 - eye.z());
            float angle = block == Blocks.standing_sign ? -22.5f * (metadata & 15) : switch (metadata) {
                case 2 -> 180;
                case 4 -> -90;
                case 5 -> 90;
                default -> 0;
            };
            GL11.glRotatef(angle, 0, 1, 0);
            if (block == Blocks.standing_sign || block == Blocks.wall_sign) {
                Minecraft.getMinecraft()
                    .getTextureManager()
                    .bindTexture(WOOD);
                SIGN.signStick.showModel = block == Blocks.standing_sign;
                if (!SIGN.signStick.showModel) GL11.glTranslatef(0, -0.3125f, -0.4375f);
                GL11.glScalef(2f / 3, -2f / 3, -2f / 3);
                SIGN.renderSign();
            } else {
                boolean large = bounds.maxX() - bounds.minX() > 1 || bounds.maxZ() - bounds.minZ() > 1;
                Minecraft.getMinecraft()
                    .getTextureManager()
                    .bindTexture(chestTexture(large));
                GL11.glScalef(1, -1, -1);
                GL11.glTranslatef(large ? -1 : -0.5f, -0.5f, -0.5f);
                drawChest(large ? DOUBLE_CHEST : CHEST);
            }
        } finally {
            GL11.glPopMatrix();
        }
    }

    private void drawChest(ModelChest model) {
        float lid = model.chestLid.rotateAngleX;
        float knob = model.chestKnob.rotateAngleX;
        float closed = 1 - lidAngle;
        try {
            model.chestLid.rotateAngleX = -(1 - closed * closed * closed) * (float) Math.PI / 2;
            model.renderAll();
        } finally {
            model.chestLid.rotateAngleX = lid;
            model.chestKnob.rotateAngleX = knob;
        }
    }

    private ResourceLocation chestTexture(boolean large) {
        if (block == Blocks.ender_chest) return ENDER;
        if (block == Blocks.trapped_chest) return large ? TRAPPED_DOUBLE : TRAPPED;
        return large ? NORMAL_DOUBLE : NORMAL;
    }
}
