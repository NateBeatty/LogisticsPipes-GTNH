package logisticspipes.network.packets.block;

import java.io.IOException;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;

import cpw.mods.fml.client.FMLClientHandler;
import logisticspipes.gui.GuiStatistics;
import logisticspipes.network.LPDataInputStream;
import logisticspipes.network.LPDataOutputStream;
import logisticspipes.network.abstractpackets.ModernPacket;
import logisticspipes.request.OverflowFluids;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

/** The server's answer to {@link RequestOverflowFluids}. */
@Accessors(chain = true)
public class OverflowFluidList extends ModernPacket {

    @Getter
    @Setter
    private List<OverflowFluids.Entry> entries;

    public OverflowFluidList(int id) {
        super(id);
    }

    @Override
    public void processPacket(EntityPlayer player) {
        if (FMLClientHandler.instance().getClient().currentScreen instanceof GuiStatistics) {
            ((GuiStatistics) FMLClientHandler.instance().getClient().currentScreen).handleOverflowList(entries);
        }
    }

    @Override
    public void writeData(LPDataOutputStream data) throws IOException {
        data.writeList(entries, (out, entry) -> entry.write(out));
        // Each entry's senders, after all entries: a client from before senders were listed stops reading above and
        // ignores this, so it keeps working with this server.
        for (OverflowFluids.Entry entry : entries) {
            data.writeList(entry.sources, (out, source) -> source.write(out));
        }
    }

    @Override
    public void readData(LPDataInputStream data) throws IOException {
        entries = data.readList(OverflowFluids.Entry::read);
        if (entries == null) {
            return;
        }
        for (OverflowFluids.Entry entry : entries) {
            if (data.available() <= 0) {
                break; // a server from before senders were listed
            }
            List<OverflowFluids.Source> sources = data.readList(OverflowFluids.Source::read);
            if (sources != null) {
                entry.sources = sources;
            }
        }
    }

    @Override
    public ModernPacket template() {
        return new OverflowFluidList(getId());
    }
}
