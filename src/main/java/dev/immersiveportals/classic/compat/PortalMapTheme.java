package dev.immersiveportals.classic.compat;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import net.minecraft.client.Minecraft;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.config.PortalConfig;
import journeymap.client.io.ThemeFileHandler;

public class PortalMapTheme {

    private static volatile PortalMapTheme reading;
    private static Selection selected;

    private final Thread owner = Thread.currentThread();
    private Document pointer;
    private Document theme;

    private record Document(File file, byte[] bytes) {

        private boolean current() {
            return PortalMapImages.sameFile(file.toPath(), bytes);
        }
    }

    private record Selection(Document pointer, Document theme, String name) {}

    private PortalMapTheme() {}

    /*
     * Observe the native default lookup. A malformed document or fallback preset cannot certify a selection.
     */
    public static boolean begin() {
        if (reading != null || !PortalConfig.prepareDimensions || !PortalConfig.seamlessTravel) return false;
        var client = Minecraft.getMinecraft();
        if (client == null || !client.func_152345_ab()) return false;
        reading = new PortalMapTheme();
        return true;
    }

    public static void end() {
        reading = null;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static void read(File file, Charset charset, String text) {
        var current = reading;
        if (current == null || current.owner != Thread.currentThread()
            || file == null
            || text == null
            || text.length() > 32768
            || !StandardCharsets.UTF_8.equals(charset)) return;
        var document = new Document(file, text.getBytes(StandardCharsets.UTF_8));
        if (file.getName()
            .equals(ThemeFileHandler.DEFAULT_THEME_FILE)) current.pointer = document;
        else current.theme = document;
    }

    public static void loaded(File file, String name) {
        var current = reading;
        if (current == null || current.owner != Thread.currentThread()
            || current.pointer == null
            || current.theme == null
            || !current.theme.file.equals(file)
            || name == null) return;
        selected = new Selection(current.pointer, current.theme, name);
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    protected static boolean selected(File root, String name) {
        var known = selected;
        return known != null && known.name.equals(name)
            && known.pointer.file.equals(new File(root, ThemeFileHandler.DEFAULT_THEME_FILE))
            && known.pointer.current()
            && known.theme.current()
            && listed(root, known.theme.file);
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    protected static boolean listed(File root, File file) {
        var directory = file.getParentFile();
        if (directory == null || !root.equals(directory.getParentFile())
            || directory.getName()
                .equals(".")
            || directory.getName()
                .equals("..")
            || !file.getName()
                .endsWith(ThemeFileHandler.THEME_FILE_SUFFIX))
            return false;
        var files = directory.list();
        if (files == null) return false;
        for (String item : files) if (item.equals(file.getName())) return true;
        return false;
    }

    protected static void clear() {
        reading = null;
        selected = null;
    }
}
