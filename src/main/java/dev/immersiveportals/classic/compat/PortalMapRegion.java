package dev.immersiveportals.classic.compat;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.lwjgl.opengl.GL11;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.compat.PortalMapTiles.Tile;
import journeymap.client.render.texture.TextureImpl;

public class PortalMapRegion implements Runnable {

    private static final ThreadPoolExecutor READER = new ThreadPoolExecutor(
        0,
        1,
        10,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(PortalMapTiles.GRID_CAPACITY),
        task -> {
            var thread = new Thread(task, "Portal map reader");
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            return thread;
        },
        new ThreadPoolExecutor.DiscardPolicy());

    private final Path path;
    private volatile boolean cancelled;
    private volatile Tile ready;

    private PortalMapRegion(Path path) {
        this.path = path;
    }

    public static PortalMapRegion prepare(Path path) {
        var region = new PortalMapRegion(path);
        READER.execute(region);
        return region;
    }

    @Override
    public void run() {
        if (cancelled || !Mods.journeyMapMonitor()) return;
        try {
            read();
        } catch (RuntimeException | LinkageError ignored) {
            cancelled = true;
        }
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    private void read() {
        var image = PortalMapImages.read(path.toFile());
        if (cancelled) return;
        var saved = image == null ? null : PortalMapImages.saved(image);
        if (image == null) {
            if (!Files.notExists(path)) return;
            image = new BufferedImage(512, 512, BufferedImage.TYPE_INT_ARGB);
        } else if (saved == null || image.getWidth() != 512 || image.getHeight() != 512) {
            return;
        }
        var texture = new TextureImpl(null, image, true, false);
        texture.setDescription(path.toString());
        if (!cancelled) ready = new Tile(texture, saved);
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public boolean upload() {
        var tile = ready;
        if (tile == null || tile.texture()
            .isBound()) return false;
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            tile.texture()
                .bindTexture();
            if (tile.texture()
                .isBindNeeded()
                || !tile.texture()
                    .isBound())
                close();
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        }
        return true;
    }

    public Tile takeBlank() {
        var tile = ready;
        return tile != null && tile.blank() ? take() : null;
    }

    public Tile take() {
        cancelled = true;
        READER.remove(this);
        var tile = ready;
        ready = null;
        return tile;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public void close() {
        var tile = take();
        if (tile != null && tile.texture()
            .isBound())
            tile.texture()
                .queueForDeletion();
    }
}
