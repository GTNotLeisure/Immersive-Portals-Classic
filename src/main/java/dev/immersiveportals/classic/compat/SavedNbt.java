package dev.immersiveportals.classic.compat;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;

import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;

public class SavedNbt {

    private static final int LIMIT = 128 * 1024;
    private final byte[] compressed;
    private final byte[] serialized;
    private final byte[] scratch;

    private SavedNbt(byte[] compressed, byte[] serialized) {
        this.compressed = compressed;
        this.serialized = serialized;
        scratch = new byte[Math.max(compressed.length, serialized.length)];
    }

    public static SavedNbt capture(File file) {
        try {
            long size = file.length();
            if (size <= 0 || size > LIMIT || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
                return null;
            var compressed = new byte[(int) size];
            try (var input = new FileInputStream(file)) {
                if (input.readNBytes(compressed, 0, compressed.length) != compressed.length || input.read() != -1)
                    return null;
            }
            try (var input = new GZIPInputStream(new ByteArrayInputStream(compressed), 8192)) {
                var serialized = input.readNBytes(LIMIT + 1);
                if (serialized.length == 0 || serialized.length > LIMIT) return null;
                return new SavedNbt(compressed, serialized);
            }
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
    }

    public boolean unchanged(NBTTagCompound tag, File file) {
        try {
            if (file.length() != compressed.length || !file.canWrite()
                || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) return false;
            var data = Unpooled.wrappedBuffer(scratch)
                .clear();
            try {
                CompressedStreamTools.write(tag, new ByteBufOutputStream(data));
                if (!Arrays.equals(serialized, 0, serialized.length, scratch, 0, data.writerIndex())) return false;
            } finally {
                data.release();
            }
            try (var input = new FileInputStream(file)) {
                return input.readNBytes(scratch, 0, compressed.length) == compressed.length && input.read() == -1
                    && Arrays.equals(compressed, 0, compressed.length, scratch, 0, compressed.length);
            }
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }
}
