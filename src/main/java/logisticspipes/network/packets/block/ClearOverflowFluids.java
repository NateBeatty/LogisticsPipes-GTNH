package logisticspipes.network.packets.block;

import java.io.IOException;

import net.minecraft.entity.player.EntityPlayer;

import logisticspipes.blocks.stats.LogisticsStatisticsTileEntity;
import logisticspipes.modules.ModuleFluidSink;
import logisticspipes.network.LPDataInputStream;
import logisticspipes.network.LPDataOutputStream;
import logisticspipes.network.abstractpackets.CoordinatesPacket;
import logisticspipes.network.abstractpackets.ModernPacket;
import logisticspipes.pipes.basic.CoreRoutedPipe;
import logisticspipes.request.OverflowFluids;
import logisticspipes.utils.item.ItemIdentifier;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

/**
 * Clears the Statistics Table's overflow list: one fluid on every overflow sink of the table's network, or the whole
 * list when no fluid is given. Only the log is cleared; nothing in the sinks' tanks is touched.
 */
@Accessors(chain = true)
public class ClearOverflowFluids extends CoordinatesPacket {

    /** The fluid's container item, or null for all. */
    @Getter
    @Setter
    private ItemIdentifier fluid;

    /** With {@link #fluid}: forget only this sender of it. Null for the whole fluid. */
    @Getter
    @Setter
    private ModuleFluidSink.Origin source;

    public ClearOverflowFluids(int id) {
        super(id);
    }

    @Override
    public void writeData(LPDataOutputStream data) throws IOException {
        super.writeData(data);
        data.writeBoolean(fluid != null);
        if (fluid != null) {
            data.writeItemIdentifier(fluid);
        }
        // Appended, so a server from before senders were listed still reads the fluid (and clears all of it).
        data.writeBoolean(source != null);
        if (source != null) {
            data.writeInt(source.dim);
            data.writeInt(source.x);
            data.writeInt(source.y);
            data.writeInt(source.z);
        }
    }

    @Override
    public void readData(LPDataInputStream data) throws IOException {
        super.readData(data);
        fluid = data.readBoolean() ? data.readItemIdentifier() : null;
        source = null;
        if (data.available() > 0 && data.readBoolean()) {
            source = new ModuleFluidSink.Origin(data.readInt(), data.readInt(), data.readInt(), data.readInt());
        }
    }

    @Override
    public void processPacket(EntityPlayer player) {
        LogisticsStatisticsTileEntity tile = this.getTile(player.getEntityWorld(), LogisticsStatisticsTileEntity.class);
        CoreRoutedPipe pipe = tile == null ? null : tile.getConnectedPipe();
        if (pipe == null) {
            return;
        }
        if (fluid != null && source != null) {
            OverflowFluids.clearSource(pipe.getRouter(), fluid, source);
        } else {
            OverflowFluids.clear(pipe.getRouter(), fluid);
        }
    }

    @Override
    public ModernPacket template() {
        return new ClearOverflowFluids(getId());
    }
}
