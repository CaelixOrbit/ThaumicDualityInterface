package ThaumicDualityInterface.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import thaumcraft.api.aspects.Aspect;
import thaumicenergistics.common.storage.AEEssentiaStack;

/** Counts already allocated from the CPU inventory; this ledger never owns material. */
public final class EssentiaCraftingLedger {

    private final Map<Aspect, Long> reserved = new LinkedHashMap<>();

    public boolean isEmpty() {
        return this.reserved.isEmpty();
    }

    public void reserve(List<AEEssentiaStack> essentias) {
        for (AEEssentiaStack stack : essentias) {
            this.reserved.merge(stack.getAspect(), stack.getStackSize(), Long::sum);
        }
    }

    public long getAmount(Aspect aspect) {
        return this.reserved.getOrDefault(aspect, 0L);
    }

    public long take(Aspect aspect, long amount) {
        long taken = Math.min(amount, this.getAmount(aspect));
        if (taken > 0) {
            long remaining = this.getAmount(aspect) - taken;
            if (remaining == 0) this.reserved.remove(aspect);
            else this.reserved.put(aspect, remaining);
        }
        return taken;
    }

    private List<AEEssentiaStack> getContents() {
        List<AEEssentiaStack> contents = new ArrayList<>();
        this.reserved.forEach((aspect, amount) -> contents.add(new AEEssentiaStack(aspect, amount)));
        return contents;
    }

    public void clear() {
        this.reserved.clear();
    }

    public void writeToNBT(NBTTagCompound data) {
        NBTTagList contents = new NBTTagList();
        for (AEEssentiaStack stack : this.getContents()) {
            NBTTagCompound stored = new NBTTagCompound();
            stack.writeToNBT(stored);
            contents.appendTag(stored);
        }
        data.setTag("tdiEssentiaReservations", contents);
    }

    public void readFromNBT(NBTTagCompound data) {
        this.reserved.clear();
        NBTTagList contents = data.getTagList("tdiEssentiaReservations", 10);
        for (int i = 0; i < contents.tagCount(); i++) {
            AEEssentiaStack stack = AEEssentiaStack.loadStackFromNBT(contents.getCompoundTagAt(i));
            this.reserved.merge(stack.getAspect(), stack.getStackSize(), Long::sum);
        }
    }
}
