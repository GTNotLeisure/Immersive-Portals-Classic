package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.Optional;

public class ControllerMenus {

    @FunctionalInterface
    public interface Factory {

        FmlMenu create(ModContainer mod, int gui, TileEntity part, TileEntity controller);
    }

    private record Binding(Predicate<TileEntity> accepts, Factory factory) {}

    private static final Map<Object, List<Binding>> BY_MOD = new IdentityHashMap<>();

    private ControllerMenus() {}

    public static void register(ModContainer mod, Predicate<TileEntity> accepts, Factory factory) {
        BY_MOD.computeIfAbsent(mod.getMod(), key -> new ArrayList<>())
            .add(new Binding(accepts, factory));
    }

    protected static Factory find(Object mod, TileEntity tile) {
        var candidates = BY_MOD.get(mod);
        if (candidates == null || tile == null) return null;
        for (var candidate : candidates) {
            if (candidate.accepts()
                .test(tile)) return candidate.factory();
        }
        return null;
    }

    protected static void install() {
        if (Mods.railcraftMenus()) railcraft();
        if (Mods.loaderMenus()) solar();
        if (Mods.astroDockMenus()) mining();
        if (Mods.reactorMenus()) reactor();
    }

    @Optional.Method(modid = Mods.Id.RAILCRAFT)
    private static void railcraft() {
        register(Mods.Railcraft.container(), RailcraftMenu::multiblock, RailcraftMenu::forMenu);
    }

    @Optional.Method(modid = Mods.Id.GALACTICRAFT_PLANETS)
    private static void mining() {
        register(Mods.GalacticraftPlanets.container(), AstroDockMenu::multiblock, AstroDockMenu::forMenu);
        register(Mods.GalacticraftPlanets.container(), TelepadMenu::multiblock, TelepadMenu::forMenu);
    }

    @Optional.Method(modid = Mods.Id.GALACTICRAFT)
    private static void solar() {
        register(Mods.Galacticraft.container(), SolarMenu::multiblock, SolarMenu::forMenu);
    }

    @Optional.Method(modid = Mods.Id.DRACONIC_EVOLUTION)
    private static void reactor() {
        register(Mods.DraconicEvolution.container(), ReactorMenu::multiblock, ReactorMenu::forMenu);
    }
}
