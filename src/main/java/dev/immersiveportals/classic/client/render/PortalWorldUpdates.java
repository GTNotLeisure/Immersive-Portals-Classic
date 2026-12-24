package dev.immersiveportals.classic.client.render;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.IWorldAccess;

public class PortalWorldUpdates implements IWorldAccess {

    @FunctionalInterface
    public interface Region {

        void invalidate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ);
    }

    private final Region region;
    private final Region renderUpdate;

    public PortalWorldUpdates(PortalMeshCache cache) {
        region = cache::invalidate;
        renderUpdate = (x, y, z, maxX, maxY, maxZ) -> cache.invalidateRender(x, y, z);
    }

    public PortalWorldUpdates(Region region, boolean lighting) {
        this.region = region;
        renderUpdate = lighting ? region : null;
    }

    @Override
    public void markBlockForUpdate(int x, int y, int z) {
        region.invalidate(x, y, z, x, y, z);
    }

    @Override
    public void markBlockForRenderUpdate(int x, int y, int z) {
        if (renderUpdate != null) renderUpdate.invalidate(x, y, z, x, y, z);
    }

    @Override
    public void markBlockRangeForRenderUpdate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        region.invalidate(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Override
    public void playSound(String sound, double x, double y, double z, float volume, float pitch) {}

    @Override
    public void playSoundToNearExcept(EntityPlayer player, String sound, double x, double y, double z, float volume,
        float pitch) {}

    @Override
    public void spawnParticle(String particle, double x, double y, double z, double vx, double vy, double vz) {}

    @Override
    public void onEntityCreate(Entity entity) {}

    @Override
    public void onEntityDestroy(Entity entity) {}

    @Override
    public void playRecord(String record, int x, int y, int z) {}

    @Override
    public void broadcastSound(int sound, int x, int y, int z, int data) {}

    @Override
    public void playAuxSFX(EntityPlayer player, int effect, int x, int y, int z, int data) {}

    @Override
    public void destroyBlockPartially(int id, int x, int y, int z, int progress) {}

    @Override
    public void onStaticEntitiesChanged() {}
}
