package dev.immersiveportals.classic.compat;

import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;

import com.google.gson.Gson;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.config.PortalConfig;
import journeymap.client.Constants;
import journeymap.client.io.FileHandler;
import journeymap.client.io.IconSetFileHandler.IconSetStringListProvider;
import journeymap.client.io.ThemeFileHandler;
import journeymap.client.io.ThemeFileHandler.ThemeStringListProvider;
import journeymap.client.properties.CoreProperties;
import journeymap.client.properties.PropertiesBase;
import journeymap.client.ui.theme.Theme;

public class PortalMapSettings {

    private static final int LIMIT = 16;
    private static final Map<String, Theme> THEMES = new LinkedHashMap<>();
    private static final Map<Class<?>, List<String>> CHOICES = new HashMap<>(4);
    private static final Map<File, Theme> SCANNED = new HashMap<>();
    /*
     * The validator only reads this metadata. Keep it across world changes without holding any child loaders.
     */
    private static final Map<Class<?>, Field[]> DECLARED = new HashMap<>();
    private static final Map<Class<?>, Field[]> ENCODING_FIELDS = new HashMap<>();
    private static File configDirectory;
    private static boolean directoryResolved;
    private static boolean reading;
    private static volatile Thread themeScan;
    private static Gson codec;
    private static ModList prepared;
    private static Checked unchanged;

    private PortalMapSettings() {}

    public static boolean begin() {
        if (reading || !PortalMapTiles.active()) return false;
        CHOICES.clear();
        reading = true;
        return true;
    }

    public static void end() {
        SCANNED.clear();
        configDirectory = null;
        directoryResolved = false;
        unchanged = null;
        reading = false;
    }

    protected static void finish() {
        CHOICES.clear();
    }

    public static boolean active() {
        return reading && PortalMapTiles.active();
    }

    /**
     * Cache missing directories but check each file for readability.
     */
    public static File directory(Supplier<File> resolve) {
        if (!active()) return resolve.get();
        return directoryResolved ? configDirectory : rememberDirectory(resolve.get());
    }

    private static File rememberDirectory(File directory) {
        if (active()) {
            configDirectory = directory;
            directoryResolved = true;
        }
        return directory;
    }

    /*
     * Reuse parsed annotations while the native validator reads the current settings.
     */
    public static Field[] declarations(Class<?> owner, Supplier<Field[]> scan) {
        if (active()) {
            var known = DECLARED.get(owner);
            if (known != null) return known;
        } else {
            if (!PortalConfig.prepareDimensions || !PortalConfig.seamlessTravel) return scan.get();
            var client = Minecraft.getMinecraft();
            if (client == null || !client.func_152345_ab()) return scan.get();
        }
        var fields = scan.get();
        if (owner.getClassLoader() == PortalMapSettings.class.getClassLoader()
            && (DECLARED.size() < LIMIT || DECLARED.containsKey(owner))) DECLARED.put(owner, fields);
        return fields;
    }

    protected static Field[] declared(Class<?> type) {
        return DECLARED.containsKey(type) ? ENCODING_FIELDS.computeIfAbsent(type, Class::getDeclaredFields) : null;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static Theme scanned(File file, Supplier<Theme> read) {
        if (file == null || !active()) return read.get();
        var theme = SCANNED.get(file);
        if (theme != null) return theme;
        theme = read.get();
        if (theme != null && active() && SCANNED.size() < LIMIT) SCANNED.put(file, theme);
        return theme;
    }

    /*
     * Native validation reads the same directory for both defaults and selected values across several map presets.
     */
    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static List<String> choices(Class<?> provider, Supplier<List<String>> scan) {
        if (!active()) {
            /*
             * WorldData loads the icon names again when the new minimap grid requests the player.
             */
            if (provider == IconSetStringListProvider.class && PortalMapTiles.active()) {
                var names = CHOICES.get(provider);
                return names == null ? scan.get() : names;
            }
            /*
             * Remember the original theme data without sharing the active UI's mutable theme objects.
             */
            if (provider != ThemeStringListProvider.class || themeScan != null
                || !PortalConfig.prepareDimensions
                || !PortalConfig.seamlessTravel) return scan.get();
            var client = Minecraft.getMinecraft();
            if (client == null || !client.func_152345_ab()) return scan.get();
            themeScan = Thread.currentThread();
            try {
                return scan.get();
            } finally {
                themeScan = null;
            }
        }
        var choices = CHOICES.get(provider);
        if (choices != null) return choices;
        choices = scan.get();
        if (choices != null && !choices.isEmpty() && active()) CHOICES.put(provider, choices);
        return choices;
    }

    public static boolean scanningThemes() {
        return themeScan == Thread.currentThread();
    }

    /*
     * A selected default only needs one live theme. Require a file that the native directory scan can find.
     */
    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static boolean selectedDefault(CoreProperties settings) {
        if (!active()) return false;
        try {
            var root = ThemeFileHandler.getThemeIconDir();
            if (PortalMapTheme.selected(root, settings.themeName.get())) return true;
            if (!new File(root, ThemeFileHandler.DEFAULT_THEME_FILE).isFile()) return false;
            var theme = ThemeFileHandler.getDefaultTheme();
            if (theme == null || theme.name == null || !theme.name.equals(settings.themeName.get())) return false;
            for (var entry : SCANNED.entrySet()) {
                if (entry.getValue() != theme) continue;
                if (PortalMapTheme.listed(root, entry.getKey())) return theme.name.equals(settings.themeName.get());
            }
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
        return false;
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static Theme theme(String source) {
        return THEMES.get(source);
    }

    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static void remember(String source, Theme theme) {
        if (THEMES.size() >= LIMIT && !THEMES.containsKey(source)) THEMES.remove(
            THEMES.keySet()
                .iterator()
                .next());
        THEMES.put(source, theme);
    }

    public interface Checked {

        boolean ipclassic$validateSettings();

        void ipclassic$loadedWith(Gson codec);

        Gson ipclassic$serializationCodec();
    }

    public static void confirmUnchanged(Checked current) {
        if (active()) unchanged = current;
    }

    /**
     * Reuse saved settings only when native validation would load the same bytes from the same file.
     */
    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static boolean reuse(PropertiesBase previous, Class<?> type) {
        if (!active() || !(previous instanceof Checked checked) || previous.getClass() != type) return false;
        try {
            if (!previous.isCurrent()) return false;
            var file = previous.getFile();
            if (!file.isFile() || !file.canRead() || !file.canWrite()) return false;
            var directory = directoryResolved ? configDirectory
                : rememberDirectory(FileHandler.getWorldConfigDir(false));
            var name = file.getName();
            var worldFile = new File(directory, name);
            var selected = file.equals(worldFile) || worldFile.canRead() ? worldFile
                : new File(FileHandler.StandardConfigDirectory, name);
            if (!file.equals(selected)) return false;
            unchanged = null;
            if (!previous.save() || unchanged != checked) return false;
            return !checked.ipclassic$validateSettings() || previous.save();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        } finally {
            unchanged = null;
        }
    }

    public static Gson codec(Gson original) {
        if (!PortalMapTiles.active()) return original;
        if (codec == null) codec = original;
        return codec;
    }

    private record Label(String name, String version) {}

    private record ModList(List<ModContainer> source, int activeMods, Label[] labels, String text) {

        /*
         * FML replaces the frozen list when disabling a mod at runtime. A container can still change its own label.
         */
        private boolean current() {
            var loader = Loader.instance();
            if (source != loader.getModList() || labels.length != source.size()
                || activeMods != loader.getActiveModList()
                    .size())
                return false;
            for (int i = 0; i < labels.length; i++) {
                var label = labels[i];
                if (label == null) continue;
                var mod = source.get(i);
                if (!Objects.equals(label.name(), mod.getName()) || !Objects.equals(label.version(), mod.getVersion()))
                    return false;
            }
            return true;
        }
    }

    /**
     * Forge freezes its mod list after loading. Retain the native string, including any custom formatting.
     */
    @Optional.Method(modid = Mods.Id.JOURNEY_MAP)
    public static void prepareModNames() {
        if (prepared != null) return;
        try {
            var loader = Loader.instance();
            var mods = loader.getModList();
            var labels = new Label[mods.size()];
            for (int i = 0; i < labels.length; i++) {
                var mod = mods.get(i);
                if (Loader.isModLoaded(mod.getModId())) labels[i] = new Label(mod.getName(), mod.getVersion());
            }
            prepared = new ModList(
                mods,
                loader.getActiveModList()
                    .size(),
                labels,
                Constants.getModNames());
        } catch (RuntimeException | LinkageError unavailable) {
            prepared = null;
        }
    }

    public static String modNames() {
        if (!PortalMapView.resuming() || prepared == null
            || !Minecraft.getMinecraft()
                .func_152345_ab())
            return null;
        try {
            if (prepared.current()) return prepared.text();
        } catch (RuntimeException | LinkageError unavailable) {
            /**
             * Let the native call handle an unavailable mod container.
             */
        }
        prepared = null;
        return null;
    }

    public static void clear() {
        end();
        finish();
        prepared = null;
        codec = null;
        PortalMapTheme.clear();
        THEMES.clear();
    }
}
