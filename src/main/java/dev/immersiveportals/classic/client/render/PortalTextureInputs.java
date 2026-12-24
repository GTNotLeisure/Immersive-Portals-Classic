package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import net.coderbot.iris.Iris;
import net.coderbot.iris.rendertarget.NativeImageBackedCustomTexture;
import net.coderbot.iris.shaderpack.texture.CustomTextureData.PngData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;

import com.gtnewhorizons.angelica.compat.mojang.NativeImage;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;

public class PortalTextureInputs {

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static final int LIMIT = 24 * 1024 * 1024;
    private static final int FILES = 32;
    private static Batch active;

    private PortalTextureInputs() {}

    private record Entry(WeakReference<Object> file, int width, int height, byte[] encoded, int[] upload) {}

    private static class Batch {

        private final WeakReference<Object> pack;
        private final int load;
        private final List<Entry> entries = new ArrayList<>();
        private int retained;

        private Batch(Object pack, int load) {
            this.pack = new WeakReference<>(pack);
            this.load = load;
        }

        private boolean fits(long bytes) {
            return entries.size() < FILES && bytes <= LIMIT - retained;
        }

        private Entry find(Object file) {
            for (var entry : entries) {
                if (entry.file()
                    .get() == file) return entry;
            }
            return null;
        }
    }

    private static class Upload extends NativeImage {

        private final int[] data;

        private Upload(NativeImage decoded, int[] data) {
            super(decoded.getFormat(), decoded.getWidth(), decoded.getHeight(), decoded);
            this.data = data;
        }

        @Override
        public int[] getRGB(int x, int y, int width, int height, int[] target, int offset, int stride) {
            if (x != 0 || y != 0
                || offset != 0
                || stride != width
                || width != getWidth()
                || height != getHeight()
                || target == null
                || target.length != data.length) return super.getRGB(x, y, width, height, target, offset, stride);
            System.arraycopy(data, 0, target, 0, data.length);
            return target;
        }

        private static NativeImageBackedCustomTexture prepare(PngData file, NativeImage decoded,
            Function<NativeImage, NativeImageBackedCustomTexture> create) {
            if (!PortalConfig.shaderPortals || !PortalConfig.dimensionShaders
                || !PortalConfig.reuseDimensionShaders
                || decoded == null
                || decoded.getClass() != NativeImage.class
                || !Minecraft.getMinecraft()
                    .func_152345_ab())
                return create.apply(decoded);
            var pack = Iris.getCurrentPack()
                .orElse(null);
            if (pack == null) return create.apply(decoded);
            int load = Iris.getShaderPackLoadId();
            if (active == null || active.pack.get() != pack || active.load != load) active = new Batch(pack, load);
            var batch = active;
            int width = decoded.getWidth(), height = decoded.getHeight();
            var encoded = file.getContent();
            if (encoded == null || width < 1 || height < 1) return create.apply(decoded);
            var prior = batch.find(file);
            /*
             * Iris can rebuild the primary pipeline without taking the isolated view on a return trip.
             */
            if (prior != null) {
                if (prior.width() != width || prior.height() != height || !Arrays.equals(prior.encoded(), encoded))
                    return create.apply(decoded);
                if (TRACE) ImmersivePortals.LOG.info(
                    "Portal texture upload reused load={} retainedBytes={} isolated={}",
                    load,
                    batch.retained,
                    PortalShaderView.rendering());
                return create.apply(new Upload(decoded, prior.upload()));
            }
            long size = (long) width * height;
            if (PortalShaderView.rendering() || size < 4096 || size > LIMIT / Integer.BYTES)
                return create.apply(decoded);
            int bytes = (int) size * Integer.BYTES;
            if (!batch.fits((long) encoded.length + bytes)) return create.apply(decoded);
            var snapshot = encoded.clone();
            var result = create.apply(decoded);
            if (active == batch && result != null
                && result.getClass() == NativeImageBackedCustomTexture.class
                && batch.fits((long) snapshot.length + bytes)
                && Arrays.equals(snapshot, file.getContent())) {
                var upload = ((DynamicTexture) result).getTextureData();
                if (upload != null && upload.length == size) {
                    batch.entries.add(new Entry(new WeakReference<>(file), width, height, snapshot, upload.clone()));
                    batch.retained += snapshot.length + bytes;
                }
            }
            return result;
        }
    }

    /*
     * Keep only CPU upload inputs. Every pipeline creates, filters and deletes its own native textures.
     */
    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static NativeImageBackedCustomTexture texture(PngData file, NativeImage decoded,
        Function<NativeImage, NativeImageBackedCustomTexture> create) {
        return Upload.prepare(file, decoded, create);
    }

    public static void clear() {
        active = null;
    }
}
