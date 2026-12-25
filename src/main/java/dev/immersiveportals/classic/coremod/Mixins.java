package dev.immersiveportals.classic.coremod;

import org.jetbrains.annotations.NotNull;

import com.gtnewhorizon.gtnhmixins.builders.IMixins;
import com.gtnewhorizon.gtnhmixins.builders.MixinBuilder;

import dev.immersiveportals.classic.compat.ExplosiveEntities;
import dev.immersiveportals.classic.compat.Mods;

public enum Mixins implements IMixins {

    REMOTE_BLOCKS(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalChanges",
            "MixinPortalStructureDamage",
            "MixinPortalWorldParticles",
            "MixinPortalViewDistance",
            "MixinPortalSavedColumns",
            "AccessorPortalTileDescription",
            "AccessorPortalPiston",
            "AccessorPortalWeather",
            "AccessorPortalNibbleArray",
            "MixinPortalBlockEvent",
            "MixinPortalHopper",
            "MixinPortalRedstone",
            "MixinPortalWire",
            "MixinPortalFluid",
            "MixinPortalForgeFluid",
            "MixinPortalCurrent",
            "MixinPortalDispense",
            "MixinPortalDropper",
            "MixinPortalRail",
            "MixinPortalRailPowered")
        .setPhase(Phase.EARLY)),
    TRAVEL(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalFire",
            "MixinPortalEndPortal",
            "MixinPortalTransfer",
            "MixinPortalPosition",
            "MixinPortalUnwatch",
            "MixinPortalPlayerManager",
            "MixinPortalDelivery",
            "MixinPortalActiveChunks",
            "MixinPortalPrecipitation",
            "MixinPortalWeatherTick",
            "MixinPortalRainFire",
            "MixinPortalPistonEvent",
            "MixinPortalPiston",
            "MixinPortalProjectile",
            "MixinPortalPearl",
            "MixinPortalPickup",
            "MixinPortalPickupEvent",
            "MixinPortalPickupGuard",
            "MixinPortalItemJoin",
            "MixinPortalCollectPacket",
            "MixinPortalOrb",
            "MixinPortalOrbSound",
            "MixinPortalFallingBlock",
            "MixinPortalArrow",
            "MixinPortalFireball",
            "MixinPortalThrowable",
            "AccessorPortalEquipment",
            "AccessorPortalLiving",
            "MixinPortalTempt",
            "MixinPortalFollowOwner",
            "MixinPortalFollowParent",
            "MixinPortalLivingDeath",
            "MixinPortalLeash",
            "AccessorPortalBoat",
            "AccessorPortalMinecart",
            "MixinPortalCartAttack",
            "MixinPortalCartCargo",
            "AccessorPortalFurnaceCart",
            "AccessorPortalTntCart",
            "AccessorPortalHopperCart",
            "AccessorPortalPotion",
            "AccessorPortalHorse",
            "MixinPortalTnt",
            "MixinPortalBlastSound",
            "MixinPortalBlastTerrain",
            "MixinPortalTracker",
            "MixinPortalGroupTracking",
            "MixinPortalSeatTracking",
            "MixinPortalLivingGravity",
            "MixinPortalAirGravity",
            "MixinPortalItemGravity",
            "MixinPortalEntityMotion",
            "MixinPortalState")
        .addClientMixins(
            "MixinPortalProjectileView",
            "MixinPortalItemPhase",
            "MixinPortalMinecart",
            "MixinPortalActorMotion",
            "MixinPortalWallPush",
            "MixinPortalWallPlacement")
        .setPhase(Phase.EARLY)),
    ENDER_MAGNET(new MixinBuilder().addCommonMixins("MixinPortalEnderMagnet")
        .addRequiredMod(Mods.EnderIO)
        .addRequiredMod(Mods.EnderCore)
        .setApplyIf(Mods::enderMenus)
        .setPhase(Phase.LATE)),
    TINKERS_HARVEST(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalTinkersHarvest",
            "MixinPortalTinkersArea",
            "MixinPortalTinkersScythe",
            "MixinPortalTinkersModifier")
        .addRequiredMod(Mods.TinkersConstruct)
        .setApplyIf(Mods::tinkersTools)
        .setPhase(Phase.LATE)),
    IGUANA_HARVEST(new MixinBuilder().addCommonMixins("MixinPortalIguanaHarvest")
        .addRequiredMod(Mods.TinkersConstruct)
        .addRequiredMod(Mods.IguanaTweaksTConstruct)
        .setApplyIf(() -> Mods.tinkersTools() && Mods.IguanaTweaksTConstruct.isVersion("2.7.15"))
        .setPhase(Phase.LATE)),
    AVARITIA_HARVEST(new MixinBuilder().addCommonMixins("MixinPortalInfinityHarvest", "MixinPortalInfinityTools")
        .addRequiredMod(Mods.Avaritia)
        .setApplyIf(Mods::avaritiaTools)
        .setPhase(Phase.LATE)),
    AVARITIA_TINKERS(new MixinBuilder().addCommonMixins("MixinPortalInfinityHead")
        .addRequiredMod(Mods.TinkersConstruct)
        .addRequiredMod(Mods.Avaritia)
        .setApplyIf(() -> Mods.tinkersTools() && Mods.avaritiaTools())
        .setPhase(Phase.LATE)),
    GTNL_HARVEST(new MixinBuilder().addCommonMixins("MixinPortalGtnlHarvest", "MixinPortalGtnlTools")
        .addRequiredMod(Mods.GTNotLeisure)
        .addRequiredMod(Mods.ReAvaritia)
        .setApplyIf(() -> Mods.GTNotLeisure.isVersion("0.2.8") && Mods.ReAvaritia.isVersion("1.0.0"))
        .setPhase(Phase.LATE)),
    GTNL_VEINS(new MixinBuilder().addCommonMixins("MixinPortalVeinHarvest", "AccessorPortalVein")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.GTNotLeisure)
        .addRequiredMod(Mods.ReAvaritia)
        .setApplyIf(
            () -> Mods.gtMachines() && Mods.GTNotLeisure.isVersion("0.2.8") && Mods.ReAvaritia.isVersion("1.0.0"))
        .setPhase(Phase.LATE)),
    TINKERS_PROJECTILES(new MixinBuilder().addCommonMixins("MixinPortalTinkersProjectile")
        .addRequiredMod(Mods.TinkersConstruct)
        .setApplyIf(Mods::tinkersTools)
        .setPhase(Phase.LATE)),
    BOTANIA_MAGNET(new MixinBuilder().addCommonMixins("MixinPortalBotaniaMagnet")
        .addRequiredMod(Mods.Botania)
        .setApplyIf(() -> Mods.Botania.isVersion("1.13.44-GTNH"))
        .setPhase(Phase.LATE)),
    BOTANIA_PROJECTILES(new MixinBuilder().addCommonMixins("MixinPortalBotaniaProjectile", "MixinPortalFallingStar")
        .addRequiredMod(Mods.Botania)
        .setApplyIf(() -> Mods.Botania.isVersion("1.13.44-GTNH"))
        .setPhase(Phase.LATE)),
    BEE_MAGNET(new MixinBuilder().addCommonMixins("MixinPortalBeeMagnet")
        .addRequiredMod(Mods.MagicBees)
        .setApplyIf(() -> Mods.MagicBees.isVersion("2.10.15-GTNH"))
        .setPhase(Phase.LATE)),
    BLOOD_MAGNET(new MixinBuilder().addCommonMixins("MixinPortalBloodMagnet")
        .addRequiredMod(Mods.BloodMagic)
        .setApplyIf(() -> Mods.BloodMagic.isVersion("1.9.19"))
        .setPhase(Phase.LATE)),
    DRACONIC_MAGNET(new MixinBuilder().addCommonMixins("MixinPortalDraconicMagnet")
        .addRequiredMod(Mods.DraconicEvolution)
        .setApplyIf(() -> Mods.DraconicEvolution.isVersion("1.5.37-GTNH"))
        .setPhase(Phase.LATE)),
    WIRELESS_MAGNET(new MixinBuilder().addCommonMixins("MixinPortalWirelessMagnet", "MixinPortalAeFluidPackets")
        .addRequiredMod(Mods.AppliedEnergistics)
        .addRequiredMod(Mods.AE2FC)
        .setApplyIf(() -> Mods.aeSupported() && Mods.AE2FC.isVersion("1.6.0-gtnh"))
        .setPhase(Phase.LATE)),
    TERMINAL_MAGNET(new MixinBuilder().addCommonMixins("MixinPortalTerminalMagnet")
        .addRequiredMod(Mods.AppliedEnergistics)
        .addRequiredMod(Mods.WirelessCraftingTerminal)
        .setApplyIf(() -> Mods.aeSupported() && Mods.WirelessCraftingTerminal.isVersion("1.12.17"))
        .setPhase(Phase.LATE)),
    MINING_CHARGES(new MixinBuilder().addCommonMixins("AccessorPortalMiningCharge")
        .addRequiredMod(Mods.GTPlusPlus)
        .setApplyIf(() -> Mods.GTPlusPlus.isVersion(ExplosiveEntities.MINING_VERSION))
        .setPhase(Phase.LATE)),
    BLOOD_TNT(new MixinBuilder().addCommonMixins("AccessorPortalBloodTnt")
        .addRequiredMod(Mods.BloodArsenal)
        .setApplyIf(() -> Mods.BloodArsenal.isVersion(ExplosiveEntities.BLOOD_VERSION))
        .setPhase(Phase.LATE)),
    ENHANCED_TNT(new MixinBuilder().addCommonMixins("AccessorPortalEnhancedTnt")
        .addRequiredMod(Mods.HardcoreEnderExpansion)
        .setApplyIf(() -> Mods.HardcoreEnderExpansion.isVersion(ExplosiveEntities.ENHANCED_VERSION))
        .setPhase(Phase.LATE)),
    INDUSTRIAL_DYNAMITE(new MixinBuilder().addCommonMixins("AccessorPortalDynamite")
        .addRequiredMod(Mods.IndustrialCraft)
        .setApplyIf(() -> Mods.IndustrialCraft.isVersion(ExplosiveEntities.IC2_VERSION))
        .setPhase(Phase.LATE)),
    ARRIVAL_BUDGET(new MixinBuilder().addCommonMixins("MixinPortalChunkBudget", "AccessorPortalChunkSnapshot")
        .addRequiredMod(Mods.Hodgepodge)
        .setApplyIf(Mods::hodgepodgeScheduler)
        .setPhase(Phase.LATE)),
    ARRIVAL_TERRAIN(new MixinBuilder().addCommonMixins("MixinPortalTerrainStep")
        .addRequiredMod(Mods.Chunker)
        .setApplyIf(() -> Mods.Chunker.isVersion("1.1.1-journeymap"))
        .setPhase(Phase.LATE)),
    MULTIPART(new MixinBuilder().addCommonMixins("MixinPortalMultipartUpdates")
        .addRequiredMod(Mods.ForgeMultipart)
        .addRequiredMod(Mods.CodeChickenCore)
        .setApplyIf(Mods::multipart)
        .setPhase(Phase.LATE)),
    NEI_HUD(new MixinBuilder().addClientMixins("MixinPortalNeiHud", "MixinPortalNeiSave", "MixinPortalNeiData")
        .addRequiredMod(Mods.NotEnoughItems)
        .setApplyIf(Mods::neiClient)
        .setPhase(Phase.LATE)),
    TARGET_INFO(new MixinBuilder()
        .addClientMixins(
            "MixinPortalWaila",
            "MixinPortalWailaTrace",
            "MixinPortalWailaTooltip",
            "MixinPortalWailaDecorators")
        .addRequiredMod(Mods.Waila)
        .setApplyIf(Mods::wailaTargets)
        .setPhase(Phase.LATE)),
    CLAIMS(new MixinBuilder().addCommonMixins("MixinPortalClaims")
        .addRequiredMod(Mods.ServerUtilities)
        .setApplyIf(Mods::serverClaims)
        .setPhase(Phase.LATE)),
    TERRAIN_PASS(new MixinBuilder()
        .addClientMixins(
            "AccessorWorldRenderPass",
            "AccessorPortalEntityPass",
            "MixinPortalPlayerPass",
            "MixinPortalPlayerPose",
            "AccessorPortalEntityQueue",
            "MixinPortalActorShadow",
            "AccessorFileIo",
            "AccessorPortalFramebuffer",
            "AccessorPortalLightmap",
            "MixinPortalLightmap",
            "AccessorPortalStars",
            "MixinPortalSky",
            "AccessorPortalEffects",
            "AccessorPortalTessellator",
            "AccessorPortalSectionCount",
            "MixinPortalEffectRenderer",
            "MixinPortalParticleFactory",
            "MixinPortalParticleWorld",
            "MixinPortalWeather",
            "MixinPortalTerrain",
            "MixinPortalChunkCache",
            "MixinPortalSceneLookup",
            "MixinPortalLighting")
        .setPhase(Phase.EARLY)),
    BLOCK_SAFETY(new MixinBuilder().addClientMixins("MixinPortalBlockSafety")
        .addRequiredMod(Mods.Angelica)
        .setPhase(Phase.EARLY)),
    PORTAL_HUD(new MixinBuilder().addClientMixins("MixinPortalHud")
        .addRequiredMod(Mods.Angelica)
        .setPhase(Phase.EARLY)),
    SHADER_PACK(new MixinBuilder()
        .addClientMixins(
            "AccessorPortalPipeline",
            "MixinPortalShaderHandoff",
            "MixinPortalRendererReload",
            "MixinPortalShaderPack",
            "MixinPortalWeatherColumns",
            "MixinPortalWorldInfo",
            "MixinPortalModelView",
            "MixinPortalBiome",
            "MixinPortalEndFlash",
            "MixinPortalSceneUniforms",
            "MixinPortalEyeLight")
        .addRequiredMod(Mods.Angelica)
        .setPhase(Phase.EARLY)),
    CURVE_LEGACY(new MixinBuilder().addClientMixins("MixinPortalLegacyTexture")
        .addExcludedMod(Mods.Angelica)
        .setPhase(Phase.EARLY)),
    CURVE_FFP(new MixinBuilder().addClientMixins("MixinPortalCurveDraw", "MixinPortalCurveFfp")
        .addRequiredMod(Mods.Angelica)
        .setApplyIf(Mods::angelicaFfp)
        .setPhase(Phase.EARLY)),
    SHADERS(new MixinBuilder().addClientMixins("MixinPortalTranslucency")
        .addRequiredMod(Mods.Angelica)
        .setPhase(Phase.LATE)),
    PORTAL_SHADOWS(new MixinBuilder()
        .addClientMixins(
            "AccessorPortalShadows",
            "MixinPortalActorShadows",
            "MixinPortalPlayerVisibility",
            "AccessorPortalSprites",
            "MixinPortalCameraDistance",
            "MixinPortalMaterialTables",
            "MixinPortalCustomTextures",
            "MixinPortalTileLighting",
            "MixinPortalDynamicLights",
            "MixinPortalWorldSlice",
            "MixinPortalSliceStorage",
            "MixinPortalSliceWorker",
            "MixinPortalSliceShutdown",
            "MixinPortalChunkPrograms",
            "MixinPortalStagingBuffer",
            "MixinPortalRegionUploads",
            "MixinPortalEntityMaterials",
            "MixinPortalDepthVersions",
            "MixinPortalPreviousMatrix",
            "MixinPortalPreviousCamera",
            "MixinPortalSmoothedFloat",
            "MixinPortalCurvePrograms")
        .addRequiredMod(Mods.Angelica)
        .setApplyIf(Mods::angelicaRenderer)
        .setPhase(Phase.LATE)),
    ROXY_SHADERS(
        new MixinBuilder().addClientMixins("MixinPortalRoxyFrame", "MixinPortalRoxyDepth", "MixinPortalRoxyModels")
            .addRequiredMod(Mods.Angelica)
            .addRequiredMod(Mods.Roxy)
            .setPhase(Phase.EARLY)),
    ROXY_TERRAIN(new MixinBuilder().addClientMixins("MixinPortalRoxyTerrain", "MixinPortalRoxyObservedModels")
        .addRequiredMod(Mods.Roxy)
        .addRequiredMod(Mods.Voxy)
        .setApplyIf(Mods::roxyTerrain)
        .setPhase(Phase.LATE)),
    MAP_HANDOFF(new MixinBuilder()
        .addClientMixins(
            "MixinPortalMapCache",
            "MixinPortalMapMonitor",
            "MixinPortalMapPreset",
            "MixinPortalMapGrid",
            "MixinPortalMapScale",
            "MixinPortalMapWorld",
            "MixinPortalMapClient",
            "MixinPortalMapColors",
            "MixinPortalMapData",
            "MixinPortalMapImage",
            "MixinPortalMapHolder",
            "MixinPortalMapProperties",
            "MixinPortalMapThemes",
            "MixinPortalMapValidation",
            "MixinPortalMapTexture")
        .addRequiredMod(Mods.JourneyMap)
        .setApplyIf(Mods::journeyMapMonitor)
        .setPhase(Phase.LATE)),
    HYDRO_WEATHER(new MixinBuilder().addCommonMixins("AccessorPortalHydroServer", "MixinPortalHydroRain")
        .addRequiredMod(Mods.HydroEnergy)
        .setApplyIf(() -> Mods.HydroEnergy.isVersion("1.4.26"))
        .setPhase(Phase.LATE)),
    RAIL_TANK_WEATHER(new MixinBuilder().addCommonMixins("MixinPortalRailTankRain")
        .addRequiredMod(Mods.Railcraft)
        .setApplyIf(() -> Mods.Railcraft.atLeast("9.17.34"))
        .setPhase(Phase.LATE)),
    RAIL_TANK_RATE(new MixinBuilder().addClientMixins("MixinPortalRailTankRate")
        .addRequiredMod(Mods.Railcraft)
        .addRequiredMod(Mods.WailaPlugins)
        .setApplyIf(() -> Mods.Railcraft.atLeast("9.17.34") && Mods.WailaPlugins.isVersion("0.7.2"))
        .setPhase(Phase.LATE)),
    QUARRY_WEATHER(new MixinBuilder().addCommonMixins("MixinPortalQuarryRain")
        .addRequiredMod(Mods.BuildCraftBuilders)
        .setApplyIf(() -> Mods.BuildCraftBuilders.atLeast("7.1.64"))
        .setPhase(Phase.LATE)),
    WATER_LIGHTING(new MixinBuilder().addClientMixins("MixinPortalWaterLighting")
        .addRequiredMod(Mods.HydroEnergy)
        .addRequiredMod(Mods.EndlessIDs)
        .setApplyIf(
            () -> Mods.HydroEnergy.isVersion("1.4.26") && Mods.EndlessIDs.isVersion("1.7.4")
                && !Mods.Palettized.isModLoaded()
                && !Mods.LiquidLogged.isModLoaded()
                && !Mods.Supernova.isModLoaded()
                && !Mods.Lumi.isModLoaded()
                && !Mods.RPLE.isModLoaded())
        .setPhase(Phase.LATE)),
    MAP_IMPORT(new MixinBuilder().addClientMixins("MixinPortalMapRead")
        .addRequiredMod(Mods.Chunker)
        .addRequiredMod(Mods.JourneyMap)
        .setApplyIf(() -> Mods.journeyMapMonitor() && Mods.Chunker.isVersion("1.1.1-journeymap"))
        .setPhase(Phase.LATE)),
    BINNIE_HANDOFF(new MixinBuilder().addClientMixins("MixinPortalBinnieLoad")
        .addRequiredMod(Mods.BinnieCore)
        .setApplyIf(() -> Mods.BinnieCore.isVersion("2.6.52"))
        .setPhase(Phase.LATE)),
    MODULAR_UI(new MixinBuilder().addCommonMixins("MixinPortalModularDistance")
        .addRequiredMod(Mods.ModularUI2)
        .setApplyIf(Mods::modularDistance)
        .setPhase(Phase.LATE)),
    MODULAR_MENUS(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalModularSync",
            "MixinPortalModularNetwork",
            "MixinPortalModularOpen",
            "MixinPortalModularFactoryOpen",
            "MixinPortalModularVerify",
            "MixinPortalModularWorld",
            "MixinPortalModularTile",
            "AccessorPortalMachinePanel",
            "MixinPortalMachineLayout")
        .addClientMixins("MixinPortalModularTravel", "MixinPortalModularClientOpen")
        .addRequiredMod(Mods.ModularUI2)
        .setApplyIf(Mods::modularMenus)
        .setPhase(Phase.LATE)),
    GT_WEATHER(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalGTRain",
            "MixinPortalGTLightningRod",
            "MixinPortalGTDrain",
            "MixinPortalGTPollution")
        .addRequiredMod(Mods.GregTech)
        .setApplyIf(() -> Mods.GregTech.atLeast("5.09.52.518"))
        .setPhase(Phase.LATE)),
    GT_ENERGY(new MixinBuilder().addCommonMixins("MixinPortalGTEnergy")
        .addRequiredMod(Mods.GregTech)
        .setApplyIf(Mods::gtMachines)
        .setPhase(Phase.LATE)),
    GT_FLUID_OUTPUTS(new MixinBuilder().addCommonMixins("MixinPortalGTFluidOutput", "MixinPortalGTCokeOven")
        .addRequiredMod(Mods.GregTech)
        .setApplyIf(Mods::gtFluidOutputs)
        .setPhase(Phase.LATE)),
    GT_ITEM_OUTPUTS(new MixinBuilder().addCommonMixins("MixinPortalGTItemOutput")
        .addRequiredMod(Mods.GregTech)
        .setApplyIf(Mods::gtItemOutputs)
        .setPhase(Phase.LATE)),
    GT_PIPE_OUTPUTS(new MixinBuilder().addCommonMixins("MixinPortalGTItemPipe", "MixinPortalGTFluidPipe")
        .addRequiredMod(Mods.GregTech)
        .setApplyIf(() -> Mods.GregTech.isVersion("5.09.54.277"))
        .setPhase(Phase.LATE)),
    GT_HARVEST(new MixinBuilder().addCommonMixins("MixinPortalGTHarvest", "MixinPortalGTToolbox")
        .addRequiredMod(Mods.GregTech)
        .setApplyIf(() -> Mods.GregTech.isVersion("5.09.54.277"))
        .setPhase(Phase.LATE)),
    GT_SNAPSHOTS(new MixinBuilder().addCommonMixins("MixinPortalGTBlockEvents")
        .addClientMixins(
            "MixinPortalGTSnapshot",
            "MixinPortalGTSnapshotMachine",
            "MixinPortalGTSnapshotCable",
            "MixinPortalGTColors")
        .addRequiredMod(Mods.GregTech)
        .setApplyIf(() -> Mods.GregTech.isVersion("5.09.54.277"))
        .setPhase(Phase.LATE)),
    GT_STRUCTURES(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalConstruction",
            "MixinPortalGTPart",
            "MixinPortalGTStructure",
            "MixinPortalGTStructureTick",
            "MixinPortalGTOffsets")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.StructureLib)
        .setApplyIf(Mods::gtStructures)
        .setPhase(Phase.LATE)),
    GT_WASHER(new MixinBuilder().addCommonMixins("MixinPortalGTWasher")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.StructureLib)
        .setApplyIf(() -> Mods.gtStructures() && Mods.GregTech.isVersion("5.09.54.277"))
        .setPhase(Phase.LATE)),
    GT_POOLS(new MixinBuilder().addCommonMixins("MixinPortalGTPools", "MixinPortalGTFishing")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.StructureLib)
        .addRequiredMod(Mods.GTPlusPlus)
        .setApplyIf(
            () -> Mods.gtStructures() && Mods.GregTech.isVersion("5.09.54.277")
                && Mods.GTPlusPlus.isVersion("5.09.54.277"))
        .setPhase(Phase.LATE)),
    GTNL_SPHERE(new MixinBuilder().addCommonMixins("MixinPortalGtnlSphere")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.StructureLib)
        .addRequiredMod(Mods.GTNotLeisure)
        .setApplyIf(() -> Mods.gtStructures() && Mods.GTNotLeisure.isVersion("0.2.8"))
        .setPhase(Phase.LATE)),
    GTNL_CASINGS(new MixinBuilder().addCommonMixins("MixinPortalGtnlDamage")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.StructureLib)
        .addRequiredMod(Mods.GTNotLeisure)
        .setApplyIf(() -> Mods.gtStructures() && Mods.GTNotLeisure.atLeast("0.2.4"))
        .setPhase(Phase.LATE)),
    GT_CRAFTING_UNITS(new MixinBuilder().addCommonMixins("MixinPortalAeDamage")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.StructureLib)
        .addRequiredMod(Mods.AppliedEnergistics)
        .setApplyIf(() -> Mods.gtStructures() && Mods.aeSupported())
        .setPhase(Phase.LATE)),
    GT_COILS(new MixinBuilder().addCommonMixins("MixinPortalGTCoilLease", "MixinPortalGTCoils")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.StructureLib)
        .setApplyIf(Mods::gtCoils)
        .setPhase(Phase.LATE)),
    MACHINE_MENUS(new MixinBuilder()
        .addCommonMixins("MixinPortalMachineHost", "MixinPortalGTMenu", "MixinPortalGTOpen", "AccessorMachineSettings")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.ModularUI2)
        .setApplyIf(Mods::machineMenus)
        .setPhase(Phase.LATE)),
    MACHINE_COVER_MENUS(new MixinBuilder().addCommonMixins("MixinPortalMachineTabs", "MixinPortalCoverOpen")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.ModularUI2)
        .setApplyIf(Mods::machineCoverMenus)
        .setPhase(Phase.LATE)),
    LEGACY_TILE_MENUS(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalLegacyOpen",
            "MixinPortalLegacySync",
            "MixinPortalLegacyMapper",
            "MixinPortalLegacyContainer")
        .addClientMixins("MixinPortalLegacyClient")
        .addRequiredMod(Mods.ModularUI)
        .setApplyIf(Mods::legacyTileMenus)
        .setPhase(Phase.LATE)),
    LEGACY_MACHINE_MENUS(new MixinBuilder()
        .addCommonMixins("AccessorPortalLegacyMachine", "MixinPortalLegacyTabs", "MixinPortalLegacyCoverOpen")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.ModularUI)
        .addRequiredMod(Mods.ModularUI2)
        .setApplyIf(Mods::legacyMachineMenus)
        .setPhase(Phase.LATE)),
    WAYSTONES(new MixinBuilder().addCommonMixins("MixinPortalWaystoneWarp", "MixinPortalWaystoneBlock")
        .addClientMixins("MixinPortalWaystoneSelection", "MixinPortalWaystoneName")
        .addRequiredMod(Mods.Waystones)
        .setApplyIf(Mods::waystones)
        .setPhase(Phase.LATE)),
    SGCRAFT(new MixinBuilder().addCommonMixins("MixinPortalSGCraftGate")
        .addClientMixins("MixinPortalSGCraftRenderer")
        .addRequiredMod(Mods.SGCraft)
        .setApplyIf(Mods::sgPortals)
        .setPhase(Phase.LATE)),
    SGCRAFT_DIALER(new MixinBuilder().addClientMixins("MixinPortalDialer")
        .addRequiredMod(Mods.SGCraft)
        .setApplyIf(Mods::sgPortals)
        .setPhase(Phase.LATE)),
    GTNL(new MixinBuilder().addCommonMixins("MixinPortalGtnlEntity")
        .addClientMixins("MixinPortalGtnlDoorRender", "MixinPortalGtnlVortexRender", "MixinPortalGtnlSpriteRender")
        .addRequiredMod(Mods.GTNotLeisure)
        .setApplyIf(Mods::gtnlPortals)
        .setPhase(Phase.LATE)),
    DRAWER_CLICKS(new MixinBuilder().addCommonMixins("MixinPortalDrawer")
        .addClientMixins("MixinPortalDrawerInventory")
        .addRequiredMod(Mods.StorageDrawers)
        .setApplyIf(Mods::drawers)
        .setPhase(Phase.LATE)),
    BUILDCRAFT_MENUS(new MixinBuilder().addClientMixins("AccessorPortalBuildCraftCommand", "MixinPortalBuildCraftMenu")
        .addRequiredMod(Mods.BuildCraftCore)
        .setApplyIf(Mods::buildCraftMenus)
        .setPhase(Phase.LATE)),
    BUILDCRAFT_GATES(new MixinBuilder().addCommonMixins("MixinPortalBuildCraftGate")
        .addClientMixins("MixinPortalBuildCraftFilter")
        .addRequiredMod(Mods.BuildCraftTransport)
        .setApplyIf(Mods::buildCraftMenus)
        .setPhase(Phase.LATE)),
    TINKERS_STATION(new MixinBuilder().addCommonMixins("MixinPortalCraftingStation", "MixinPortalStationDump")
        .addClientMixins("MixinPortalStationScreen")
        .addRequiredMod(Mods.TinkersConstruct)
        .addRequiredMod(Mods.Mantle)
        .setApplyIf(Mods::craftingStationMenus)
        .setPhase(Phase.LATE)),
    GT_FLASK_MENUS(new MixinBuilder().addCommonMixins("MixinPortalFlaskRequest")
        .addClientMixins("MixinPortalFlaskScreen")
        .addRequiredMod(Mods.GregTech)
        .addRequiredMod(Mods.GTPlusPlus)
        .setApplyIf(Mods::flaskMenus)
        .setPhase(Phase.LATE)),
    GALACTICRAFT_LOADERS(new MixinBuilder().addCommonMixins("MixinPortalLoaderRequest")
        .addClientMixins(
            "MixinPortalLoaderScreen",
            "MixinPortalLoaderStatus",
            "MixinPortalSealerScreen",
            "MixinPortalDistributorScreen")
        .addRequiredMod(Mods.Galacticraft)
        .setApplyIf(Mods::loaderMenus)
        .setPhase(Phase.LATE)),
    GALACTICRAFT_SOLAR(new MixinBuilder().addCommonMixins("MixinPortalSolarPart")
        .addClientMixins("MixinPortalSolarScreen")
        .addRequiredMod(Mods.Galacticraft)
        .setApplyIf(Mods::loaderMenus)
        .setPhase(Phase.LATE)),
    GALACTICRAFT_DOCK(new MixinBuilder().addCommonMixins("AccessorPortalAstroDock", "MixinPortalAstroDock")
        .addClientMixins("MixinPortalAstroDockScreen")
        .addRequiredMod(Mods.Galacticraft)
        .addRequiredMod(Mods.GalacticraftPlanets)
        .setApplyIf(Mods::astroDockMenus)
        .setPhase(Phase.LATE)),
    GALACTICRAFT_TELEPAD(new MixinBuilder()
        .addCommonMixins("AccessorPortalTelepad", "MixinPortalTelepadPart", "MixinPortalTelepadRequest")
        .addClientMixins("MixinPortalTelepadScreen")
        .addRequiredMod(Mods.Galacticraft)
        .addRequiredMod(Mods.GalacticraftPlanets)
        .setApplyIf(Mods::astroDockMenus)
        .setPhase(Phase.LATE)),
    DRACONIC_MENUS(new MixinBuilder().addCommonMixins("MixinPortalDraconicRequest")
        .addClientMixins("MixinPortalDraconicScreen")
        .addRequiredMod(Mods.DraconicEvolution)
        .setApplyIf(Mods::draconicMenus)
        .setPhase(Phase.LATE)),
    DRACONIC_REACTOR(new MixinBuilder()
        .addCommonMixins(
            "AccessorPortalReactorMenu",
            "MixinPortalReactorPart",
            "MixinPortalReactorSync",
            "MixinPortalReactorPacket")
        .addClientMixins("MixinPortalReactorControls")
        .addRequiredMod(Mods.DraconicEvolution)
        .setApplyIf(Mods::reactorMenus)
        .setPhase(Phase.LATE)),
    FORESTRY_WEATHER(new MixinBuilder().addCommonMixins("MixinPortalRainTank", "MixinPortalFarmRain")
        .addRequiredMod(Mods.Forestry)
        .setApplyIf(() -> Mods.Forestry.atLeast("4.11.42"))
        .setPhase(Phase.LATE)),
    FORESTRY_MENUS(new MixinBuilder().addCommonMixins("MixinPortalTradeRequest")
        .addClientMixins("MixinPortalTradeName")
        .addRequiredMod(Mods.Forestry)
        .setApplyIf(Mods::forestryMenus)
        .setPhase(Phase.LATE)),
    RACK_MENUS(new MixinBuilder().addCommonMixins("AccessorPortalRack")
        .addClientMixins("MixinPortalRackMenu")
        .addRequiredMod(Mods.OpenComputers)
        .setPhase(Phase.LATE)),
    BARREL_DROPS(new MixinBuilder().addCommonMixins("MixinPortalBarrelDrop")
        .addRequiredMod(Mods.Jabba)
        .setApplyIf(Mods::barrels)
        .setPhase(Phase.LATE)),
    ET_FUTURUM_BLOCKS(new MixinBuilder().addCommonMixins("AccessorPortalEnchantment", "MixinPortalPlacementSide")
        .addRequiredMod(Mods.EtFuturum)
        .setApplyIf(Mods::etFuturumBlocks)
        .setPhase(Phase.LATE)),
    ET_FUTURUM_ENTITIES(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalBoatCargo",
            "MixinPortalBoatGravity",
            "MixinPortalBoatMove",
            "MixinPortalArmourStand")
        .addRequiredMod(Mods.EtFuturum)
        .setApplyIf(Mods::etFuturumBlocks)
        .setPhase(Phase.LATE)),
    MODULAR_CARTS(new MixinBuilder().addCommonMixins("MixinPortalModularCart")
        .addClientMixins("MixinPortalModuleChest")
        .addRequiredMod(Mods.StevesCarts)
        .setApplyIf(() -> Mods.StevesCarts.isVersion("2.3.15"))
        .setPhase(Phase.LATE)),
    AE_INTEGRATION(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalAeMenuPackets",
            "AccessorPortalAeHost",
            "AccessorPortalPathGrid",
            "MixinPortalMeItemBus",
            "MixinPortalMeImport",
            "MixinPortalMeExport",
            "MixinPortalMeController",
            "MixinPortalMeControllers")
        .addClientMixins("MixinPortalAeMenuClient")
        .addRequiredMod(Mods.AppliedEnergistics)
        .setApplyIf(Mods::aeSupported)
        .setPhase(Phase.LATE)),
    ENDER_MENUS(new MixinBuilder()
        .addCommonMixins(
            "AccessorPortalGrindingBall",
            "MixinPortalEnderPackets",
            "MixinPortalEnderMenu",
            "MixinPortalEnderConduit",
            "MixinPortalConduitPackets")
        .addClientMixins(
            "MixinPortalEnderButtons",
            "MixinPortalEnderPreview",
            "MixinPortalConduitControls",
            "MixinPortalConduitSelector")
        .addRequiredMod(Mods.EnderIO)
        .addRequiredMod(Mods.EnderCore)
        .setApplyIf(Mods::enderMenus)
        .setPhase(Phase.LATE)),
    MENUS(new MixinBuilder()
        .addCommonMixins(
            "MixinPortalContainerAccess",
            "AccessorPortalGuiHandlers",
            "AccessorPortalMessageContext",
            "AccessorPortalCloseWindow",
            "MixinPortalInventory",
            "MixinPortalDistance",
            "MixinPortalHit",
            "MixinPortalFurnaceCartInteraction",
            "MixinPortalTrade",
            "MixinPortalMerchant",
            "MixinPortalMenus",
            "MixinPortalBlockWindow",
            "MixinPortalWorkbench",
            "MixinPortalModMenu",
            "MixinPortalFmlOpen",
            "MixinPortalShears",
            "MixinPortalItemRay",
            "MixinPortalPickBlock",
            "MixinPortalPlacement",
            "MixinPortalBlockFacing",
            "MixinPortalItemFacing",
            "MixinPortalPistonFacing",
            "MixinPortalWindow")
        .addClientMixins(
            "MixinPortalMenuScreen",
            "MixinPortalMenuDraw",
            "AccessorPortalOpenGui",
            "AccessorPortalMenuIdentity",
            "MixinPortalNativePage",
            "MixinPortalSignEditor",
            "AccessorPortalServerCloseWindow",
            "MixinPortalMenuClose",
            "MixinPortalMenuClick")
        .setPhase(Phase.EARLY)),
    HANDHELD(new MixinBuilder().addClientMixins("MixinPortalLauncherPose")
        .setPhase(Phase.EARLY)),
    INTERACTION(new MixinBuilder().addCommonMixins("MixinPortalMeleeOrigin", "MixinPortalMeleeImpulse")
        .addClientMixins("MixinPortalUse", "MixinPortalPicking")
        .setPhase(Phase.EARLY)),
    ARRIVAL(new MixinBuilder()
        .addClientMixins(
            "MixinPortalRespawn",
            "MixinPortalChunkUpdate",
            "MixinPortalCrafting",
            "MixinPortalCraftResult",
            "MixinPortalItemUse",
            "MixinPortalStatistics",
            "MixinPortalLoading",
            "MixinPortalCamera",
            "MixinPortalCameraTrace",
            "MixinPortalArrival",
            "MixinPortalHeightMap",
            "MixinPortalCreative",
            "AccessorPortalCreativeItems")
        .setPhase(Phase.EARLY));

    private final MixinBuilder builder;

    Mixins(MixinBuilder builder) {
        this.builder = builder;
    }

    @Override
    public @NotNull MixinBuilder getBuilder() {
        return builder;
    }
}
