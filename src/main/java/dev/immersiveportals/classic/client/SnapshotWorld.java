package dev.immersiveportals.classic.client;

import java.util.Collection;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.entity.Entity;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.Explosion;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.WorldProviderEnd;
import net.minecraft.world.WorldProviderHell;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraft.world.biome.WorldChunkManagerHell;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraftforge.common.DimensionManager;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.net.SceneMessage.Atmosphere;

@SideOnly(Side.CLIENT)
public abstract class SnapshotWorld extends World {

    private static class Surface extends WorldProviderSurface {

        private String name;

        @Override
        public String getDimensionName() {
            return name == null || name.isEmpty() ? super.getDimensionName() : name;
        }

        @Override
        public boolean isSurfaceWorld() {
            return !hasNoSky;
        }
    }

    private class Biomes extends WorldChunkManagerHell {

        private Biomes(BiomeGenBase fallback) {
            super(fallback, 0);
        }

        @Override
        public BiomeGenBase getBiomeGenAt(int x, int z) {
            return SnapshotWorld.this.getBiomeGenForCoords(x, z);
        }

        @Override
        public BiomeGenBase[] loadBlockGeneratorData(BiomeGenBase[] result, int x, int z, int width, int depth) {
            return biomes(result, x, z, width, depth, 0);
        }

        @Override
        public BiomeGenBase[] getBiomesForGeneration(BiomeGenBase[] result, int x, int z, int width, int depth) {
            return biomes(result, x, z, width, depth, 2);
        }

        private BiomeGenBase[] biomes(BiomeGenBase[] result, int x, int z, int width, int depth, int shift) {
            if (result == null || result.length < width * depth) result = new BiomeGenBase[width * depth];
            for (int dz = 0; dz < depth; dz++) {
                for (int dx = 0; dx < width; dx++)
                    result[dz * width + dx] = getBiomeGenAt((x + dx) << shift, (z + dz) << shift);
            }
            return result;
        }

        @Override
        public float[] getRainfall(float[] result, int x, int z, int width, int depth) {
            if (result == null || result.length < width * depth) result = new float[width * depth];
            for (int dz = 0; dz < depth; dz++) {
                for (int dx = 0; dx < width; dx++)
                    result[dz * width + dx] = Math.min(1, getBiomeGenAt(x + dx, z + dz).getIntRainfall() / 65536f);
            }
            return result;
        }
    }

    protected SnapshotWorld(int dimension, boolean sky) {
        this(dimension, sky, null);
    }

    protected SnapshotWorld(int dimension, boolean sky, Atmosphere initial) {
        super(
            new SaveHandlerMP(),
            "Portal view",
            providerFor(dimension),
            new WorldSettings(0, WorldSettings.GameType.SURVIVAL, false, false, WorldType.DEFAULT),
            new Profiler());
        isRemote = true;
        mapStorage = new MapStorage(null);
        provider.dimensionId = dimension;
        provider.worldObj = this;
        provider.terrainType = worldInfo.getTerrainType();
        provider.field_82913_c = worldInfo.getGeneratorOptions();
        provider.isHellWorld = provider instanceof WorldProviderHell;
        provider.hasNoSky = !sky;
        provider.worldChunkMgr = new Biomes(fallbackBiome());
        chunkProvider = createChunkProvider();
        if (initial != null) {
            applyAtmosphere(initial);
        } else {
            for (int level = 0; level < 16; level++) {
                provider.lightBrightnessTable[level] = Atmosphere
                    .defaultBrightness(provider.isHellWorld ? -1 : 0, level);
            }
        }
    }

    /*
     * Keep one provider per view without opening a server generator.
     */
    private static WorldProvider providerFor(int dimension) {
        int type = DimensionManager.isDimensionRegistered(dimension) ? DimensionManager.getProviderType(dimension)
            : dimension;
        return switch (type) {
            case -1 -> new WorldProviderHell();
            case 1 -> new WorldProviderEnd();
            case 0 -> new WorldProviderSurface();
            default -> new Surface();
        };
    }

    protected void applyAtmosphere(Atmosphere atmosphere) {
        if (provider instanceof Surface surface) surface.name = atmosphere.name();
        provider.hasNoSky = !atmosphere.sky();
        lastLightningBolt = atmosphere.sky() && atmosphere.lightning() != null ? 1 : 0;
        skylightSubtracted = atmosphere.skyDarkening();
        prevRainingStrength = rainingStrength = atmosphere.rain();
        prevThunderingStrength = thunderingStrength = atmosphere.thunder();
        worldInfo.setWorldTime(atmosphere.time());
        worldInfo.incrementTotalWorldTime(atmosphere.ticks());
        worldInfo.setRaining(atmosphere.rain() > 0);
        worldInfo.setThundering(atmosphere.thunder() > 0);
        for (int level = 0; level < 16; level++) provider.lightBrightnessTable[level] = atmosphere.brightness(level);
    }

    private BiomeGenBase fallbackBiome() {
        return provider instanceof WorldProviderEnd ? BiomeGenBase.sky
            : provider.hasNoSky ? BiomeGenBase.hell : BiomeGenBase.plains;
    }

    @Override
    public BiomeGenBase getBiomeGenForCoords(int x, int z) {
        return fallbackBiome();
    }

    @Override
    public BiomeGenBase getBiomeGenForCoordsBody(int x, int z) {
        return getBiomeGenForCoords(x, z);
    }

    protected TileEntity createTile(Block block, int metadata, int x, int y, int z) {
        return attachTile(block.createTileEntity(this, metadata), block, metadata, x, y, z);
    }

    protected TileEntity attachTile(TileEntity tile, Block block, int metadata, int x, int y, int z) {
        if (tile == null || tile.isInvalid() || tile.getWorldObj() != null && tile.getWorldObj() != this) return null;
        tile.setWorldObj(this);
        if (tile.getWorldObj() != this) return null;
        tile.xCoord = x;
        tile.yCoord = y;
        tile.zCoord = z;
        tile.blockType = block;
        tile.blockMetadata = metadata;
        return tile;
    }

    @Override
    protected IChunkProvider createChunkProvider() {
        return new ChunkProviderClient(this);
    }

    @Override
    protected int func_152379_p() {
        return 0;
    }

    @Override
    public Entity getEntityByID(int id) {
        return null;
    }

    @Override
    public boolean setBlock(int x, int y, int z, Block block, int metadata, int flags) {
        return false;
    }

    @Override
    public boolean setBlockMetadataWithNotify(int x, int y, int z, int metadata, int flags) {
        return false;
    }

    @Override
    public boolean func_147480_a(int x, int y, int z, boolean drops) {
        return false;
    }

    @Override
    public void setLightValue(EnumSkyBlock kind, int x, int y, int z, int light) {}

    @Override
    public void addTileEntity(TileEntity tile) {}

    @Override
    public void func_147448_a(Collection<TileEntity> tiles) {}

    @Override
    public void func_147457_a(TileEntity tile) {}

    @Override
    public void setTileEntity(int x, int y, int z, TileEntity value) {}

    @Override
    public void removeTileEntity(int x, int y, int z) {}

    @Override
    public void markTileEntityChunkModified(int x, int y, int z, TileEntity value) {}

    @Override
    public void addBlockEvent(int x, int y, int z, Block block, int eventId, int parameter) {}

    @Override
    public boolean spawnEntityInWorld(Entity entity) {
        return false;
    }

    /*
     * Only the scene stream can publish actors, clock changes and weather. A renderer may never start simulation.
     */
    @Override
    public boolean addWeatherEffect(Entity entity) {
        return false;
    }

    @Override
    public void addLoadedEntities(List<Entity> entities) {}

    @Override
    public void unloadEntities(List<Entity> entities) {}

    @Override
    public void joinEntityInSurroundings(Entity entity) {}

    @Override
    public void removeEntity(Entity entity) {}

    @Override
    public void removePlayerEntityDangerously(Entity entity) {}

    @Override
    public void updateEntityWithOptionalForce(Entity entity, boolean force) {}

    @Override
    public void updateEntities() {}

    @Override
    public void tick() {}

    @Override
    public void setWorldTime(long time) {}

    @Override
    public void func_82738_a(long time) {}

    @Override
    public void setRainStrength(float strength) {}

    @Override
    public void setThunderStrength(float strength) {}

    @Override
    public Explosion newExplosion(Entity entity, double x, double y, double z, float size, boolean fire,
        boolean smoke) {
        var explosion = new Explosion(this, entity, x, y, z, size);
        explosion.isFlaming = fire;
        explosion.isSmoking = smoke;
        return explosion;
    }
}
