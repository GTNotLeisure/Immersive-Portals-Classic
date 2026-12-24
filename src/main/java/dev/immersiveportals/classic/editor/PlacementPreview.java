package dev.immersiveportals.classic.editor;

import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.world.World;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.editor.WandGeometry.Opening;

@SideOnly(Side.CLIENT)
public class PlacementPreview {

    private final Cache target = new Cache();

    private static class Cache {

        private WeakReference<World> world = new WeakReference<>(null);
        private int tick;
        private Opening opening;
        private UUID replacing;
        private PlacementSpace space;

        private PlacementSpace check(Minecraft mc, Opening candidate, UUID ignored) {
            if (candidate == null || !candidate.valid()) return null;
            if (world.get() == mc.theWorld && tick == mc.thePlayer.ticksExisted
                && candidate.equals(opening)
                && Objects.equals(ignored, replacing)) return space;
            if (world.get() != mc.theWorld) world = new WeakReference<>(mc.theWorld);
            tick = mc.thePlayer.ticksExisted;
            opening = candidate;
            replacing = ignored;
            double radius = Math.hypot(candidate.width(), candidate.height()) * .5 + PlacementSpace.DEPTH;
            var nearby = ClientPortals.nearby(
                mc.thePlayer.dimension,
                candidate.frame()
                    .origin(),
                radius);
            space = PlacementSpace.inspect(mc.theWorld, candidate, nearby, ignored);
            return space;
        }
    }

    public PlacementSpace check(Minecraft mc, Opening candidate, UUID ignored) {
        return target.check(mc, candidate, ignored);
    }

    public PlacementSpace check(Minecraft mc, WandPreview wand) {
        var state = wand.state();
        if (wand.target() != null && state.selection() == null) return null;
        UUID ignore = state.move() != null ? state.move()
            .id()
            : state.mode() == WandState.Mode.DRAG && state.selection() != null ? state.selection()
                .id() : null;
        return check(mc, wand.preview(), ignore);
    }

    public static String status(PlacementSpace space) {
        if (space == null) return "";
        if (!space.obstructions()
            .isEmpty())
            return EditorStyle.text(
                "space.blocks",
                space.obstructions()
                    .size());
        if (space.overlap()) return EditorStyle.text("space.overlap");
        if (space.unknown()) return EditorStyle.text("space.unchecked");
        return EditorStyle.text("space.clear");
    }
}
