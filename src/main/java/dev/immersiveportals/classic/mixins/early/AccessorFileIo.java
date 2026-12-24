package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.world.storage.IThreadedFileIO;
import net.minecraft.world.storage.ThreadedFileIOBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ThreadedFileIOBase.class)
public interface AccessorFileIo {

    @Accessor("threadedIOQueue")
    public List<IThreadedFileIO> ipclassic$queue();
}
