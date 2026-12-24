package dev.immersiveportals.classic.mixins.late;

import java.util.Arrays;

import net.minecraftforge.event.world.WorldEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.PortalHandoff;
import gregtech.common.pollution.BlockMatcher;

@Mixin(value = BlockMatcher.class, remap = false)
public abstract class MixinPortalGTColors {

    @Unique
    private Object[] ipclassic$rules;

    @Inject(method = "handleWorldLoad", at = @At("HEAD"), cancellable = true)
    private void ipclassic$keepColors(WorldEvent.Load event, CallbackInfo ci) {
        if (ipclassic$rules != null && PortalHandoff.reusesRegistries(event.world)
            && Arrays.equals(ipclassic$rules, ipclassic$captureRules((BlockMatcher) (Object) this))) ci.cancel();
    }

    @Inject(method = "updateBlockIDs", at = @At("RETURN"))
    private void ipclassic$rememberRules(CallbackInfo ci) {
        ipclassic$rules = ipclassic$captureRules((BlockMatcher) (Object) this);
    }

    /*
     * A block may match several classes. GT uses the first match, so a change of order also invalidates the cache.
     */
    @Unique
    private static Object[] ipclassic$captureRules(BlockMatcher matcher) {
        var rules = new Object[matcher.blackList.size() + 1 + matcher.whiteList.size() * 2];
        int index = 0;
        for (var excluded : matcher.blackList) rules[index++] = excluded;
        index++;
        for (var type : matcher.whiteList.keySet()) {
            rules[index++] = type;
            rules[index++] = matcher.whiteList.get(type);
        }
        return rules;
    }
}
