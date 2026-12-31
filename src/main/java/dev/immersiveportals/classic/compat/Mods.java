package dev.immersiveportals.classic.compat;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;

import org.jetbrains.annotations.NotNull;

import com.gtnewhorizon.gtnhlib.util.data.IMod;
import com.gtnewhorizon.gtnhmixins.builders.ITargetMod;
import com.gtnewhorizon.gtnhmixins.builders.TargetModBuilder;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.versioning.ComparableVersion;

public enum Mods implements IMod, ITargetMod {

    AppliedEnergistics(Id.AE2),
    Angelica(Id.ANGELICA, "com.gtnewhorizons.angelica.loading.AngelicaTweaker"),
    Lwjgl3ify(Id.LWJGL3IFY),
    Roxy(Id.ROXY, "net.rasanovum.roxy.legacy.loader.RoxyCorePlugin"),
    Voxy(Id.VOXY),
    JourneyMap(Id.JOURNEY_MAP),
    Waystones(Id.WAYSTONES),
    Waila(Id.WAILA),
    WailaPlugins(Id.WAILA_PLUGINS),
    GuideNH(Id.GUIDE_NH),
    NotEnoughItems(Id.NEI),
    CodeChickenCore(Id.CODE_CHICKEN_CORE),
    ForgeMultipart(Id.FORGE_MULTIPART),
    OpenComputers(Id.OPEN_COMPUTERS),
    BuildCraftCore(Id.BUILD_CRAFT_CORE),
    BuildCraftFactory(Id.BUILD_CRAFT_FACTORY),
    BuildCraftBuilders(Id.BUILD_CRAFT_BUILDERS),
    BuildCraftTransport(Id.BUILD_CRAFT_TRANSPORT),
    Forestry(Id.FORESTRY),
    EtFuturum(Id.ET_FUTURUM),
    StevesCarts(Id.STEVES_CARTS),
    MalisisDoors(Id.MALISIS_DOORS),
    Galacticraft(Id.GALACTICRAFT),
    GalacticraftPlanets(Id.GALACTICRAFT_PLANETS),
    Railcraft(Id.RAILCRAFT),
    NetherPortalFix(Id.NETHER_PORTAL_FIX),
    ServerUtilities(Id.SERVER_UTILITIES),
    GregTech(Id.GREG_TECH),
    StructureLib(Id.STRUCTURE_LIB),
    EnderIO(Id.ENDER_IO),
    EnderCore(Id.ENDER_CORE),
    CoFHCore(Id.COFH_CORE),
    ExtraUtilities(Id.EXTRA_UTILITIES),
    IronChest(Id.IRON_CHEST),
    Jabba(Id.JABBA),
    StorageDrawers(Id.STORAGE_DRAWERS),
    ModularUI(Id.LEGACY_MODULAR_UI),
    ModularUI2(Id.MODULAR_UI),
    Hodgepodge(Id.HODGEPODGE),
    HydroEnergy(Id.HYDRO_ENERGY),
    Chunker(Id.CHUNKER),
    EndlessIDs(Id.ENDLESS_IDS),
    Palettized(Id.PALETTIZED),
    LiquidLogged(Id.LIQUID_LOGGED),
    Supernova(Id.SUPERNOVA),
    Lumi(Id.LUMI),
    RPLE(Id.RPLE),
    GTPlusPlus(Id.GT_PLUS_PLUS),
    BloodArsenal(Id.BLOOD_ARSENAL),
    HardcoreEnderExpansion(Id.HARDCORE_ENDER_EXPANSION),
    IndustrialCraft(Id.INDUSTRIAL_CRAFT),
    Botania(Id.BOTANIA),
    Mantle(Id.MANTLE),
    TinkersConstruct(Id.TINKERS_CONSTRUCT),
    IguanaTweaksTConstruct(Id.IGUANA_TWEAKS_TCONSTRUCT),
    Avaritia(Id.AVARITIA),
    ReAvaritia(Id.REAVARITIA),
    Baubles(Id.BAUBLES),
    MagicBees(Id.MAGIC_BEES),
    BinnieCore(Id.BINNIE_CORE),
    BloodMagic(Id.BLOOD_MAGIC),
    DraconicEvolution(Id.DRACONIC_EVOLUTION),
    AE2FC(Id.AE2FC),
    WirelessCraftingTerminal(Id.WIRELESS_CRAFTING_TERMINAL),
    SGCraft(Id.SGCRAFT),
    PowerToolClassic(Id.POWER_TOOL_CLASSIC),
    GTNotLeisure(Id.GTNL);

    public static class Id {

        public static final String AE2 = "appliedenergistics2";
        public static final String ANGELICA = "angelica";
        public static final String LWJGL3IFY = "lwjgl3ify";
        public static final String ROXY = "roxy";
        public static final String VOXY = "voxy";
        public static final String JOURNEY_MAP = "journeymap";
        public static final String WAYSTONES = "waystones";
        public static final String WAILA = "Waila";
        public static final String WAILA_PLUGINS = "wailaplugins";
        public static final String GUIDE_NH = "guidenh";
        public static final String NEI = "NotEnoughItems";
        public static final String CODE_CHICKEN_CORE = "CodeChickenCore";
        public static final String FORGE_MULTIPART = "ForgeMultipart";
        public static final String OPEN_COMPUTERS = "OpenComputers";
        public static final String BUILD_CRAFT_CORE = "BuildCraft|Core";
        public static final String BUILD_CRAFT_FACTORY = "BuildCraft|Factory";
        public static final String BUILD_CRAFT_BUILDERS = "BuildCraft|Builders";
        public static final String BUILD_CRAFT_TRANSPORT = "BuildCraft|Transport";
        public static final String FORESTRY = "Forestry";
        public static final String ET_FUTURUM = "etfuturum";
        public static final String STEVES_CARTS = "StevesCarts";
        public static final String MALISIS_DOORS = "malisisdoors";
        public static final String GALACTICRAFT = "GalacticraftCore";
        public static final String GALACTICRAFT_PLANETS = "GalacticraftMars";
        public static final String RAILCRAFT = "Railcraft";
        public static final String NETHER_PORTAL_FIX = "netherportalfix";
        public static final String SERVER_UTILITIES = "serverutilities";
        public static final String GREG_TECH = "gregtech";
        public static final String STRUCTURE_LIB = "structurelib";
        public static final String ENDER_IO = "EnderIO";
        public static final String ENDER_CORE = "endercore";
        public static final String COFH_CORE = "CoFHCore";
        public static final String EXTRA_UTILITIES = "ExtraUtilities";
        public static final String IRON_CHEST = "IronChest";
        public static final String JABBA = "JABBA";
        public static final String STORAGE_DRAWERS = "StorageDrawers";
        public static final String LEGACY_MODULAR_UI = "modularui";
        public static final String MODULAR_UI = "modularui2";
        public static final String HODGEPODGE = "hodgepodge";
        public static final String HYDRO_ENERGY = "hydroenergy";
        public static final String CHUNKER = "chunker";
        public static final String ENDLESS_IDS = "endlessids";
        public static final String PALETTIZED = "palettized";
        public static final String LIQUID_LOGGED = "liquidlogged";
        public static final String SUPERNOVA = "supernova";
        public static final String LUMI = "lumi";
        public static final String RPLE = "rple";
        public static final String GT_PLUS_PLUS = "miscutils";
        public static final String BLOOD_ARSENAL = "BloodArsenal";
        public static final String HARDCORE_ENDER_EXPANSION = "HardcoreEnderExpansion";
        public static final String INDUSTRIAL_CRAFT = "IC2";
        public static final String BOTANIA = "Botania";
        public static final String MANTLE = "Mantle";
        public static final String TINKERS_CONSTRUCT = "TConstruct";
        public static final String IGUANA_TWEAKS_TCONSTRUCT = "IguanaTweaksTConstruct";
        public static final String AVARITIA = "Avaritia";
        public static final String REAVARITIA = "reavaritia";
        public static final String BAUBLES = "Baubles";
        public static final String MAGIC_BEES = "MagicBees";
        public static final String BINNIE_CORE = "BinnieCore";
        public static final String BLOOD_MAGIC = "AWWayofTime";
        public static final String DRACONIC_EVOLUTION = "DraconicEvolution";
        public static final String AE2FC = "ae2fc";
        public static final String WIRELESS_CRAFTING_TERMINAL = "ae2wct";
        public static final String SGCRAFT = "SGCraft";
        public static final String POWER_TOOL_CLASSIC = "powertoolclassic";
        public static final String GTNL = "sciencenotleisure";

        private Id() {}
    }

    private record Detected(ModContainer container, String version, ComparableVersion comparable) {}

    private static final Map<String, ComparableVersion> VERSIONS = new ConcurrentHashMap<>();
    private static final Detected ABSENT = new Detected(null, null, null);
    private static volatile Boolean enderMenus;
    private volatile Detected detected;
    private final String modid;
    private final TargetModBuilder targetBuilder;

    Mods(String modid) {
        this.modid = modid;
        this.targetBuilder = new TargetModBuilder().setModId(modid);
    }

    Mods(String modid, String coreMod) {
        this(modid);
        targetBuilder.setCoreModClass(coreMod);
    }

    /** Forge has finished selecting enabled mods by pre-initialization. Earlier mixin queries stay live. */
    public static void resolveVersions() {
        var index = Loader.instance()
            .getIndexedModList();
        for (var mod : values()) {
            var container = Loader.isModLoaded(mod.modid) ? index.get(mod.modid) : null;
            if (container == null) {
                mod.detected = ABSENT;
                continue;
            }
            String version = container.getVersion();
            mod.detected = new Detected(container, version, version == null ? null : new ComparableVersion(version));
        }
        enderMenus = supportsEnderMenus();
    }

    public ModContainer container() {
        var current = detected;
        if (current != null) return current.container();
        return isModLoaded() ? Loader.instance()
            .getIndexedModList()
            .get(modid) : null;
    }

    public boolean isVersion(String version) {
        var current = detected;
        if (current != null) return version.equals(current.version());
        var mod = container();
        return mod != null && version.equals(mod.getVersion());
    }

    public boolean atLeast(String version) {
        return between(version, null);
    }

    private boolean between(String first, String last) {
        var current = detected;
        ComparableVersion installed;
        if (current == null) {
            var mod = container();
            if (mod == null || mod.getVersion() == null) return false;
            installed = new ComparableVersion(mod.getVersion());
        } else {
            installed = current.comparable();
        }
        return installed != null && installed.compareTo(VERSIONS.computeIfAbsent(first, ComparableVersion::new)) >= 0
            && (last == null || installed.compareTo(VERSIONS.computeIfAbsent(last, ComparableVersion::new)) <= 0);
    }

    public static boolean tinkersTools() {
        return TinkersConstruct.between("1.14.124-GTNH", "1.14.126-GTNH");
    }

    public static boolean waystones() {
        return Waystones.atLeast("1.0.16") && "Waystones-X".equals(
            Waystones.container()
                .getName());
    }

    public static boolean craftingStationMenus() {
        return TinkersConstruct.isVersion("1.14.124-GTNH") && Mantle.isVersion("0.5.4");
    }

    public static boolean multipart() {
        return ForgeMultipart.atLeast("1.7.0") && !ForgeMultipart.atLeast("2.0.0") && CodeChickenCore.isModLoaded();
    }

    public static boolean avaritiaTools() {
        return Avaritia.isVersion("1.100");
    }

    public static boolean sgPortals() {
        return SGCraft.isVersion("1.4.15-GTNH") || SGCraft.isVersion("1.5.0-GTNH");
    }

    public static boolean gtnlPortals() {
        return GTNotLeisure.atLeast("0.2.8");
    }

    public static boolean angelicaRenderer() {
        return Angelica.isVersion("2.2.46");
    }

    public static boolean neiClient() {
        return NotEnoughItems.isVersion("2.8.175-GTNH") || NotEnoughItems.isVersion("2.8.176-GTNH");
    }

    /**
     * FFP warms up before Forge builds its mod list. Match both class variants shipped by Angelica 2.2.46.
     */
    public static boolean angelicaFfp() {
        return Ffp.SUPPORTED;
    }

    private static class Ffp {

        private static final boolean SUPPORTED = ffpClass("ShaderManager", 0x4A5F8703L, 0xFF068A5BL)
            && ffpClass("FragmentShaderGenerator", 0x4A0498EEL, 0xAF2B2A3EL);
    }

    private static boolean ffpClass(String type, long base, long modern) {
        try (var bytes = Mods.class.getResourceAsStream("/com/gtnewhorizons/angelica/glsm/ffp/" + type + ".class")) {
            if (bytes == null) return false;
            var crc = new CRC32();
            crc.update(bytes.readAllBytes());
            return crc.getValue() == base || crc.getValue() == modern;
        } catch (IOException unavailable) {
            return false;
        }
    }

    public static boolean roxyTerrain() {
        return Roxy.isVersion("gtnh-1.7.10-0.5.1-alpha") && Voxy.isVersion("0.2.21-beta");
    }

    public static boolean hodgepodgeScheduler() {
        return Hodgepodge.atLeast("2.7.105");
    }

    public static boolean journeyMapMonitor() {
        return JourneyMap.isVersion("5.2.23");
    }

    public static boolean etFuturumBlocks() {
        return EtFuturum.between("2.6.66-GTNH", "2.6.68-GTNH");
    }

    public static boolean aeSupported() {
        return AppliedEnergistics.between("rv3-beta-1104-GTNH", "rv3-beta-1109-GTNH");
    }

    public static boolean serverClaims() {
        return ServerUtilities.atLeast("2.2.25");
    }

    public static boolean wailaTargets() {
        return Waila.atLeast("1.19.35") && (!Waila.atLeast("1.20.0") || Waila.atLeast("1.20.1"));
    }

    public static boolean barrels() {
        return Jabba.between("1.5.25", "1.6.1");
    }

    public static boolean drawers() {
        return StorageDrawers.isVersion("2.2.31-GTNH");
    }

    public static boolean buildCraftMenus() {
        return BuildCraftCore.between("7.1.63", "7.1.66");
    }

    public static boolean forestryMenus() {
        return Forestry.between("4.11.39", "4.11.42");
    }

    public static boolean enderMenus() {
        var supported = enderMenus;
        return supported != null ? supported : supportsEnderMenus();
    }

    private static boolean supportsEnderMenus() {
        return EnderIO.between("2.10.55", "2.10.56") && EnderCore.isVersion("0.5.15");
    }

    public static boolean gtStructures() {
        return GregTech.atLeast("5.09.52.591") && StructureLib.atLeast("1.4.24");
    }

    public static boolean gtCoils() {
        return gtStructures() && GregTech.atLeast("5.09.54.226");
    }

    public static boolean modularDistance() {
        return ModularUI2.atLeast("2.2.10-1.7.10");
    }

    public static boolean gtFluidOutputs() {
        return GregTech.atLeast("5.09.52.116");
    }

    public static boolean gtItemOutputs() {
        return GregTech.atLeast("5.09.52.105");
    }

    public static boolean gtMachines() {
        return GregTech.atLeast("5.09.51.198");
    }

    public static boolean flaskMenus() {
        return GTPlusPlus.isVersion("5.09.54.277") && GregTech.isVersion("5.09.54.277");
    }

    public static boolean loaderMenus() {
        return Galacticraft.isVersion("3.4.39-GTNH");
    }

    public static boolean astroDockMenus() {
        return loaderMenus() && GalacticraftPlanets.isVersion("3.4.39-GTNH");
    }

    public static boolean railcraftMenus() {
        return Railcraft.isVersion("9.17.37");
    }

    public static boolean draconicMenus() {
        return DraconicEvolution.isVersion("1.5.37-GTNH");
    }

    public static boolean reactorMenus() {
        return DraconicEvolution.between("1.5.36-GTNH", "1.5.37-GTNH");
    }

    public static boolean legacyTileMenus() {
        return ModularUI.isVersion("1.3.4");
    }

    public static boolean legacyMachineMenus() {
        return legacyTileMenus() && machineMenus() && GregTech.isVersion("5.09.54.277");
    }

    public static boolean machineCoverMenus() {
        return GregTech.isVersion("5.09.54.277")
            && (ModularUI2.isVersion("2.3.96-1.7.10") || ModularUI2.isVersion("2.3.97-1.7.10"));
    }

    public static boolean machineMenus() {
        return gtMachines() && modularMenus();
    }

    public static boolean modularMenus() {
        return ModularUI2.atLeast("2.3.55-1.7.10");
    }

    @NotNull
    @Override
    public TargetModBuilder getBuilder() {
        return targetBuilder;
    }

    @Override
    public boolean isModLoaded() {
        var current = detected;
        return current == null ? Loader.isModLoaded(modid) : current.container() != null;
    }

    @Override
    public String getID() {
        return modid;
    }

    @Override
    public String getResourceLocation() {
        return modid;
    }
}
