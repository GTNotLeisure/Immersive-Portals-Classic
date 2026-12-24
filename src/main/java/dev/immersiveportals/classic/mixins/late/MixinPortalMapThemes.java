package dev.immersiveportals.classic.mixins.late;

import java.io.File;
import java.nio.charset.Charset;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.google.gson.Gson;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapSettings;
import dev.immersiveportals.classic.compat.PortalMapTheme;
import journeymap.client.io.ThemeFileHandler;
import journeymap.client.ui.theme.Theme;

@Mixin(value = ThemeFileHandler.class, remap = false)
public abstract class MixinPortalMapThemes {

    @WrapMethod(method = "getDefaultTheme")
    private static Theme ipclassic$defaultTheme(Operation<Theme> original) {
        if (!PortalMapTheme.begin()) return original.call();
        try {
            return original.call();
        } finally {
            PortalMapTheme.end();
        }
    }

    @WrapOperation(
        method = { "loadDefaultPointer", "loadThemeFromFile" },
        at = @At(
            value = "INVOKE",
            target = "Lcom/google/common/io/Files;toString(Ljava/io/File;Ljava/nio/charset/Charset;)Ljava/lang/String;"),
        require = 0)
    private static String ipclassic$themeText(File file, Charset charset, Operation<String> original) {
        String text = original.call(file, charset);
        PortalMapTheme.read(file, charset, text);
        return text;
    }

    @WrapOperation(
        method = { "getThemes", "getDefaultTheme" },
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/io/ThemeFileHandler;loadThemeFromFile(Ljava/io/File;Z)Ljourneymap/client/ui/theme/Theme;"),
        require = 0)
    private static Theme ipclassic$scanned(File file, boolean create, Operation<Theme> original) {
        var result = create || !PortalMapSettings.active() ? original.call(file, create)
            : PortalMapSettings.scanned(file, () -> original.call(file, false));
        if (result != null) PortalMapTheme.loaded(file, result.name);
        return result;
    }

    @WrapOperation(
        method = "loadThemeFromFile",
        at = @At(
            value = "INVOKE",
            target = "Lcom/google/gson/Gson;fromJson(Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;"),
        require = 0)
    private static Object ipclassic$themeName(Gson codec, String json, Class<?> type, Operation<Object> original) {
        if (type != Theme.class || json == null || json.length() > 32768) return original.call(codec, json, type);
        if (PortalMapSettings.active()) {
            var known = PortalMapSettings.theme(json);
            if (known != null) return known;
        } else if (!PortalMapSettings.scanningThemes()) return original.call(codec, json, type);
        var theme = original.call(codec, json, type);
        if (theme instanceof Theme loaded) PortalMapSettings.remember(json, loaded);
        return theme;
    }
}
