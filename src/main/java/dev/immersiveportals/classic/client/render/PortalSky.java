package dev.immersiveportals.classic.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.WorldProviderSurface;
import net.minecraftforge.client.IRenderHandler;
import net.minecraftforge.common.DimensionManager;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.SnapshotWorld;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalSky {

    public interface Source {

        public PortalSky ipclassic$skySource();
    }

    protected record Light(Vec3 color, Vec3 fog, float sun, float stars) {}

    private static class Eye extends Entity {

        private Vec3 biomeColor;

        private Eye(World world) {
            super(world);
        }

        private void move(Vec3D point, Vec3 biomeColor) {
            this.biomeColor = biomeColor;
            setPosition(point.x(), point.y(), point.z());
            lastTickPosX = prevPosX = posX;
            lastTickPosY = prevPosY = posY;
            lastTickPosZ = prevPosZ = posZ;
        }

        @Override
        protected void entityInit() {}

        @Override
        protected void readEntityFromNBT(NBTTagCompound tag) {}

        @Override
        protected void writeEntityToNBT(NBTTagCompound tag) {}
    }

    private final World world;
    private WorldProvider provider;
    private Eye eye;
    private boolean unsupported;
    private IRenderHandler failed;

    public PortalSky(World world) {
        this.world = world;
    }

    public static Vec3 biomeColor(Entity viewer) {
        return viewer instanceof Eye projected ? projected.biomeColor : null;
    }

    /*
     * Bind only the sky callbacks to the snapshot. Registering a real world would create another biome manager.
     */
    private WorldProvider provider() {
        if (!(world instanceof SnapshotWorld)) return world.provider;
        if (provider != null) return provider;
        int dimension = world.provider.dimensionId;
        if (!DimensionManager.isDimensionRegistered(dimension)) return null;
        int type = DimensionManager.getProviderType(dimension);
        if (type >= -1 && type <= 1) return null;
        var target = DimensionManager.createProviderFor(dimension);
        target.worldObj = world;
        target.worldChunkMgr = world.provider.worldChunkMgr;
        target.terrainType = world.provider.terrainType;
        target.field_82913_c = world.provider.field_82913_c;
        target.hasNoSky = world.provider.hasNoSky;
        provider = target;
        return target;
    }

    protected Light sample(Vec3D point, float angle, float partialTicks, Vec3 biomeColor) {
        if (unsupported) return null;
        try {
            var source = provider();
            if (source == null || source.getClass() == WorldProviderSurface.class) return null;
            if (eye == null) eye = new Eye(world);
            eye.move(point, biomeColor);
            return new Light(
                source.getSkyColor(eye, partialTicks),
                source.getFogColor(angle, partialTicks),
                source.getSunBrightness(partialTicks),
                source.getStarBrightness(partialTicks));
        } catch (RuntimeException | LinkageError failure) {
            unsupported = true;
            ImmersivePortals.LOG.warn("Unable to sample the sky of dimension {}", world.provider.dimensionId, failure);
            return null;
        }
    }

    protected IRenderHandler renderer() {
        if (world instanceof SnapshotWorld) return null;
        var renderer = world.provider.getSkyRenderer();
        return renderer == failed ? null : renderer;
    }

    protected boolean render(Minecraft client, IRenderHandler renderer, float partialTicks) {
        if (world != client.theWorld) return false;
        try (var state = PortalRenderState.preservePass();
            var tessellator = new PortalTessellatorState(Tessellator.instance)) {
            if (!tessellator.prepare()) return false;
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glColor4f(1, 1, 1, 1);
            renderer.render(partialTicks, client.theWorld, client);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            failed = renderer;
            ImmersivePortals.LOG.warn("Unable to render the sky of dimension {}", world.provider.dimensionId, failure);
            return false;
        }
    }
}
