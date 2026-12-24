package dev.immersiveportals.classic.config;

import com.gtnewhorizon.gtnhlib.config.Config;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.core.portal.PortalEdge;

@Config(modid = ImmersivePortals.MOD_ID)
@Config.LangKeyPattern(pattern = "ipclassic.config.%cat.%field", fullyQualified = true)
public class PortalConfig {

    @Config.Comment("Light enclosed obsidian frames as immersive Nether portals.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean netherPortals = true;

    @Config.Comment("Convert completed stronghold portals and dragon fountains at safe landing sites.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean endPortals = true;

    @Config.Comment("Render active SGCraft Stargates as seamless immersive portals.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean sgcraftPortals = true;

    @Config.Comment("Render GT-Not-Leisure Portal Gun portals as seamless immersive portals.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean gtnlPortals = true;

    @Config.Comment("Allow eligible non-player entities to cross.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean entityTravel = true;

    @Config.Comment("Keep the scene visible during confirmed dimension transfers.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean seamlessTravel = true;

    @Config.Comment("Pace follow-up chunks, Hodgepodge generation and Chunker terrain during singleplayer arrivals.")
    @Config.DefaultBoolean(true)
    public static boolean smoothArrivalGeneration = true;

    @Config.Comment("Allow gravity transforms on portals with the rotation flag.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean rotateGravity = true;

    @Config.Comment("Allow non-operator creative players to create portals and edit their own.")
    @Config.Sync
    @Config.DefaultBoolean(false)
    public static boolean creativeEditing = false;

    @Config.Comment("Maximum exit radius in chunks. Nearby portals use the server view distance up to this limit.")
    @Config.Sync
    @Config.DefaultInt(12)
    @Config.RangeInt(min = 1, max = 24)
    public static int remoteRadius = 12;

    @Config.Comment("Maximum number of remote chunks per player.")
    @Config.Sync
    @Config.DefaultInt(512)
    @Config.RangeInt(min = 1, max = 2048)
    public static int maxChunks = 512;

    @Config.Comment("Maximum new remote chunks loaded per server tick across all players.")
    @Config.Sync
    @Config.DefaultInt(3)
    @Config.RangeInt(min = 1, max = 8)
    public static int loadsPerTick = 3;

    @Config.Comment("Maximum updated terrain sections sent to each player per tick.")
    @Config.Sync
    @Config.DefaultInt(20)
    @Config.RangeInt(min = 1, max = 64)
    public static int sectionsPerTick = 20;

    @Config.Comment("Maximum distance in blocks at which a portal can open a view.")
    @Config.Sync
    @Config.DefaultInt(80)
    @Config.RangeInt(min = 8, max = 256)
    public static int viewDistance = 80;

    @Config.Comment("Maximum depth of nested portal views.")
    @Config.Sync
    @Config.DefaultInt(2)
    @Config.RangeInt(min = 1, max = 4)
    public static int maxDepth = 2;

    @Config.Comment("Shared server time budget in milliseconds per tick for remote terrain streaming. Zero disables the time limit.")
    @Config.Sync
    @Config.DefaultDouble(6.0)
    @Config.RangeDouble(min = 0, max = 50)
    public static double streamBudgetMs = 6.0;

    @Config.Comment("Draw the world visible through portals.")
    @Config.DefaultBoolean(true)
    public static boolean renderPortals = true;

    @Config.Comment("Submit portal geometry to the active Angelica shader pack when supported.")
    @Config.DefaultBoolean(true)
    public static boolean shaderPortals = true;

    @Config.Comment("Use a separate Angelica shader pipeline for another dimension when the active pack supports it.")
    @Config.DefaultBoolean(true)
    public static boolean dimensionShaders = true;

    @Config.Comment("Maximum separate portal shader pipelines. Each keeps its own camera history and shadow targets.")
    @Config.DefaultInt(3)
    @Config.RangeInt(min = 1, max = 8)
    public static int maxShaderViews = 3;

    @Config.Comment("Estimated portal shader memory budget in MiB. Zero adapts to the GPU and available VRAM.")
    @Config.DefaultInt(0)
    @Config.RangeInt(min = 0, max = 8192)
    public static int shaderMemoryMiB = 0;

    @Config.Comment("Cast shadows from destination terrain and actors on supported Angelica versions.")
    @Config.DefaultBoolean(true)
    public static boolean portalShadows = true;

    @Config.Comment("Keep the rendered destination pipeline through a matching dimension transfer.")
    @Config.DefaultBoolean(true)
    public static boolean reuseDimensionShaders = true;

    @Config.Comment("Prepare destination shaders, map data, nearby geometry and stored entity landing chunks on approach.")
    @Config.DefaultBoolean(true)
    public static boolean prepareDimensions = true;

    @Config.Comment("Compile destination Roxy terrain shaders in a shared OpenGL context on supported NVIDIA drivers.")
    @Config.DefaultBoolean(true)
    public static boolean prepareTerrainShaders = true;

    @Config.Comment("Let the JVM schedule garbage collection when Roxy starts after crossing dimensions.")
    @Config.DefaultBoolean(true)
    public static boolean deferTerrainGc = true;

    @Config.Comment("Check Roxy workers every 2 ms and finish saving detached terrain in the background on seamless travel.")
    @Config.DefaultBoolean(true)
    public static boolean fastTerrainShutdown = true;

    @Config.Comment("Clear Voxy buffers in batches on NVIDIA OpenGL 4.5 during portal travel.")
    @Config.DefaultBoolean(true)
    public static boolean computeTerrainClear = true;

    @Config.Comment("Reuse cleared Angelica section arrays and flushed terrain upload buffers during seamless dimension changes.")
    @Config.DefaultBoolean(true)
    public static boolean reuseChunkSlices = true;

    @Config.Comment("Reuse Voxy geometry, model atlas storage and matching compute shaders on seamless dimension changes.")
    @Config.DefaultBoolean(true)
    public static boolean reuseTerrainStorage = true;

    @Config.Comment("Keep Roxy's block atlas and per-dimension static model inputs across seamless transfers until resources reload.")
    @Config.DefaultBoolean(true)
    public static boolean reuseTerrainAtlas = true;

    @Config.Comment("Portal borders. AUTO respects the portal style. OFF hides all borders. OUTLINE and EMBER style unmarked portals.")
    @Config.DefaultEnum("AUTO")
    public static PortalEdge portalBorder = PortalEdge.AUTO;

    @Config.Comment("Emit sparse particles along portal edges. Disabled by default for an unobstructed view.")
    @Config.DefaultBoolean(false)
    public static boolean portalParticles = false;

    @Config.Comment("Project nearby machine and entity sounds through open portals. Travel itself remains silent.")
    @Config.DefaultBoolean(true)
    public static boolean sceneSounds = true;

    @Config.Comment("Show nearby entities in portal views.")
    @Config.DefaultBoolean(true)
    public static boolean renderEntities = true;

    @Config.Comment("Maximum portal views to render per frame.")
    @Config.DefaultInt(4)
    @Config.RangeInt(min = 1, max = 16)
    public static int maxViews = 4;

    @Config.Comment("Memory budget in MiB for portal terrain meshes. Nearby terrain takes priority when full.")
    @Config.DefaultInt(128)
    @Config.RangeInt(min = 16, max = 512)
    public static int terrainCacheMiB = 128;

    @Config.Comment("Target milliseconds for portal rendering per frame.")
    @Config.DefaultDouble(4.0)
    @Config.RangeDouble(min = 0.5, max = 50)
    public static double renderBudgetMs = 4.0;

    @Config.Comment("Show the current action and portal details while holding a portal tool.")
    @Config.DefaultBoolean(true)
    public static boolean editorHud = true;

    @Config.Comment("Preview the new portal location while editing.")
    @Config.DefaultBoolean(true)
    public static boolean editorPreview = true;

    @Config.Comment("Fraction of screen width and height used for the portal render target.")
    @Config.DefaultDouble(1.0)
    @Config.RangeDouble(min = 0.25, max = 1)
    public static double portalResolution = 1.0;

    @Config.Comment("Reduce the resolution of small and distant views when several portals are visible.")
    @Config.DefaultBoolean(true)
    public static boolean adaptiveResolution = true;

    @Config.Comment("Maximum distance in blocks that the Portal Launcher can fire.")
    @Config.Sync
    @Config.DefaultInt(48)
    @Config.RangeInt(min = 8, max = 256)
    public static int launcherMaxRange = 48;

    @Config.Comment("Allow players to mine, place, use blocks and interact with entities through portals.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean useThroughPortals = true;

    @Config.Comment("Include reachable entities in centered range searches through active portals in loaded worlds.")
    @Config.DefaultBoolean(true)
    public static boolean centeredEntityQueries = true;

    @Config.Comment("Let standard server explosions pass once through open public portals into loaded chunks.")
    @Config.DefaultBoolean(true)
    public static boolean explosionsThroughPortals = true;

    @Config.Comment("Let rain, snow and lightning follow open vertical paths through public portals.")
    @Config.Sync
    @Config.DefaultBoolean(true)
    public static boolean weatherThroughPortals = true;

    @Config.Comment("Let GregTech pollution spread between loaded chunks connected by public portals.")
    @Config.DefaultBoolean(true)
    public static boolean pollutionThroughPortals = true;

    @Config.Comment("Relay weak and strong block power across accessible grid-aligned openings.")
    @Config.DefaultBoolean(true)
    public static boolean redstoneThroughPortals = true;

    @Config.Comment("Allow hoppers to reach loaded inventories through accessible grid-aligned openings.")
    @Config.DefaultBoolean(true)
    public static boolean hopperThroughPortals = true;

    @Config.Comment("Allow direct GregTech EU output through accessible grid-aligned openings into loaded machines.")
    @Config.DefaultBoolean(true)
    public static boolean energyThroughPortals = true;

    @Config.Comment("Allow native GregTech fluid outputs to reach loaded tanks through accessible grid-aligned openings.")
    @Config.DefaultBoolean(true)
    public static boolean fluidOutputsThroughPortals = true;

    @Config.Comment("Allow direct GregTech item outputs to reach loaded inventories through accessible grid-aligned openings.")
    @Config.DefaultBoolean(true)
    public static boolean itemOutputsThroughPortals = true;

    @Config.Comment("Allow AE2 item buses to reach loaded inventories through public portals owned by the bus owner.")
    @Config.DefaultBoolean(true)
    public static boolean meItemBusesThroughPortals = true;

    @Config.Comment("Connect matching, same-owner AE2 grid nodes facing each other through a public block-aligned portal.")
    @Config.DefaultBoolean(true)
    public static boolean connectMeNetworks = true;
}
