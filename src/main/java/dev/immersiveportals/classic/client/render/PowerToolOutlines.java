package dev.immersiveportals.classic.client.render;

import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityCommandBlock;
import net.minecraft.tileentity.TileEntityMobSpawner;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import org.lwjgl.opengl.GL11;

import com.powertoolclassic.glass.GlassGroup;
import com.powertoolclassic.glass.ItemExamineGlass;

import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.ViewCone;
import dev.immersiveportals.classic.portal.BlockBounds;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;

public class PowerToolOutlines {

    private static final int DISPLAY = 1, INVISIBLE = 2, COMMAND = 4, SPAWNER = 8;
    private static final int MAX_BOXES = 4096;
    private static final double GROW = 0.002;

    private boolean remote;
    private final ShortArrayList cells = new ShortArrayList(4);
    private int groups;

    private PowerToolOutlines(boolean remote) {
        this.remote = remote;
    }

    protected void detach() {
        remote = true;
    }

    protected static int selected(EntityPlayer player) {
        return selected(player.getHeldItem()) | selected(player.getCurrentArmor(ItemExamineGlass.HELMET_ARMOR_INDEX));
    }

    private static int selected(ItemStack stack) {
        if (stack == null || !(stack.getItem() instanceof ItemExamineGlass)) return 0;
        int mask = 0;
        for (GlassGroup group : ItemExamineGlass.readGroups(stack)) {
            mask |= switch (group) {
                case POWERTOOL_CLASSIC -> DISPLAY;
                case INVISIBLE -> INVISIBLE;
                case COMMAND_BLOCK -> COMMAND;
                case SPAWNER -> SPAWNER;
                default -> 0;
            };
        }
        return mask;
    }

    protected static PowerToolOutlines capture(PowerToolOutlines section, Block block, int type, TileEntity tile,
        int cell, boolean remote) {
        // Remote command blocks have a block state but deliberately carry no tile description.
        int mask = block == Blocks.command_block || tile instanceof TileEntityCommandBlock ? COMMAND : 0;
        if (tile instanceof TileEntityMobSpawner || block == Blocks.mob_spawner) mask |= SPAWNER;
        var name = Block.blockRegistry.getNameForObject(block);
        if (name != null && name.startsWith(Mods.Id.POWER_TOOL_CLASSIC + ":")) mask |= DISPLAY;
        if (type == -1) mask |= INVISIBLE;
        if (mask == 0) return section;
        if (section == null) section = new PowerToolOutlines(remote);
        // The low twelve bits use the mesh's YZX cell order. Keep no references to departing worlds.
        section.cells.add((short) (mask << 12 | cell));
        section.groups |= mask;
        return section;
    }

    protected static void draw(List<PortalSectionMesh> meshes, int selected, World local, World remote,
        PortalCamera camera, ViewCone cone, int radius, boolean foreground) {
        var eye = camera.eye();
        int maxDistanceSq = radius * radius;
        int count = 0;
        var buffer = Tessellator.instance;
        try (var state = new PortalTessellatorState(buffer)) {
            if (!state.prepare()) return;
            sections: for (var mesh : meshes) {
                var targets = mesh.outlines();
                if (targets == null || (targets.groups & selected) == 0) continue;
                var world = targets.remote ? remote : local;
                if (world == null) continue;
                for (int i = 0; i < targets.cells.size(); i++) {
                    int cell = targets.cells.getShort(i) & 0xffff;
                    int match = cell >>> 12 & selected;
                    if (match == 0) continue;
                    int x = mesh.sectionX() << 4 | cell & 15;
                    int y = mesh.sectionY() << 4 | cell >> 8 & 15;
                    int z = mesh.sectionZ() << 4 | cell >> 4 & 15;
                    double dx = x + 0.5 - eye.x(), dz = z + 0.5 - eye.z();
                    if (dx * dx + dz * dz > maxDistanceSq) continue;
                    var box = bounds(world, x, y, z, match);
                    if (box == null || !cone.mayContain(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)
                        || !camera.intersects(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ)) continue;
                    if (count++ == 0) {
                        buffer.startDrawing(GL11.GL_LINES);
                        buffer.setColorRGBA_I(0x55FFFF, 220);
                    }
                    edges(buffer, box, eye);
                    if (count == MAX_BOXES) break sections;
                }
            }
            if (count == 0) return;
            try (var ignored = new UnlitPass()) {
                if (foreground) PortalRenderer.blendForeground();
                GL11.glDisable(GL11.GL_FOG);
                GL11.glDisable(GL11.GL_DEPTH_TEST);
                GL11.glDepthMask(false);
                GL11.glLineWidth(2);
                GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
                try {
                    buffer.draw();
                } finally {
                    GL11.glPopClientAttrib();
                }
            }
        }
    }

    private static AxisAlignedBB bounds(World world, int x, int y, int z, int match) {
        var block = world.getBlock(x, y, z);
        if (block == Blocks.air || match == INVISIBLE && block.isAir(world, x, y, z)) return null;
        // Mounting a panel changes its selection box without necessarily rebuilding the terrain.
        try (var previous = new BlockBounds(block)) {
            block.setBlockBoundsBasedOnState(world, x, y, z);
            var box = block.getSelectedBoundingBoxFromPool(world, x, y, z);
            if (box != null && box.maxX > box.minX && box.maxY > box.minY && box.maxZ > box.minZ) return box;
            return AxisAlignedBB.getBoundingBox(x, y, z, x + 1, y + 1, z + 1);
        }
    }

    private static void edges(Tessellator buffer, AxisAlignedBB box, Vec3D eye) {
        double x0 = box.minX - GROW - eye.x(), x1 = box.maxX + GROW - eye.x();
        double y0 = box.minY - GROW - eye.y(), y1 = box.maxY + GROW - eye.y();
        double z0 = box.minZ - GROW - eye.z(), z1 = box.maxZ + GROW - eye.z();
        for (int corner = 0; corner < 4; corner++) {
            double x = (corner & 1) == 0 ? x0 : x1;
            double y = (corner & 2) == 0 ? y0 : y1;
            double side = (corner & 1) == 0 ? z0 : z1;
            double end = (corner & 2) == 0 ? z0 : z1;
            buffer.addVertex(x0, y, side);
            buffer.addVertex(x1, y, side);
            buffer.addVertex(x, y, z0);
            buffer.addVertex(x, y, z1);
            buffer.addVertex(x, y0, end);
            buffer.addVertex(x, y1, end);
        }
    }
}
