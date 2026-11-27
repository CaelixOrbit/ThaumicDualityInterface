package ThaumicDualityInterface.common.parts;

import java.io.IOException;
import java.util.List;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import ThaumicDualityInterface.client.EssentiaInterfaceButtons;
import ThaumicDualityInterface.common.item.ItemEssentiaPacket;
import ThaumicDualityInterface.inventory.AEEssentiaInventory;
import ThaumicDualityInterface.inventory.IAEEssentiaTank;
import ThaumicDualityInterface.inventory.IDualEssentiaHost;
import ThaumicDualityInterface.loader.ItemAndBlockHolder;
import ThaumicDualityInterface.util.DualHostSettings;
import ThaumicDualityInterface.util.DualityEssentiaInterface;
import appeng.api.config.Actionable;
import appeng.api.config.Upgrades;
import appeng.api.networking.IGridNode;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.helpers.ICustomButtonDataObject;
import appeng.helpers.ICustomButtonProvider;
import appeng.parts.misc.PartInterface;
import appeng.tile.inventory.AppEngInternalAEInventory;
import appeng.util.SettingsFrom;
import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import io.netty.buffer.ByteBuf;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.AspectList;
import thaumicenergistics.common.integration.tc.EssentiaTransportHelper;
import thaumicenergistics.common.storage.AEEssentiaStack;

public class PartEssentiaInterface extends PartInterface implements IDualEssentiaHost, ICustomButtonProvider {

    private final AppEngInternalAEInventory config = new AppEngInternalAEInventory(this, 6);
    private final DualityEssentiaInterface essentiaDuality = new DualityEssentiaInterface(this.getProxy(), this);
    private ICustomButtonDataObject customButtonDataObject;

    public PartEssentiaInterface(ItemStack is) {
        super(is);
        this.customButtonDataObject = new EssentiaInterfaceButtons(false);
    }

    @MENetworkEventSubscribe
    public void stateChange(final MENetworkChannelsChanged c) {
        essentiaDuality.onChannelStateChange(c);
        super.stateChange(c);
    }

    @MENetworkEventSubscribe
    public void stateChange(final MENetworkPowerStatusChange c) {
        essentiaDuality.onPowerStateChange(c);
        super.stateChange(c);
    }

    @Override
    public void gridChanged() {
        super.gridChanged();
        essentiaDuality.gridChanged();
    }

    @Override
    public void onNeighborChanged() {
        super.onNeighborChanged();
        essentiaDuality.wakeDevice();
    }

    @Override
    public DualityEssentiaInterface getDualityEssentia() {
        return essentiaDuality;
    }

    @Override
    public AEEssentiaInventory getInternalEssentia() {
        return essentiaDuality.getTanks();
    }

    @Override
    public AppEngInternalAEInventory getConfig() {
        return config;
    }

    @Override
    public void uploadSettings(SettingsFrom from, NBTTagCompound compound) {
        super.uploadSettings(from, compound);
        DualHostSettings.uploadSettings(this, compound);
        this.getHost()
            .markForUpdate();
    }

    @Override
    public NBTTagCompound downloadSettings(SettingsFrom from) {
        NBTTagCompound output = super.downloadSettings(from);
        DualHostSettings.downloadSettings(this, output);
        return output;
    }

    @Override
    public void writeToStream(ByteBuf data) throws IOException {
        super.writeToStream(data);
        for (int i = 0; i < config.getSizeInventory(); i++) {
            ByteBufUtils.writeItemStack(data, config.getStackInSlot(i));
        }
        getInternalEssentia().writeToBuf(data);
    }

    @Override
    public boolean readFromStream(ByteBuf data) throws IOException {
        super.readFromStream(data);
        boolean changed = false;
        for (int i = 0; i < config.getSizeInventory(); i++) {
            ItemStack stack = ByteBufUtils.readItemStack(data);
            if (!ItemStack.areItemStacksEqual(stack, config.getStackInSlot(i))) {
                config.setInventorySlotContents(i, stack);
                changed = true;
            }
        }
        essentiaDuality.loadConfigFromPacket(this.config);
        changed |= getInternalEssentia().readFromBuf(data);
        return changed;
    }

    @Override
    public void readFromNBT(NBTTagCompound data) {
        super.readFromNBT(data);
        config.readFromNBT(data, "ConfigInv");
        getInternalEssentia().readFromNBT(data, "EssentiaInv");
        essentiaDuality.getCraftingBuffer()
            .readFromNBT(data, "craftingBuffer");
        essentiaDuality.readCraftingCredits(data);
        essentiaDuality.loadConfigFromPacket(this.config);
    }

    @Override
    public void writeToNBT(NBTTagCompound data) {
        super.writeToNBT(data);
        config.writeToNBT(data, "ConfigInv");
        getInternalEssentia().writeToNBT(data, "EssentiaInv");
        essentiaDuality.getCraftingBuffer()
            .writeToNBT(data, "craftingBuffer");
        essentiaDuality.writeCraftingCredits(data);
    }

    @Override
    public int getInstalledUpgrades(final Upgrades u) {
        return getInterfaceDuality().getInstalledUpgrades(u);
    }

    @Override
    public void onEssentiaInventoryChanged(IAEEssentiaTank inv, int slot) {
        saveChanges();
        getTileEntity().markDirty();
        essentiaDuality.onEssentiaInventoryChanged(inv, slot);
    }

    @Override
    public void setConfig(int id, AEEssentiaStack essentia) {
        if (id >= 0 && id < 6) {
            this.config.setInventorySlotContents(
                id,
                ItemEssentiaPacket.newDisplayStack(essentia == null ? null : essentia.getAspect()));
            this.essentiaDuality.getConfig()
                .setEssentiaInSlot(id, this.essentiaDuality.getStandardEssentia(essentia));
        }
    }

    @Override
    public void setEssentiaInv(int id, AEEssentiaStack essentia) {
        if (id >= 0 && id < 6) {
            this.getInternalEssentia()
                .setEssentiaInSlot(id, essentia);
        }
    }

    @Override
    public void getDrops(final List<ItemStack> drops, final boolean wrenched) {
        this.essentiaDuality.addDrops(drops);
        super.getDrops(drops, wrenched);
    }

    @Override
    public TickingRequest getTickingRequest(final IGridNode node) {
        TickingRequest item = super.getTickingRequest(node);
        TickingRequest essentia = essentiaDuality.getTickingRequest(node);
        return new TickingRequest(
            Math.min(item.minTickRate, essentia.minTickRate),
            Math.max(item.maxTickRate, essentia.maxTickRate),
            false,
            true);
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int TicksSinceLastCall) {
        TileEntity tileEntity = this.getTileEntity();
        if (tileEntity != null && !tileEntity.getWorldObj().isRemote) {
            this.essentiaDuality.tickCount += TicksSinceLastCall;

            if (this.essentiaDuality.tickCount >= this.essentiaDuality.tickRate) {
                this.essentiaDuality.tickCount = 0;
                this.essentiaDuality.tickRate = DualityEssentiaInterface.TICK_RATE_IDLE;

                EssentiaTransportHelper.INSTANCE.takeEssentiaFromTransportNeighbors(
                    this,
                    tileEntity.getWorldObj(),
                    tileEntity.xCoord,
                    tileEntity.yCoord,
                    tileEntity.zCoord);
            }
        }

        TickRateModulation item = super.tickingRequest(node, TicksSinceLastCall);
        TickRateModulation essentia = essentiaDuality.tickingRequest(node, TicksSinceLastCall);

        if (item.ordinal() >= essentia.ordinal()) {
            return item;
        } else {
            return essentia;
        }
    }

    @Override
    public ItemStack getPrimaryGuiIcon() {
        return ItemAndBlockHolder.PART_ESSENTIA_INTERFACE.stack();
    }

    @Override
    public void writeCustomButtonData() {}

    @Override
    public void readCustomButtonData() {}

    @Override
    public void initCustomButtons(int guiLeft, int guiTop, int xSize, int ySize, int xOffset, int yOffset,
        List<GuiButton> buttonList) {
        if (customButtonDataObject != null)
            customButtonDataObject.initCustomButtons(guiLeft, guiTop, xSize, ySize, xOffset, yOffset, buttonList);
    }

    @SideOnly(Side.CLIENT)
    @Override
    public boolean actionPerformedCustomButtons(final GuiButton btn) {
        return customButtonDataObject != null && customButtonDataObject.actionPerformedCustomButtons(btn);
    }

    @Override
    public ICustomButtonDataObject getDataObject() {
        return customButtonDataObject;
    }

    @Override
    public void setDataObject(ICustomButtonDataObject dataObject) {
        customButtonDataObject = dataObject;
    }

    @Override
    public AspectList getAspects() {
        return essentiaDuality.getAspects();
    }

    @Override
    public void setAspects(AspectList aspects) {
        essentiaDuality.setAspects(aspects);
    }

    @Override
    public boolean doesContainerAccept(Aspect tag) {
        return essentiaDuality.doesContainerAccept(tag);
    }

    @Override
    public int addToContainer(Aspect tag, int amount) {
        return essentiaDuality.addToContainer(tag, amount);
    }

    @Override
    public boolean takeFromContainer(Aspect tag, int amount) {
        return essentiaDuality.takeFromContainer(tag, amount);
    }

    @Override
    public boolean takeFromContainer(AspectList ot) {
        return essentiaDuality.takeFromContainer(ot);
    }

    @Override
    public boolean doesContainerContainAmount(Aspect tag, int amount) {
        return essentiaDuality.doesContainerContainAmount(tag, amount);
    }

    @Override
    public boolean doesContainerContain(AspectList ot) {
        return essentiaDuality.doesContainerContain(ot);
    }

    @Override
    public int containerContains(Aspect tag) {
        return essentiaDuality.containerContains(tag);
    }

    @Override
    public boolean isConnectable(ForgeDirection face) {
        return essentiaDuality.isConnectable(face);
    }

    @Override
    public boolean canInputFrom(ForgeDirection face) {
        return face == this.getSide() && essentiaDuality.canInputFrom(face);
    }

    @Override
    public boolean canOutputTo(ForgeDirection face) {
        return essentiaDuality.canOutputTo(face);
    }

    @Override
    public void setSuction(Aspect aspect, int amount) {
        essentiaDuality.setSuction(aspect, amount);
    }

    @Override
    public Aspect getSuctionType(ForgeDirection face) {
        return essentiaDuality.getSuctionType(face);
    }

    @Override
    public int getSuctionAmount(ForgeDirection face) {
        return essentiaDuality.getSuctionAmount(face);
    }

    @Override
    public int takeEssentia(Aspect aspect, int amount, ForgeDirection face) {
        return essentiaDuality.takeEssentia(aspect, amount, face);
    }

    @Override
    public int addEssentia(Aspect aspect, int amount, ForgeDirection face, Actionable mode) {
        long acceptedAmount = essentiaDuality.addEssentia(aspect, amount, face, mode);
        if ((mode == Actionable.MODULATE) && (acceptedAmount > 0)) {
            this.essentiaDuality.tickRate = DualityEssentiaInterface.TICK_RATE_URGENT;
        }
        return (int) acceptedAmount;
    }

    @Override
    public int addEssentia(Aspect aspect, int amount, ForgeDirection face) {
        return essentiaDuality.addEssentia(aspect, amount, face);
    }

    @Override
    public Aspect getEssentiaType(ForgeDirection forgeDirection) {
        return essentiaDuality.getEssentiaType(forgeDirection);
    }

    @Override
    public int getEssentiaAmount(ForgeDirection forgeDirection) {
        return essentiaDuality.getEssentiaAmount(forgeDirection);
    }

    @Override
    public int getMinimumSuction() {
        return essentiaDuality.getMinimumSuction();
    }

    @Override
    public boolean renderExtendedTube() {
        return essentiaDuality.renderExtendedTube();
    }
}
