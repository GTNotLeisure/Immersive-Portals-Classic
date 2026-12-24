package dev.immersiveportals.classic;

import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.MinecraftForge;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.gtnewhorizon.gtnhlib.config.ConfigException;
import com.gtnewhorizon.gtnhlib.config.ConfigurationManager;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.Optional;
import cpw.mods.fml.common.SidedProxy;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import dev.immersiveportals.classic.api.PortalConnections;
import dev.immersiveportals.classic.compat.ExplosiveEntities;
import dev.immersiveportals.classic.compat.GtnlPortals;
import dev.immersiveportals.classic.compat.HodgepodgeChunks;
import dev.immersiveportals.classic.compat.LivePortalLinks;
import dev.immersiveportals.classic.compat.MeNetworkLinks;
import dev.immersiveportals.classic.compat.ModToolCompat;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.MultipartVisuals;
import dev.immersiveportals.classic.compat.PistonBlocks;
import dev.immersiveportals.classic.compat.VanillaTileVisuals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.editor.PortalCommand;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.item.CommandStick;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.server.PortalDamage;
import dev.immersiveportals.classic.server.PortalExplosions;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.NetherPortals;
import dev.immersiveportals.classic.travel.PortalRelations;

@Mod(
    modid = ImmersivePortals.MOD_ID,
    name = ImmersivePortals.NAME,
    version = Tags.VERSION,
    acceptedMinecraftVersions = "[1.7.10]",
    dependencies = "required-after:gtnhlib@[0.11.58,)",
    guiFactory = ImmersivePortals.PACKAGE + ".config.PortalGuiFactory")
public class ImmersivePortals {

    public static final String MOD_ID = "ipclassic";
    public static final String NAME = "Immersive Portals Classic";
    public static final String PACKAGE = "dev.immersiveportals.classic";
    public static final Logger LOG = LogManager.getLogger(MOD_ID);

    @Mod.Instance(MOD_ID)
    public static ImmersivePortals instance;

    @SidedProxy(clientSide = PACKAGE + ".client.ClientProxy", serverSide = PACKAGE + ".CommonProxy")
    public static CommonProxy proxy;

    private final PortalStreaming streaming = new PortalStreaming();

    public PortalStreaming streaming() {
        return streaming;
    }

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) throws ConfigException {
        Mods.resolveVersions();
        ConfigurationManager.registerConfig(PortalConfig.class);
        VanillaTileVisuals.register();
        if (Mods.multipart()) {
            try {
                registerMultipart();
            } catch (LinkageError failure) {
                LOG.warn("Cannot register Forge Multipart portal displays", failure);
            }
        }
        PortalNetwork.register();
        GameRegistry.registerItem(new CommandStick(), "command_stick");
        DoorTool.register();
        NetherPortals.register();
        if (Mods.AppliedEnergistics.isModLoaded()) registerMeLinks();
        MinecraftForge.EVENT_BUS.register(streaming.links());
        MinecraftForge.EVENT_BUS.register(new PortalStreaming.WorldLifecycle());
        MinecraftForge.EVENT_BUS.register(new LivePortalLinks());
        if (Mods.gtnlPortals()) MinecraftForge.EVENT_BUS.register(new GtnlPortals.Travel());
        MinecraftForge.EVENT_BUS.register(new PortalRelations());
        MinecraftForge.EVENT_BUS.register(new PortalDamage());
        MinecraftForge.EVENT_BUS.register(new PortalExplosions());
        ForgeChunkManager.setForcedChunkLoadingCallback(this, PortalStreaming.tickets());
        FMLCommonHandler.instance()
            .bus()
            .register(streaming);
        proxy.setup();
        for (var mod : Mods.values()) {
            if (mod.isModLoaded()) LOG.info("Detected {}", mod.getID());
        }
    }

    @Optional.Method(modid = Mods.Id.AE2)
    private static void registerMeLinks() {
        PortalConnections.register(new MeNetworkLinks());
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    private static void registerMultipart() {
        MultipartVisuals.register();
    }

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        ExplosiveEntities.register();
        ModToolCompat.register();
        PistonBlocks.register();
    }

    @Mod.EventHandler
    public void starting(FMLServerStartingEvent event) {
        HodgepodgeChunks.initialize();
        event.registerServerCommand(new PortalCommand());
    }

    @Mod.EventHandler
    public void stopping(FMLServerStoppingEvent event) {
        streaming.stop();
    }
}
