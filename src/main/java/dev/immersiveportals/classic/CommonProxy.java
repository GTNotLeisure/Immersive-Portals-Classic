package dev.immersiveportals.classic;

import net.minecraft.entity.player.EntityPlayerMP;

public class CommonProxy {

    public void setup() {}

    public boolean isLocalSinglePlayer(EntityPlayerMP player) {
        return false;
    }
}
