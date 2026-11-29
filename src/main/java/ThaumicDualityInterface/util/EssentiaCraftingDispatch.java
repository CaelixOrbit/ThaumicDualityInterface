package ThaumicDualityInterface.util;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.inventory.InventoryCrafting;

import ThaumicDualityInterface.inventory.IEssentiaCraftingCPU;
import appeng.api.storage.data.IAEStack;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.util.inv.MEInventoryCrafting;
import thaumicenergistics.common.storage.AEEssentiaStack;

/** A successful handoff returns essentia to the CPU inventory and grants the interface a quota. */
public final class EssentiaCraftingDispatch {

    private static final ThreadLocal<EssentiaCraftingDispatch> CURRENT = new ThreadLocal<>();
    private final IEssentiaCraftingCPU owner;
    private final InventoryCrafting table;
    private final String craftingId;
    private final List<AEEssentiaStack> essentias = new ArrayList<>();
    private DualityEssentiaInterface target;

    public EssentiaCraftingDispatch(CraftingCPUCluster cpu, InventoryCrafting table) {
        this.owner = (IEssentiaCraftingCPU) (Object) cpu;
        this.table = table;
        this.craftingId = this.owner.getEssentiaCraftingId();
        for (int i = 0; i < table.getSizeInventory(); i++) {
            IAEStack<?> stack = ((MEInventoryCrafting) table).getAEStackInSlot(i);
            if (stack instanceof AEEssentiaStack essentia) this.essentias.add(essentia.copy());
        }
    }

    public static void enter(EssentiaCraftingDispatch dispatch) {
        CURRENT.set(dispatch);
    }

    public static void exit() {
        CURRENT.remove();
    }

    private boolean isCurrentJob() {
        return this.craftingId != null && this.craftingId.equals(this.owner.getEssentiaCraftingId());
    }

    public static boolean accept(DualityEssentiaInterface target, InventoryCrafting table) {
        EssentiaCraftingDispatch current = CURRENT.get();
        if (current == null || current.table != table || !current.isCurrentJob()) return false;
        current.target = target;
        return true;
    }

    public void complete() {
        if (this.target == null || this.essentias.isEmpty()) return;
        if (this.owner.reserveCraftingEssentia(this.craftingId, this.essentias)) {
            this.target.addCraftingCredit(this.craftingId, this.essentias);
        }
    }
}
