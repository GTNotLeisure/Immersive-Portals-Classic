package dev.immersiveportals.classic.client;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.mixins.early.AccessorPortalMenuIdentity;
import dev.immersiveportals.classic.net.EntityMenuMessage.Open;
import dev.immersiveportals.classic.net.SceneAppearance;

@SideOnly(Side.CLIENT)
public class EntityMenuWorld extends SnapshotWorld {

    private final Entity owner;

    protected EntityMenuWorld(Open open, SceneAppearance appearance) {
        super(
            open.actor()
                .dimension(),
            ClientPortals.terrain()
                .hasSky(
                    open.actor()
                        .dimension()),
            ClientPortals.terrain()
                .atmosphere(
                    open.actor()
                        .dimension()));
        var actor = open.actor();
        owner = SceneActors.make(actor, this);
        if (owner == null || owner.worldObj != this || !actor.matchesType(owner))
            throw new IllegalArgumentException("Unregistered entity menu owner");
        owner.setEntityId(actor.id());
        owner.dimension = actor.dimension();
        ((AccessorPortalMenuIdentity) owner).ipclassic$menuIdentity(open.owner());
        SceneActors.applyPose(owner, actor, true);
        if (appearance != null) appearance.apply(owner, true);
        if (!matches(open)) throw new IllegalArgumentException("Invalid entity menu owner");
    }

    protected boolean matches(Open open) {
        var actor = open.actor();
        return getEntityByID(actor.id()) == owner && owner.worldObj == this
            && owner.dimension == actor.dimension()
            && owner.isEntityAlive()
            && open.owner()
                .equals(owner.getUniqueID())
            && actor.matchesType(owner);
    }

    @Override
    public Entity getEntityByID(int id) {
        return owner != null && owner.getEntityId() == id ? owner : null;
    }

    @Override
    public boolean blockExists(int x, int y, int z) {
        return false;
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        return null;
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        return Blocks.air;
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        return 0;
    }
}
