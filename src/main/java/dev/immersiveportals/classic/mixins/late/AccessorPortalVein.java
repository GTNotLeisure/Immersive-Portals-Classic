package dev.immersiveportals.classic.mixins.late;

import java.util.Set;

import net.minecraft.block.Block;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import com.science.gtnl.common.item.items.VeinMiningPickaxe;

import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;

@Mixin(value = VeinMiningPickaxe.class, remap = false)
public interface AccessorPortalVein {

    @Invoker("collectOreNames")
    static Set<String> ipclassic$oreNames(Block block, int metadata) {
        throw new AssertionError();
    }

    @Invoker("matchesOreDictionary")
    static boolean ipclassic$matchesOre(Block block, int metadata, Set<String> names, boolean precise,
        Reference2ReferenceOpenHashMap<Block, Int2BooleanOpenHashMap> cache) {
        throw new AssertionError();
    }
}
