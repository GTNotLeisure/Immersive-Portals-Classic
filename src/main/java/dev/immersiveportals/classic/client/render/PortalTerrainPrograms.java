package dev.immersiveportals.classic.client.render;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.embeddedt.embeddium.impl.gl.device.RenderDevice;
import org.embeddedt.embeddium.impl.gl.shader.GlProgram;
import org.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import org.embeddedt.embeddium.impl.render.chunk.shader.DefaultChunkShaderInterface;
import org.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;

public class PortalTerrainPrograms implements PortalSliceHandoff.Programs {

    private final Map<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> saved = new HashMap<>();
    private final RenderDevice device;
    private final boolean legacy;
    private Map<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> destination;
    private RenderPassConfiguration<?> configuration;

    private PortalTerrainPrograms(RenderDevice device, boolean legacy) {
        this.device = device;
        this.legacy = legacy;
    }

    public static void retire(RenderDevice device, boolean legacy,
        Map<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> programs) {
        if (PortalSliceHandoff.programs() instanceof PortalTerrainPrograms pending) {
            if (pending.destination == programs) pending.destination = null;
            return;
        }
        if (programs.isEmpty()) return;
        var batch = new PortalTerrainPrograms(device, legacy);
        if (!PortalSliceHandoff.offer(batch)) return;
        var iterator = programs.entrySet()
            .iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            var program = item.getValue();
            var options = item.getKey();
            var components = options.components();
            if (program == null || program.getClass() != GlProgram.class
                || program.getInterface()
                    .getClass() != DefaultChunkShaderInterface.class
                || components.size() != 1
                || !(components.get(0) instanceof ChunkFogMode)) continue;
            batch.saved.put(options, program);
            iterator.remove();
        }
    }

    public static void prepare(RenderDevice device, boolean legacy, RenderPassConfiguration<?> passes,
        Map<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> programs) {
        if (PortalSliceHandoff.programs() instanceof PortalTerrainPrograms batch && batch.device == device
            && batch.legacy == legacy
            && batch.destination == null) {
            batch.destination = programs;
            batch.configuration = passes;
        }
    }

    /*
     * The new pass supplies its own pipeline state. Match every input to the default terrain shader source.
     */
    private static boolean compatible(TerrainRenderPass old, TerrainRenderPass next) {
        return old.vertexType() == next.vertexType() && old.primitiveType() == next.primitiveType()
            && old.hasNoLightmap() == next.hasNoLightmap()
            && old.supportsFragmentDiscard() == next.supportsFragmentDiscard()
            && old.extraDefines()
                .equals(next.extraDefines())
            && old.name()
                .equals(next.name());
    }

    @Override
    public int install() {
        if (destination == null || saved.isEmpty()) return 0;
        int count = 0;
        var passes = configuration.getAllKnownRenderPasses()
            .toList();
        var iterator = saved.entrySet()
            .iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            var options = item.getKey();
            if (!options.sampling()
                .equals(configuration.terrainSampling())) continue;
            for (var pass : passes) {
                if (!compatible(options.pass(), pass)) continue;
                var key = new ChunkShaderOptions(List.copyOf(options.components()), pass, options.sampling());
                if (destination.containsKey(key)) break;
                destination.put(key, item.getValue());
                iterator.remove();
                count++;
                break;
            }
        }
        return count;
    }

    @Override
    public void release() {
        for (var program : saved.values()) program.delete();
        saved.clear();
        destination = null;
        configuration = null;
    }
}
