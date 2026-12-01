package ThaumicDualityInterface.mixin;

import java.util.List;

import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.nbt.NBTTagCompound;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import ThaumicDualityInterface.inventory.IDualEssentiaHost;
import ThaumicDualityInterface.inventory.IEssentiaCraftingCPU;
import ThaumicDualityInterface.util.EssentiaCraftingDispatch;
import ThaumicDualityInterface.util.EssentiaCraftingLedger;
import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.MachineSource;
import appeng.api.storage.data.IAEStack;
import appeng.crafting.MECraftingInventory;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.tile.crafting.TileCraftingTile;
import thaumcraft.api.aspects.Aspect;
import thaumicenergistics.common.storage.AEEssentiaStack;

@Mixin(value = CraftingCPUCluster.class, remap = false)
public abstract class MixinCraftingCPUCluster implements IEssentiaCraftingCPU {

    @Unique
    private final EssentiaCraftingLedger tdi$essentiaLedger = new EssentiaCraftingLedger();

    @Shadow
    private boolean isComplete;

    @Shadow
    private ICraftingLink myLastLink;

    @Shadow
    private MachineSource machineSrc;

    @Shadow
    public abstract boolean isDestroyed();

    @Shadow
    public abstract boolean isActive();

    @Shadow
    public abstract void markDirty();

    @Shadow
    public abstract IGrid getGrid();

    @Shadow
    public abstract MECraftingInventory getInventory();

    @Shadow
    private TileCraftingTile getCore() {
        throw new AssertionError();
    }

    @Shadow
    private void postChange(IAEStack<?> diff, BaseActionSource source) {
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

    @Override
    public boolean reserveCraftingEssentia(String craftingId, List<AEEssentiaStack> essentias) {
        boolean currentJob = craftingId != null && craftingId.equals(this.getEssentiaCraftingId());
        for (AEEssentiaStack stack : essentias) {
            this.getInventory()
                .injectItems(stack, Actionable.MODULATE);
        }
        if (currentJob) this.tdi$essentiaLedger.reserve(essentias);
        for (AEEssentiaStack stack : essentias) this.postChange(stack, this.machineSrc);
        this.markDirty();
        return currentJob;
    }

    @Override
    public long takeCraftingEssentia(Aspect aspect, long amount, Actionable mode) {
        long available = Math.min(amount, this.tdi$essentiaLedger.getAmount(aspect));
        if (available <= 0) return 0;
        AEEssentiaStack taken = this.getInventory()
            .extractItems(new AEEssentiaStack(aspect, available), mode);
        if (taken == null) return 0;
        if (mode == Actionable.MODULATE) {
            this.tdi$essentiaLedger.take(aspect, taken.getStackSize());
            this.postChange(taken, this.machineSrc);
            this.markDirty();
        }
        return taken.getStackSize();
    }

    // Only native crafting input selection excludes allocations; claims and returns use the real inventory.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @WrapOperation(
        method = { "getExtractItems", "executeCrafting" },
        at = @At(
            value = "INVOKE",
            target = "Lappeng/crafting/MECraftingInventory;extractItems(Lappeng/api/storage/data/IAEStack;Lappeng/api/config/Actionable;)Lappeng/api/storage/data/IAEStack;"),
        remap = false)
    private IAEStack<?> tdi$extractUnreserved(MECraftingInventory inventory, IAEStack request, Actionable mode,
        Operation<IAEStack<?>> original) {
        if (request instanceof AEEssentiaStack essentia) {
            AEEssentiaStack stored = inventory.findPrecise(essentia);
            long available = stored == null ? 0
                : stored.getStackSize() - this.tdi$essentiaLedger.getAmount(essentia.getAspect());
            if (available < request.getStackSize()) return null;
        }
        return original.call(inventory, request, mode);
    }

    @WrapOperation(
        method = "executeCrafting",
        at = @At(
            value = "INVOKE",
            target = "Lappeng/api/networking/crafting/ICraftingMedium;pushPattern(Lappeng/api/networking/crafting/ICraftingPatternDetails;Lnet/minecraft/inventory/InventoryCrafting;)Z"),
        remap = false)
    private boolean tdi$dispatchEssentia(ICraftingMedium medium, ICraftingPatternDetails pattern,
        InventoryCrafting table, Operation<Boolean> original) {
        EssentiaCraftingDispatch dispatch = new EssentiaCraftingDispatch((CraftingCPUCluster) (Object) this, table);
        EssentiaCraftingDispatch.enter(dispatch);
        try {
            boolean success = original.call(medium, pattern, table);
            if (success) dispatch.complete();
            return success;
        } finally {
            EssentiaCraftingDispatch.exit();
        }
    }

    @WrapOperation(
        method = { "cancel", "completeJob", "updateCraftingLogic" },
        at = @At(
            value = "FIELD",
            target = "Lappeng/me/cluster/implementations/CraftingCPUCluster;myLastLink:Lappeng/api/networking/crafting/ICraftingLink;",
            opcode = Opcodes.PUTFIELD),
        remap = false)
    private void tdi$clearFinishedCredit(CraftingCPUCluster cpu, ICraftingLink replacement, Operation<Void> original) {
        IGrid grid = this.tdi$essentiaLedger.isEmpty() ? null : this.getGrid();
        if (replacement == null && this.myLastLink != null && grid != null) {
            String craftingId = this.myLastLink.getCraftingID();
            for (IGridNode node : grid.getNodes()) {
                if (node.getMachine() instanceof IDualEssentiaHost host) {
                    host.getDualityEssentia()
                        .clearCraftingCredit(craftingId);
                }
            }
        }
        original.call(cpu, replacement);
    }

    @Unique
    private void tdi$clearEssentiaReservations() {
        if (!this.tdi$essentiaLedger.isEmpty()) {
            this.tdi$essentiaLedger.clear();
            this.markDirty();
        }
    }

    @Inject(
        method = "cancel",
        at = @At(value = "INVOKE", target = "Lappeng/me/cluster/implementations/CraftingCPUCluster;storeItems()V"),
        remap = false)
    private void tdi$cancelEssentia(CallbackInfo ci) {
        this.tdi$clearEssentiaReservations();
    }

    @Inject(method = "completeJob", at = @At("RETURN"), remap = false)
    private void tdi$completeEssentia(CallbackInfo ci) {
        if (this.isComplete) this.tdi$clearEssentiaReservations();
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
