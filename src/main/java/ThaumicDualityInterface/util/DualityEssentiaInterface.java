package ThaumicDualityInterface.util;

import static appeng.util.item.AEFluidStackType.FLUID_STACK_TYPE;
import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;
import static thaumicenergistics.common.storage.AEEssentiaStackType.ESSENTIA_STACK_TYPE;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import ThaumicDualityInterface.common.item.ItemEssentiaPacket;
import ThaumicDualityInterface.inventory.AEEssentiaInventory;
import ThaumicDualityInterface.inventory.IAEEssentiaInventory;
import ThaumicDualityInterface.inventory.IAEEssentiaTank;
import ThaumicDualityInterface.inventory.IEssentiaCraftingCPU;
import appeng.api.config.Actionable;
import appeng.api.config.Upgrades;
import appeng.api.implementations.IUpgradeableHost;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.MachineSource;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IStorageMonitorable;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.util.IConfigManager;
import appeng.core.settings.TickRates;
import appeng.helpers.IInterfaceHost;
import appeng.me.GridAccessException;
import appeng.me.helpers.AENetworkProxy;
import appeng.me.storage.MEMonitorPassThrough;
import appeng.me.storage.NullInventory;
import appeng.util.ConfigManager;
import appeng.util.IConfigManagerHost;
import appeng.util.Platform;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.AspectList;
import thaumcraft.api.aspects.IAspectContainer;
import thaumcraft.api.aspects.IEssentiaTransport;
import thaumicenergistics.api.tiles.IEssentiaTransportWithSimulate;
import thaumicenergistics.common.storage.AEEssentiaStack;

public class DualityEssentiaInterface implements IGridTickable, IStorageMonitorable, IAEEssentiaInventory,
    IUpgradeableHost, IConfigManagerHost, IAspectContainer, IEssentiaTransportWithSimulate {

    public static final int NUMBER_OF_TANKS = 6;
    public static final long TANK_CAPACITY = 64;
    private final ConfigManager cm = new ConfigManager(this);
    private final AENetworkProxy gridProxy;
    private final IInterfaceHost iHost;
    private final BaseActionSource mySource;
    private final AEEssentiaInventory craftingBuffer = new AEEssentiaInventory(this, 32, Integer.MAX_VALUE);
    private final AEEssentiaInventory tanks = new AEEssentiaInventory(this, NUMBER_OF_TANKS, (int) TANK_CAPACITY);
    private final AEEssentiaInventory config = new AEEssentiaInventory(this, NUMBER_OF_TANKS, Integer.MAX_VALUE);
    private final Map<String, Map<Aspect, Long>> craftingCredits = new LinkedHashMap<>();
    private final AEEssentiaStack[] requireWork;
    private final Map<IAEStackType<?>, MEMonitorPassThrough<?>> monitorMap;
    private boolean hasConfig = false;
    private int isWorking = -1;
    private int suctionAmount = 8;
    public static final int TICK_RATE_IDLE = 15, TICK_RATE_URGENT = TickRates.Interface.getMin();
    public int tickCount = 0;
    public int tickRate = TICK_RATE_IDLE;

    public DualityEssentiaInterface(final AENetworkProxy networkProxy, final IInterfaceHost ih) {
        this.gridProxy = networkProxy;
        this.gridProxy.setFlags(GridFlags.REQUIRE_CHANNEL);
        this.iHost = ih;
        this.mySource = new MachineSource(this.iHost);
        this.monitorMap = new IdentityHashMap<>();
        for (IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
            MEMonitorPassThrough<?> monitor = new MEMonitorPassThrough(new NullInventory<>(), type);
            monitor.setChangeSource(mySource);
            this.monitorMap.put(type, monitor);
        }
        this.requireWork = new AEEssentiaStack[NUMBER_OF_TANKS];
        for (int i = 0; i < NUMBER_OF_TANKS; ++i) {
            this.requireWork[i] = null;
        }
    }

    public AEEssentiaInventory getCraftingBuffer() {
        return this.craftingBuffer;
    }

    public boolean canInjectIntoCraftingBuffer(List<AEEssentiaStack> essentias) {
        Map<Aspect, Long> spaceByAspect = new IdentityHashMap<>();
        int emptySlots = 0;
        long capacity = this.craftingBuffer.getMaxCapacity();
        for (int i = 0; i < this.craftingBuffer.getSlots(); i++) {
            AEEssentiaStack existing = this.craftingBuffer.getEssentiaInSlot(i);
            if (existing == null) {
                emptySlots++;
            } else {
                spaceByAspect.putIfAbsent(existing.getAspect(), capacity - existing.getStackSize());
            }
        }
        for (AEEssentiaStack essentia : essentias) {
            long amount = essentia.getStackSize();
            if (amount <= 0) continue;
            Aspect aspect = essentia.getAspect();
            Long space = spaceByAspect.get(aspect);
            if (space == null) {
                if (emptySlots == 0) return false;
                emptySlots--;
                space = capacity;
            }
            if (amount > space) return false;
            spaceByAspect.put(aspect, space - amount);
        }
        return true;
    }

    public void injectIntoCraftingBuffer(AEEssentiaStack essentia) {
        if (essentia == null || essentia.getStackSize() <= 0) return;
        long remaining = essentia.getStackSize();
        for (int i = 0; i < this.craftingBuffer.getSlots(); i++) {
            AEEssentiaStack existing = this.craftingBuffer.getEssentiaInSlot(i);
            if (existing != null && existing.getAspect() == essentia.getAspect()) {
                existing.incStackSize(remaining);
                return;
            }
        }
        for (int i = 0; i < this.craftingBuffer.getSlots(); i++) {
            if (this.craftingBuffer.getEssentiaInSlot(i) == null) {
                this.craftingBuffer.setEssentiaInSlot(i, essentia.copy());
                return;
            }
        }
    }

    public void addCraftingCredit(String craftingId, List<AEEssentiaStack> essentias) {
        Map<Aspect, Long> credit = this.craftingCredits.computeIfAbsent(craftingId, ignored -> new LinkedHashMap<>());
        for (AEEssentiaStack stack : essentias) {
            credit.merge(stack.getAspect(), stack.getStackSize(), Long::sum);
        }
        this.saveChanges();
        this.notifyNeighbors();
    }

    public void clearCraftingCredit(String craftingId) {
        if (this.craftingCredits.remove(craftingId) != null) this.saveChanges();
    }

    private IEssentiaCraftingCPU findCraftingCPU(String craftingId) {
        if (!this.gridProxy.isActive()) return null;
        try {
            for (ICraftingCPU cpu : this.gridProxy.getCrafting()
                .getCpus()) {
                if (cpu instanceof IEssentiaCraftingCPU essentiaCPU
                    && craftingId.equals(essentiaCPU.getEssentiaCraftingId())
                    && essentiaCPU.isEssentiaCraftingAvailable()) {
                    return essentiaCPU;
                }
            }
        } catch (GridAccessException ignored) {}
        return null;
    }

    public int getCraftingEssentiaAmount(Aspect aspect) {
        if (aspect == null) return 0;
        long amount = 0;
        for (Map.Entry<String, Map<Aspect, Long>> credit : this.craftingCredits.entrySet()) {
            IEssentiaCraftingCPU cpu = this.findCraftingCPU(credit.getKey());
            if (cpu != null) {
                long available = cpu.takeCraftingEssentia(
                    aspect,
                    credit.getValue()
                        .getOrDefault(aspect, 0L),
                    Actionable.SIMULATE);
                amount = Math.min(Integer.MAX_VALUE, amount + Math.min(Integer.MAX_VALUE, available));
            }
        }
        return (int) amount;
    }

    public AspectList getCraftingEssentiaAspects() {
        AspectList list = new AspectList();
        for (Map.Entry<String, Map<Aspect, Long>> credit : this.craftingCredits.entrySet()) {
            IEssentiaCraftingCPU cpu = this.findCraftingCPU(credit.getKey());
            if (cpu != null) {
                for (Map.Entry<Aspect, Long> quota : credit.getValue()
                    .entrySet()) {
                    long amount = cpu.takeCraftingEssentia(quota.getKey(), quota.getValue(), Actionable.SIMULATE);
                    if (amount > 0) addAspectWithSaturation(list, quota.getKey(), amount);
                }
            }
        }
        return list;
    }

    public int takeCraftingEssentia(Aspect aspect, int amount) {
        int remaining = amount;
        Iterator<Map.Entry<String, Map<Aspect, Long>>> credits = this.craftingCredits.entrySet()
            .iterator();
        while (remaining > 0 && credits.hasNext()) {
            Map.Entry<String, Map<Aspect, Long>> credit = credits.next();
            IEssentiaCraftingCPU cpu = this.findCraftingCPU(credit.getKey());
            if (cpu != null) {
                long quota = credit.getValue()
                    .getOrDefault(aspect, 0L);
                int taken = (int) cpu.takeCraftingEssentia(aspect, Math.min(remaining, quota), Actionable.MODULATE);
                if (taken > 0) {
                    if (taken == quota) credit.getValue()
                        .remove(aspect);
                    else credit.getValue()
                        .put(aspect, quota - taken);
                    if (credit.getValue()
                        .isEmpty()) credits.remove();
                    remaining -= taken;
                }
            }
        }
        if (remaining != amount) this.saveChanges();
        return amount - remaining;
    }

    public void writeCraftingCredits(NBTTagCompound data) {
        NBTTagList credits = new NBTTagList();
        for (Map.Entry<String, Map<Aspect, Long>> credit : this.craftingCredits.entrySet()) {
            NBTTagCompound task = new NBTTagCompound();
            task.setString("craftingId", credit.getKey());
            NBTTagList amounts = new NBTTagList();
            for (Map.Entry<Aspect, Long> quota : credit.getValue()
                .entrySet()) {
                NBTTagCompound stored = new NBTTagCompound();
                new AEEssentiaStack(quota.getKey(), quota.getValue()).writeToNBT(stored);
                amounts.appendTag(stored);
            }
            task.setTag("amounts", amounts);
            credits.appendTag(task);
        }
        data.setTag("tdiCraftingCredits", credits);
    }

    public void readCraftingCredits(NBTTagCompound data) {
        this.craftingCredits.clear();
        NBTTagList credits = data.getTagList("tdiCraftingCredits", 10);
        for (int i = 0; i < credits.tagCount(); i++) {
            NBTTagCompound task = credits.getCompoundTagAt(i);
            Map<Aspect, Long> credit = new LinkedHashMap<>();
            NBTTagList amounts = task.getTagList("amounts", 10);
            for (int j = 0; j < amounts.tagCount(); j++) {
                AEEssentiaStack stack = AEEssentiaStack.loadStackFromNBT(amounts.getCompoundTagAt(j));
                credit.put(stack.getAspect(), stack.getStackSize());
            }
            this.craftingCredits.put(task.getString("craftingId"), credit);
        }
    }

    public AEEssentiaStack getStandardEssentia(AEEssentiaStack essentia) {
        if (essentia == null) {
            return null;
        } else {
            return new AEEssentiaStack(essentia.getAspect(), 1);
        }
    }

    public AEEssentiaStack getStandardEssentia(Aspect aspect) {
        if (aspect == null) {
            return null;
        } else {
            return new AEEssentiaStack(aspect, 1);
        }
    }

    public void loadConfigFromPacket(IInventory packet) {
        for (int i = 0; i < packet.getSizeInventory(); i++) {
            Aspect aspect = ItemEssentiaPacket.getAspect(packet.getStackInSlot(i));
            config.setEssentiaInSlot(i, this.getStandardEssentia(aspect));
        }
    }

    public void onChannelStateChange(final MENetworkChannelsChanged c) {
        this.notifyNeighbors();
    }

    public void onPowerStateChange(final MENetworkPowerStatusChange c) {
        this.notifyNeighbors();
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void gridChanged() {
        try {
            for (var entry : this.monitorMap.entrySet()) {
                MEMonitorPassThrough<?> monitor = entry.getValue();
                IMEMonitor internal = this.gridProxy.getStorage()
                    .getMEMonitor(entry.getKey());
                monitor.setInternal(internal);
            }
        } catch (final GridAccessException gae) {
            for (var monitor : this.monitorMap.values()) {
                monitor.setInternal(new NullInventory<>());
            }
        }
        this.notifyNeighbors();
    }

    public void writeToNBT(NBTTagCompound data) {
        this.tanks.writeToNBT(data, "storage");
        this.config.writeToNBT(data, "config");
        if (this.craftingBuffer != null) {
            this.craftingBuffer.writeToNBT(data, "craftingBuffer");
        }
        this.writeCraftingCredits(data);
    }

    public void readFromNBT(NBTTagCompound data) {
        this.config.readFromNBT(data, "config");
        this.tanks.readFromNBT(data, "storage");
        if (this.craftingBuffer != null) {
            this.craftingBuffer.readFromNBT(data, "craftingBuffer");
        }
        this.readCraftingCredits(data);
        this.readConfig();
    }

    public AEEssentiaInventory getConfig() {
        return this.config;
    }

    public AEEssentiaInventory getTanks() {
        return this.tanks;
    }

    private IMEMonitor<AEEssentiaStack> getEssentiaGrid() {
        if (!this.gridProxy.isActive()) return null;

        try {
            return (IMEMonitor<AEEssentiaStack>) gridProxy.getStorage()
                .getMEMonitor(ESSENTIA_STACK_TYPE);
        } catch (GridAccessException e) {
            return null;
        }
    }

    @Override
    public int getInstalledUpgrades(Upgrades u) {
        return 0;
    }

    public boolean hasWorkToDo() {
        for (AEEssentiaStack requiredWork : this.requireWork) {
            if (requiredWork != null) {
                return true;
            }
        }
        return false;
    }

    private boolean updateStorage() {
        boolean didSomething = false;
        for (int i = 0; i < NUMBER_OF_TANKS; ++i) {
            if (this.requireWork[i] != null) {
                didSomething = this.usePlan(i) || didSomething;
            }
        }
        return didSomething;
    }

    private boolean usePlan(int slot) {
        AEEssentiaStack work = this.requireWork[slot];
        this.isWorking = slot;
        boolean changed = false;
        IMEMonitor<AEEssentiaStack> dest = getEssentiaGrid();
        if (dest == null) {
            this.isWorking = -1;
            return false;
        }
        AEEssentiaStack toStore;
        if (work.getStackSize() > 0L) {
            long simulatedFill = this.tanks
                .injectEssentia(slot, work.getAspect(), work.getStackSize(), Actionable.SIMULATE);
            if (simulatedFill != work.getStackSize()) {
                changed = true;
            } else if (dest.getStorageList()
                .findPrecise(work) != null) {
                    toStore = (AEEssentiaStack) dest.extractItems(work, Actionable.MODULATE, this.mySource);
                    if (toStore != null) {
                        changed = true;
                        long filled = this.tanks
                            .injectEssentia(slot, toStore.getAspect(), toStore.getStackSize(), Actionable.MODULATE);
                        if (filled != toStore.getStackSize()) {
                            throw new IllegalStateException("Bad attempt at managing essentia tanks. ( fill )");
                        }
                    }
                }
        } else if (work.getStackSize() < 0L) {
            toStore = work.copy();
            toStore.setStackSize(-toStore.getStackSize());
            long simulatedDrain = this.tanks
                .extractEssentia(slot, toStore.getAspect(), toStore.getStackSize(), Actionable.SIMULATE);
            if (simulatedDrain == toStore.getStackSize()) {
                AEEssentiaStack notStored = (AEEssentiaStack) dest
                    .injectItems(toStore, Actionable.MODULATE, this.mySource);
                long amountInjected = toStore.getStackSize() - (notStored == null ? 0L : notStored.getStackSize());
                if (amountInjected > 0L) {
                    changed = true;
                    long removed = this.tanks
                        .extractEssentia(slot, toStore.getAspect(), amountInjected, Actionable.MODULATE);
                    if (removed != amountInjected) {
                        throw new IllegalStateException("Bad attempt at managing essentia tanks. ( drain )");
                    }
                }
            } else {
                changed = true;
            }
        }
        if (changed) {
            this.updatePlan(slot);
        }
        this.isWorking = -1;
        return changed;
    }

    private void updatePlan(int slot) {
        AEEssentiaStack req = this.config.getEssentiaInSlot(slot);
        AEEssentiaStack stored = this.tanks.getEssentiaInSlot(slot);
        AEEssentiaStack work;
        if (req == null && stored != null && stored.getStackSize() > 0L) {
            work = stored.copy();
            this.requireWork[slot] = work.setStackSize(-work.getStackSize());
        } else {
            if (req != null) {
                if (stored == null || stored.getStackSize() == 0L) {
                    this.requireWork[slot] = req.copy();
                    this.requireWork[slot].setStackSize(TANK_CAPACITY);
                    return;
                }
                if (!req.getAspect()
                    .equals(stored.getAspect())) {
                    work = stored.copy();
                    this.requireWork[slot] = work.setStackSize(-work.getStackSize());
                    return;
                }
                if (stored.getStackSize() < TANK_CAPACITY) {
                    this.requireWork[slot] = req.copy();
                    this.requireWork[slot].setStackSize(TANK_CAPACITY - stored.getStackSize());
                    return;
                }
            }
            this.requireWork[slot] = null;
        }
    }

    @Override
    public void onEssentiaInventoryChanged(IAEEssentiaTank inventory, int slot) {
        if (inventory == this.tanks) {
            this.saveChanges();
        }
        if (this.isWorking != slot) {
            boolean had;
            if (inventory == this.config) {
                had = this.hasConfig;
                this.readConfig();
                if (had != this.hasConfig) {
                    this.notifyNeighbors();
                }
            } else if (inventory == this.tanks) {
                had = this.hasWorkToDo();
                this.updatePlan(slot);
                boolean now = this.hasWorkToDo();
                if (!had && now) {
                    try {
                        this.gridProxy.getTick()
                            .alertDevice(this.gridProxy.getNode());
                    } catch (GridAccessException ignored) {}
                }
            }
        }
    }

    @Override
    public AEEssentiaInventory getInternalEssentia() {
        return this.tanks;
    }

    private void readConfig() {
        this.hasConfig = false;
        for (int i = 0; i < this.config.getSlots(); ++i) {
            if (this.config.getEssentiaInSlot(i) != null) {
                this.hasConfig = true;
                break;
            }
        }
        boolean had = this.hasWorkToDo();
        for (int x = 0; x < NUMBER_OF_TANKS; ++x) this.updatePlan(x);
        boolean has = this.hasWorkToDo();
        if (!had && has) {
            try {
                this.gridProxy.getTick()
                    .alertDevice(this.gridProxy.getNode());
            } catch (GridAccessException ignored) {}
        }
        this.notifyNeighbors();
    }

    private int addToContainer(Aspect tag, int amount, Actionable mode) {
        IMEMonitor<AEEssentiaStack> grid = getEssentiaGrid();
        if (grid == null || tag == null || amount <= 0) return amount;

        AEEssentiaStack toAdd = new AEEssentiaStack(tag, amount);
        AEEssentiaStack leftover = grid.injectItems(toAdd, mode, this.mySource);
        return leftover == null ? 0 : (int) leftover.getStackSize();
    }

    @Override
    public int addToContainer(Aspect tag, int amount) {
        return this.addToContainer(tag, amount, Actionable.MODULATE);
    }

    @Override
    public boolean takeFromContainer(Aspect tag, int amount) {
        if (tag == null || amount <= 0) return false;
        if (!this.doesContainerContainAmount(tag, amount)) return false;
        int remaining = amount;
        if (this.craftingBuffer != null) {
            for (int i = 0; i < this.craftingBuffer.getSlots(); i++) {
                AEEssentiaStack stack = this.craftingBuffer.getEssentiaInSlot(i);
                if (stack != null && stack.getAspect() == tag) {
                    int extractable = (int) Math.min(remaining, stack.getStackSize());
                    stack.decStackSize(extractable);
                    if (stack.getStackSize() <= 0) {
                        this.craftingBuffer.setEssentiaInSlot(i, null);
                    }
                    this.saveChanges();
                    remaining -= extractable;
                    if (remaining <= 0) {
                        this.notifyNeighbors();
                        return true;
                    }
                }
            }
        }
        if (remaining > 0) {
            boolean success = this.tanks.takeFromContainer(tag, remaining);
            if (success) this.notifyNeighbors();
            return success;
        }
        return true;
    }

    @Override
    public boolean takeFromContainer(AspectList ot) {
        return this.tanks.takeFromContainer(ot);
    }

    @Override
    public boolean doesContainerAccept(Aspect tag) {
        return true;
    }

    @Override
    public int containerContains(Aspect tag) {
        if (tag == null) return 0;
        long count = 0;
        if (this.craftingBuffer != null) {
            for (int i = 0; i < this.craftingBuffer.getSlots(); i++) {
                AEEssentiaStack stack = this.craftingBuffer.getEssentiaInSlot(i);
                if (stack != null && stack.getAspect() == tag) count += stack.getStackSize();
            }
        }
        count += this.tanks.containerContains(tag);
        return (int) Math.min(count, Integer.MAX_VALUE);
    }

    @Override
    public boolean doesContainerContainAmount(Aspect tag, int amount) {
        return this.containerContains(tag) >= amount;
    }

    @Override
    public boolean doesContainerContain(AspectList ot) {
        return this.tanks.doesContainerContain(ot);
    }

    @Override
    public AspectList getAspects() {
        AspectList list = new AspectList();
        if (this.craftingBuffer != null) {
            for (int i = 0; i < this.craftingBuffer.getSlots(); i++) {
                AEEssentiaStack stack = this.craftingBuffer.getEssentiaInSlot(i);
                if (stack != null && stack.getStackSize() > 0 && stack.getAspect() != null) {
                    addAspectWithSaturation(list, stack.getAspect(), stack.getStackSize());
                }
            }
        }
        AspectList tankList = this.tanks.getAspects();
        if (tankList != null && tankList.getAspects() != null) {
            for (Aspect aspect : tankList.getAspects()) {
                if (aspect != null) {
                    addAspectWithSaturation(list, aspect, tankList.getAmount(aspect));
                }
            }
        }
        return list;
    }

    private static void addAspectWithSaturation(AspectList list, Aspect aspect, long amount) {
        long remaining = (long) Integer.MAX_VALUE - list.getAmount(aspect);
        int amountToAdd = (int) Math.min(amount, remaining);
        list.add(aspect, amountToAdd);
    }

    @Override
    public void setAspects(AspectList aspects) {
        this.tanks.setAspects(aspects);
    }

    @Override
    public boolean isConnectable(ForgeDirection face) {
        return true;
    }

    @Override
    public boolean canInputFrom(ForgeDirection face) {
        return true;
    }

    @Override
    public boolean canOutputTo(ForgeDirection face) {
        return true;
    }

    @Override
    public void setSuction(Aspect aspect, int amount) {}

    @Override
    public Aspect getSuctionType(ForgeDirection face) {
        return null;
    }

    @Override
    public int getSuctionAmount(ForgeDirection face) {
        return this.suctionAmount;
    }

    @Override
    public int takeEssentia(Aspect aspect, int amount, ForgeDirection face) {
        if (this.takeFromContainer(aspect, amount)) {
            return amount;
        }
        return 0;
    }

    @Override
    public int addEssentia(Aspect aspect, int amount, ForgeDirection face, Actionable mode) {
        int leftover = this.addToContainer(aspect, amount, mode);
        return amount - leftover;
    }

    @Override
    public int addEssentia(Aspect aspect, int amount, ForgeDirection face) {
        return this.addEssentia(aspect, amount, face, Actionable.MODULATE);
    }

    protected Aspect getNeighborWantedAspect(ForgeDirection face) {
        if (face == ForgeDirection.UNKNOWN) return null;
        TileEntity tile = this.iHost.getTileEntity();
        if (tile == null || tile.getWorldObj() == null) return null;
        TileEntity neighbor = tile.getWorldObj()
            .getTileEntity(tile.xCoord + face.offsetX, tile.yCoord + face.offsetY, tile.zCoord + face.offsetZ);
        if (neighbor instanceof IEssentiaTransport) {
            return ((IEssentiaTransport) neighbor).getSuctionType(face.getOpposite());
        }
        return null;
    }

    @Override
    public Aspect getEssentiaType(ForgeDirection face) {
        Aspect wantedAspect = this.getNeighborWantedAspect(face);
        if (wantedAspect != null) {
            if (this.craftingBuffer.containerContains(wantedAspect) > 0
                || this.tanks.containerContains(wantedAspect) > 0) {
                return wantedAspect;
            }
            return null;
        }
        if (this.craftingBuffer != null) {
            for (int i = 0; i < this.craftingBuffer.getSlots(); i++) {
                AEEssentiaStack stack = this.craftingBuffer.getEssentiaInSlot(i);
                if (stack != null && stack.getStackSize() > 0 && stack.getAspect() != null) {
                    return stack.getAspect();
                }
            }
        }
        for (int i = 0; i < this.tanks.getSlots(); i++) {
            AEEssentiaStack stack = this.tanks.getEssentiaInSlot(i);
            if (stack != null && stack.getStackSize() > 0 && stack.getAspect() != null) {
                return stack.getAspect();
            }
        }
        return null;
    }

    @Override
    public int getEssentiaAmount(ForgeDirection face) {
        Aspect type = getEssentiaType(face);
        return type != null ? this.containerContains(type) : 0;
    }

    @Override
    public int getMinimumSuction() {
        return 1;
    }

    @Override
    public boolean renderExtendedTube() {
        return false;
    }

    @Override
    public TickingRequest getTickingRequest(IGridNode node) {
        return new TickingRequest(
            TickRates.Interface.getMin(),
            TickRates.Interface.getMax(),
            !this.hasWorkToDo(),
            true);
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int TicksSinceLastCall) {
        if (!this.gridProxy.isActive()) return TickRateModulation.SLEEP;
        boolean couldDoWork = this.updateStorage();
        if (this.hasWorkToDo()) {
            return couldDoWork ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
        }
        if (this.tickRate == TICK_RATE_URGENT) {
            return TickRateModulation.URGENT;
        }
        return TickRateModulation.SLOWER;
    }

    public void notifyNeighbors() {
        this.wakeDevice();
        TileEntity te = this.iHost.getTileEntity();
        if (te != null && te.getWorldObj() != null) {
            Platform.notifyBlocksOfNeighbors(te.getWorldObj(), te.xCoord, te.yCoord, te.zCoord);
        }
    }

    public void wakeDevice() {
        if (this.gridProxy.isActive()) {
            try {
                this.gridProxy.getTick()
                    .wakeDevice(this.gridProxy.getNode());
            } catch (GridAccessException ignored) {}
        }
    }

    public void saveChanges() {
        this.iHost.saveChanges();
    }

    @Override
    public TileEntity getTile() {
        return (TileEntity) (this.iHost instanceof TileEntity ? this.iHost : null);
    }

    @Override
    public IInventory getInventoryByName(String name) {
        return iHost.getInventoryByName(name);
    }

    public IAspectContainer getEssentiaInventoryByName(String name) {
        return name.equals("config") ? this.config : null;
    }

    @Override
    public IConfigManager getConfigManager() {
        return this.cm;
    }

    @Override
    public void updateSetting(IConfigManager manager, Enum settingName, Enum newValue) {}

    @Override
    public IMEMonitor<IAEItemStack> getItemInventory() {
        if (this.hasConfig) {
            return null;
        }
        return (IMEMonitor<IAEItemStack>) this.monitorMap.get(ITEM_STACK_TYPE);
    }

    @Override
    public IMEMonitor<IAEFluidStack> getFluidInventory() {
        if (this.hasConfig) {
            return null;
        }
        return (IMEMonitor<IAEFluidStack>) this.monitorMap.get(FLUID_STACK_TYPE);
    }

    @Nullable
    @Override
    public IMEMonitor<?> getMEMonitor(@NotNull IAEStackType<?> type) {
        if (type == ITEM_STACK_TYPE) {
            return this.getItemInventory();
        } else if (type == FLUID_STACK_TYPE) {
            return this.getFluidInventory();
        }
        if (this.hasConfig) {
            return null;
        }
        return this.monitorMap.get(type);
    }

    public void addDrops(final List<ItemStack> drops) {
        for (int i = 0; i < NUMBER_OF_TANKS; i++) {
            ItemStack is = ItemEssentiaPacket.newStack(this.tanks.getEssentiaInSlot(i));
            if (is != null) {
                drops.add(is);
            }
        }
        for (int i = 0; i < this.craftingBuffer.getSlots(); i++) {
            ItemStack is = ItemEssentiaPacket.newStack(this.craftingBuffer.getEssentiaInSlot(i));
            if (is != null) {
                drops.add(is);
            }
        }
    }
}
