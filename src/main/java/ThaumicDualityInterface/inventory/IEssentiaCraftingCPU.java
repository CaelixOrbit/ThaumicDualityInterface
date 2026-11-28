package ThaumicDualityInterface.inventory;

import java.util.List;

import appeng.api.config.Actionable;
import thaumcraft.api.aspects.Aspect;
import thaumicenergistics.common.storage.AEEssentiaStack;

public interface IEssentiaCraftingCPU {

    String getEssentiaCraftingId();

    boolean isEssentiaCraftingAvailable();

    boolean reserveCraftingEssentia(String craftingId, List<AEEssentiaStack> essentias);

    long takeCraftingEssentia(Aspect aspect, long amount, Actionable mode);
}
