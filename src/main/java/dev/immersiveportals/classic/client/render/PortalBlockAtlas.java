package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;

import net.minecraftforge.client.event.TextureStitchEvent;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.roxy.RoxyTerrainHooks;
import dev.immersiveportals.classic.config.PortalConfig;

public class PortalBlockAtlas {

    private static Snapshot snapshot;
    private static int[] retained;
    private static boolean reported;

    private record Snapshot(int texture, int width, int height, WeakReference<int[]> pixels) {}

    @SubscribeEvent
    public void stitching(TextureStitchEvent.Pre event) {
        if (event.map.getTextureType() == 0) {
            PortalTextureInputs.clear();
            invalidate();
            if (Mods.roxyTerrain()) RoxyTerrainHooks.invalidateShaders();
        }
    }

    public static void invalidate() {
        snapshot = null;
        retained = null;
    }

    public static void prepare() {
        retained = snapshot != null && PortalConfig.reuseTerrainAtlas && PortalHandoff.changingDimension()
            ? snapshot.pixels()
                .get()
            : null;
    }

    public static void release() {
        retained = null;
    }

    /**
     * Roxy captures animated textures once for distant models. Keep that frame until the atlas changes.
     */
    public static int[] acquire(int texture, int width, int height) {
        int[] pixels = retained;
        release();
        if (pixels == null || snapshot == null
            || !PortalConfig.reuseTerrainAtlas
            || !PortalHandoff.changingDimension()
            || snapshot.texture() != texture
            || snapshot.width() != width
            || snapshot.height() != height) {
            invalidate();
            return null;
        }
        if (!reported) {
            reported = true;
            ImmersivePortals.LOG.info("Reused the {}x{} block atlas snapshot for portal travel", width, height);
        }
        return pixels;
    }

    public static void remember(int[] pixels, int texture, int width, int height) {
        snapshot = PortalConfig.reuseTerrainAtlas && texture > 0
            && pixels != null
            && (long) width * height == pixels.length
                ? new Snapshot(texture, width, height, new WeakReference<>(pixels))
                : null;
    }
}
