package logisticspipes.network.packets.pipe;

import java.io.IOException;

import net.minecraft.entity.player.EntityPlayer;

import logisticspipes.modules.ModuleSmartCrafter;
import logisticspipes.network.LPDataInputStream;
import logisticspipes.network.LPDataOutputStream;
import logisticspipes.network.abstractpackets.ModernPacket;
import logisticspipes.utils.item.ItemIdentifierStack;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

/**
 * The crafting module's settings plus the ones only the Smart Crafter has, so opening its gui takes one packet.
 */
@Accessors(chain = true)
public class SmartCrafterUpdatePacket extends CraftingPipeUpdatePacket {

    @Getter
    @Setter
    private int[] outputRole = new int[ModuleSmartCrafter.OUTPUT_SLOTS];

    @Getter
    @Setter
    private int[] outputChance = new int[ModuleSmartCrafter.OUTPUT_SLOTS];

    @Getter
    @Setter
    private int[] outputSatelliteId = new int[ModuleSmartCrafter.OUTPUT_SLOTS];

    /** Litres per slot, ingredients then results; above zero marks the slot as a fluid. */
    @Getter
    @Setter
    private int[] fluidAmount = new int[9 + ModuleSmartCrafter.OUTPUT_SLOTS];

    @Getter
    @Setter
    private boolean cleanupEnabled = true;

    @Getter
    @Setter
    private boolean ignoreDurability;

    @Getter
    @Setter
    private boolean sharedOutputSatellites;

    @Getter
    @Setter
    private boolean pauseNewRequests;

    /** One of {@code ModuleSmartCrafter.STATUS_*}; a snapshot from when this was sent. */
    @Getter
    @Setter
    private int status;

    /** What {@link #status} is about, when it names an item; otherwise null. */
    @Getter
    @Setter
    private ItemIdentifierStack statusItem;

    @Getter
    @Setter
    private int setsReleased;

    public SmartCrafterUpdatePacket(int id) {
        super(id);
    }

    @Override
    public void processPacket(EntityPlayer player) {
        ModuleSmartCrafter module = this.getLogisticsModule(player, ModuleSmartCrafter.class);
        if (module == null) {
            return;
        }
        module.handleCraftingUpdatePacket(this);
        module.handleSmartUpdatePacket(this);
    }

    @Override
    public void writeData(LPDataOutputStream data) throws IOException {
        super.writeData(data);
        data.writeIntegerArray(outputRole);
        data.writeIntegerArray(outputChance);
        data.writeIntegerArray(outputSatelliteId);
        data.writeIntegerArray(fluidAmount);
        data.writeBoolean(cleanupEnabled);
        data.writeBoolean(ignoreDurability);
        data.writeBoolean(sharedOutputSatellites);
        data.writeInt(status);
        data.writeBoolean(statusItem != null);
        if (statusItem != null) {
            data.writeItemIdentifierStack(statusItem);
        }
        data.writeInt(setsReleased);
        data.writeBoolean(pauseNewRequests);
    }

    @Override
    public void readData(LPDataInputStream data) throws IOException {
        super.readData(data);
        outputRole = data.readIntegerArray();
        outputChance = data.readIntegerArray();
        outputSatelliteId = data.readIntegerArray();
        fluidAmount = data.readIntegerArray();
        cleanupEnabled = data.readBoolean();
        ignoreDurability = data.readBoolean();
        sharedOutputSatellites = data.readBoolean();
        status = data.readInt();
        statusItem = data.readBoolean() ? data.readItemIdentifierStack() : null;
        setsReleased = data.readInt();
        pauseNewRequests = data.readBoolean();
    }

    @Override
    public ModernPacket template() {
        return new SmartCrafterUpdatePacket(getId());
    }
}
