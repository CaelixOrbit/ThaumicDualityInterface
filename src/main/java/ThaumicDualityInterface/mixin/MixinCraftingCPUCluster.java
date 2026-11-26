package ThaumicDualityInterface.mixin;

import net.minecraft.nbt.NBTTagCompound;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import ThaumicDualityInterface.inventory.IEssentiaCraftingCPU;
import ThaumicDualityInterface.util.EssentiaCraftingLedger;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.tile.crafting.TileCraftingTile;

@Mixin(value = CraftingCPUCluster.class, remap = false)
public abstract class MixinCraftingCPUCluster implements IEssentiaCraftingCPU {

    @Unique
    private final EssentiaCraftingLedger tdi$essentiaLedger = new EssentiaCraftingLedger();

    @Shadow
    private ICraftingLink myLastLink;

    @Shadow
    public abstract boolean isDestroyed();

    @Shadow
    public abstract boolean isActive();

    @Shadow
    private TileCraftingTile getCore() {
        throw new AssertionError();
    }

    @Override
    public String getEssentiaCraftingId() {
        return !this.isDestroyed() && this.myLastLink != null
            && !this.myLastLink.isCanceled()
            && !this.myLastLink.isDone() ? this.myLastLink.getCraftingID() : null;
    }

    @Override
    public boolean isEssentiaCraftingAvailable() {
        TileCraftingTile core = this.getCore();
        return !this.isDestroyed() && this.isActive()
            && core != null
            && !core.isInvalid()
            && core.getCluster() == (Object) this
            && core.getWorldObj() != null
            && core.getWorldObj()
                .blockExists(core.xCoord, core.yCoord, core.zCoord)
            && core.getWorldObj()
                .getTileEntity(core.xCoord, core.yCoord, core.zCoord) == core;
    }

    @Inject(method = "writeToNBT", at = @At("RETURN"), remap = false)
    private void tdi$writeEssentia(NBTTagCompound data, CallbackInfo ci) {
        this.tdi$essentiaLedger.writeToNBT(data);
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"), remap = false)
    private void tdi$readEssentia(NBTTagCompound data, CallbackInfo ci) {
        this.tdi$essentiaLedger.readFromNBT(data);
    }
}
