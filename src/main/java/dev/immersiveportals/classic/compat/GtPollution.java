package dev.immersiveportals.classic.compat;

import java.util.Comparator;
import java.util.Set;
import java.util.TreeSet;

import net.minecraft.util.MathHelper;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.ApertureProjection;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.server.PortalBoundaries;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.NetherPortals;
import gregtech.common.pollution.Pollution;

public class GtPollution {

    private static final int OPEN = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE;
    private static final int CLOSED = PortalFlags.MIRROR | PortalFlags.CLOSING | PortalFlags.PLAYER_SPECIFIC;
    private static final Comparator<Chunk> ORDER = Comparator
        .comparingInt((Chunk chunk) -> chunk.worldObj.provider.dimensionId)
        .thenComparingInt(chunk -> chunk.xPosition)
        .thenComparingInt(chunk -> chunk.zPosition);

    private GtPollution() {}

    /*
     * Continue the same diffusion pass after GT has processed its four cardinal neighbors.
     */
    @Optional.Method(modid = Mods.Id.GREG_TECH)
    public static int spread(World world, ChunkCoordIntPair origin, int amount) {
        if (!PortalConfig.pollutionThroughPortals || !PortalConfig.useThroughPortals
            || !(world instanceof WorldServer server)
            || server.captureBlockSnapshots
            || server.restoringBlockSnapshots) return amount;
        var registry = PortalBoundaries.weatherRegistry();
        int dimension = world.provider.dimensionId;
        if (registry == null || !registry.hasFaces(dimension)) return amount;
        long revision = registry.revision();
        var source = column(origin.chunkXPos, origin.chunkZPos);
        var faces = registry.facesIn(dimension, source);
        if (faces.isEmpty() || Cell.loadedColumn(server, origin.chunkXPos, origin.chunkZPos) == null) return amount;
        var aperture = new ApertureProjection(source.center(), source);
        var neighbors = new TreeSet<>(ORDER);
        for (var face : faces) collect(server, origin, face, aperture, neighbors);
        if (registry.revision() != revision || PortalBoundaries.weatherRegistry() != registry) return amount;
        for (var chunk : neighbors) {
            int previous = Pollution.getPollution(chunk);
            if (6L * previous >= 5L * amount) continue;
            int share = (amount - previous) / 20;
            Pollution.addPollution(chunk, share);
            amount -= share;
        }
        return amount;
    }

    private static void collect(WorldServer source, ChunkCoordIntPair origin, PortalFace face,
        ApertureProjection aperture, Set<Chunk> neighbors) {
        var portal = face.portal();
        if (!portal.hasFlag(OPEN) || (portal.flags() & CLOSED) != 0) return;
        int dimension = Integer.parseInt(portal.targetDimension());
        var target = PortalStreaming.tickets()
            .liveWorld(dimension);
        if (target == null || target.captureBlockSnapshots
            || target.restoringBlockSnapshots
            || (dimension == -1 || source.provider.dimensionId == -1) && !source.func_73046_m()
                .getAllowNether()
            || !NetherPortals.intact(face.group())) return;
        var box = portal.exitBounds();
        int minX = MathHelper.floor_double(box.minX() - 1e-7) >> 4;
        int maxX = MathHelper.floor_double(box.maxX() + 1e-7) >> 4;
        int minZ = MathHelper.floor_double(box.minZ() - 1e-7) >> 4;
        int maxZ = MathHelper.floor_double(box.maxZ() + 1e-7) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (source == target && Math.abs(x - origin.chunkXPos) + Math.abs(z - origin.chunkZPos) <= 1) continue;
                var chunk = Cell.loadedColumn(target, x, z);
                if (chunk != null && !neighbors.contains(chunk)
                    && aperture.intersects(portal.frame(), portal.shape(), portal.warp(), column(x, z))
                    && Protection
                        .allowLink(source, origin.chunkXPos << 4, origin.chunkZPos << 4, target, x << 4, z << 4))
                    neighbors.add(chunk);
            }
        }
    }

    private static Box3D column(int x, int z) {
        return new Box3D(x << 4, 0, z << 4, (x << 4) + 16, 256, (z << 4) + 16);
    }
}
