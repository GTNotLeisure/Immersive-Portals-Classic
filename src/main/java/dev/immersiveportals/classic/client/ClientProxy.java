package dev.immersiveportals.classic.client;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraftforge.common.MinecraftForge;

import cpw.mods.fml.client.registry.ClientRegistry;
import cpw.mods.fml.common.FMLCommonHandler;
import dev.immersiveportals.classic.CommonProxy;
import dev.immersiveportals.classic.client.model.HandheldRenderer;
import dev.immersiveportals.classic.client.render.PortalBlockAtlas;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.editor.EditorHud;

public class ClientProxy extends CommonProxy {

    @Override
    public void setup() {
        HandheldRenderer.register();
        DoorControls.register();
        ClientRegistry.registerKeyBinding(EditorHud.TOGGLE_HUD_KEY);
        var portals = new ClientPortals();
        var editorHud = new EditorHud();
        FMLCommonHandler.instance()
            .bus()
            .register(portals);
        FMLCommonHandler.instance()
            .bus()
            .register(editorHud);
        MinecraftForge.EVENT_BUS.register(portals);
        MinecraftForge.EVENT_BUS.register(PortalRenderer.install(ClientPortals.source(), ClientPortals.terrain()));
        MinecraftForge.EVENT_BUS.register(new PortalBlockAtlas());
        MinecraftForge.EVENT_BUS.register(editorHud);
    }

    @Override
    public boolean isLocalSinglePlayer(EntityPlayerMP player) {
        var handler = player.playerNetServerHandler;
        return player.mcServer instanceof IntegratedServer server && !server.getPublic()
            && server.getCurrentPlayerCount() == 1
            && handler != null
            && handler.playerEntity == player
            && handler.netManager != null
            && handler.netManager.isLocalChannel()
            && handler.netManager.isChannelOpen();
    }
}
