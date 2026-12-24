package dev.immersiveportals.classic.mixins.late;

import java.lang.reflect.Field;
import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapSettings;
import journeymap.client.io.IconSetFileHandler.IconSetStringListProvider;
import journeymap.client.io.ThemeFileHandler.ThemeStringListProvider;
import journeymap.client.properties.CoreProperties;
import journeymap.client.properties.PropertiesBase;
import journeymap.client.properties.config.Config;
import journeymap.client.properties.config.ConfigValidation;
import journeymap.client.ui.option.StringListProvider;

@Mixin(value = ConfigValidation.class, remap = false)
public abstract class MixinPortalMapValidation {

    @WrapOperation(
        method = "validateConfigs(Ljava/lang/Class;Ljourneymap/client/properties/PropertiesBase;)Z",
        at = @At(value = "INVOKE", target = "Ljava/lang/Class;getDeclaredFields()[Ljava/lang/reflect/Field;"),
        require = 0)
    private static Field[] ipclassic$declarations(Class<?> owner, Operation<Field[]> original) {
        return PortalMapSettings.declarations(owner, () -> original.call(owner));
    }

    @WrapOperation(
        method = "validateConfigs(Ljava/lang/Class;Ljourneymap/client/properties/PropertiesBase;)Z",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/properties/config/ConfigValidation;validateString(Ljourneymap/client/properties/config/Config;Ljava/lang/reflect/Field;Ljourneymap/client/properties/PropertiesBase;)Z"),
        require = 0)
    private static boolean ipclassic$validateTheme(Config config, Field field, PropertiesBase settings,
        Operation<Boolean> original) {
        if (settings.getClass() == CoreProperties.class && field.getDeclaringClass() == CoreProperties.class
            && field.getName()
                .equals("themeName")
            && config.stringListProvider() == ThemeStringListProvider.class
            && PortalMapSettings.selectedDefault((CoreProperties) settings)) return false;
        return original.call(config, field, settings);
    }

    @WrapOperation(
        method = "validateString",
        at = @At(
            value = "INVOKE",
            target = "Ljourneymap/client/ui/option/StringListProvider;getStrings()Ljava/util/List;"),
        require = 0)
    private static List<String> ipclassic$choices(StringListProvider provider, Operation<List<String>> original) {
        var type = provider.getClass();
        if (type != ThemeStringListProvider.class
            && (type != IconSetStringListProvider.class || !PortalMapSettings.active())) return original.call(provider);
        return PortalMapSettings.choices(type, () -> original.call(provider));
    }
}
