package ThaumicDualityInterface.mixin;

import static thaumicenergistics.common.storage.AEEssentiaStackType.ESSENTIA_STACK_TYPE;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import ThaumicDualityInterface.common.item.ItemEssentiaPacket;
import appeng.api.config.Actionable;
import appeng.api.storage.data.IItemList;
import appeng.crafting.MECraftingInventory;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.tile.crafting.TileCraftingTile;
import appeng.util.item.AEItemStack;
import thaumicenergistics.common.storage.AEEssentiaStack;

@Mixin(value = TileCraftingTile.class, remap = false)
public abstract class MixinTileCraftingTile {

    @Shadow
    private CraftingCPUCluster cluster;

    @Inject(
        method = "breakCluster",
        at = @At(
            value = "INVOKE",
            target = "Lappeng/me/cluster/implementations/CraftingCPUCluster;cancel()V",
            shift = At.Shift.AFTER),
        remap = false)
    private void tdi$spillEssentia(CallbackInfo ci) {
        MECraftingInventory inventory = this.cluster.getInventory();
        IItemList<AEEssentiaStack> remaining = inventory.getAvailableItems(ESSENTIA_STACK_TYPE.createList());
        for (AEEssentiaStack stack : remaining) {
            AEEssentiaStack extracted = inventory.extractItems(stack.copy(), Actionable.MODULATE);
            if (extracted != null) {
                inventory.injectItems(AEItemStack.create(ItemEssentiaPacket.newStack(extracted)), Actionable.MODULATE);
            }
        }
        // Let the original item-spill loop choose positions and enforce its existing spill policy.
    }
}
