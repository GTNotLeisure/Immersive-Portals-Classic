package dev.immersiveportals.classic.mixins.late;

import java.io.File;
import java.nio.charset.Charset;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.google.gson.Gson;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.compat.PortalMapEncoding;
import dev.immersiveportals.classic.compat.PortalMapImages;
import dev.immersiveportals.classic.compat.PortalMapSettings;
import dev.immersiveportals.classic.compat.PortalMapTiles;
import journeymap.client.properties.PropertiesBase;

@Mixin(value = PropertiesBase.class, remap = false)
public abstract class MixinPortalMapProperties implements PortalMapSettings.Checked {

    @Unique
    private transient Gson ipclassic$reader;

    @Shadow
    protected abstract boolean validate();

    @Override
    public boolean ipclassic$validateSettings() {
        return validate();
    }

    @Override
    public void ipclassic$loadedWith(Gson codec) {
        ipclassic$reader = codec;
    }

    @Override
    public Gson ipclassic$serializationCodec() {
        return ipclassic$reader;
    }

    @WrapOperation(
        method = { "getFile", "isWorldConfig" },
        at = @At(value = "INVOKE", target = "Ljourneymap/client/io/FileHandler;getWorldConfigDir(Z)Ljava/io/File;"),
        require = 0)
    private File ipclassic$configDirectory(boolean fallback, Operation<File> original) {
        if (fallback || !PortalMapSettings.active()) return original.call(fallback);
        return PortalMapSettings.directory(() -> original.call(false));
    }

    @WrapOperation(
        method = "load",
        at = @At(
            value = "INVOKE",
            target = "Lcom/google/gson/Gson;fromJson(Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;"),
        require = 0)
    private Object ipclassic$readConfig(Gson codec, String text, Class<?> type, Operation<Object> original) {
        /*
         * JourneyMap reads on a temporary instance. Keep its initialized adapters with the resulting properties.
         */
        var reader = PortalMapSettings.active() ? PortalMapSettings.codec(codec) : codec;
        var loaded = original.call(reader, text, type);
        if (loaded instanceof PortalMapSettings.Checked checked) checked.ipclassic$loadedWith(reader);
        return loaded;
    }

    @WrapOperation(
        method = "save()Z",
        at = @At(value = "INVOKE", target = "Lcom/google/gson/Gson;toJson(Ljava/lang/Object;)Ljava/lang/String;"),
        require = 0)
    private String ipclassic$serializeConfig(Gson codec, Object value, Operation<String> original) {
        if (!PortalMapTiles.active()) return original.call(codec, value);
        var writer = ipclassic$reader != null ? ipclassic$reader : PortalMapSettings.codec(codec);
        var prepared = value == this ? PortalMapEncoding.text(this, writer) : null;
        return prepared == null ? original.call(writer, value) : prepared;
    }

    /*
     * A changed save previously fell through to reload, which saved the same object a second time.
     */
    @WrapOperation(
        method = "save()Z",
        at = @At(
            value = "INVOKE",
            target = "Lcom/google/common/io/Files;write(Ljava/lang/CharSequence;Ljava/io/File;Ljava/nio/charset/Charset;)V"),
        require = 0)
    private void ipclassic$writeConfig(CharSequence text, File file, Charset charset, Operation<Void> original) {
        if (!PortalMapTiles.active() || !(text instanceof String contents)
            || contents.length() > 65536
            || !file.canWrite()) {
            original.call(text, file, charset);
            return;
        }
        var bytes = contents.getBytes(charset);
        var path = file.toPath();
        if (!PortalMapImages.sameFile(path, bytes)) {
            original.call(text, file, charset);
            if (!PortalMapSettings.active() || !PortalMapImages.sameFile(path, bytes)) return;
        }
        PortalMapSettings.confirmUnchanged(this);
    }
}
