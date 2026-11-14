package logisticspipes.request;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.IFluidHandler;

import logisticspipes.modules.ModuleFluidSink;
import logisticspipes.modules.abstractmodules.LogisticsModule;
import logisticspipes.network.LPDataInputStream;
import logisticspipes.network.LPDataOutputStream;
import logisticspipes.pipes.PipeLogisticsChassi;
import logisticspipes.pipes.PipeSmartSatellite;
import logisticspipes.pipes.basic.CoreRoutedPipe;
import logisticspipes.pipes.basic.LogisticsTileGenericPipe;
import logisticspipes.routing.ExitRoute;
import logisticspipes.routing.IRouter;
import logisticspipes.utils.FluidIdentifier;
import logisticspipes.utils.item.ItemIdentifier;

/**
 * The fluids that went into overflow-mode Fluid Sinks on a network, for the Statistics Table's overflow tab: one line
 * per fluid, added up over every such sink, and under it one line per pipe that sent it. Each sink keeps its own log
 * ({@link ModuleFluidSink#getOverflowLog()}).
 */
public class OverflowFluids {

    public static class Entry {

        /** The fluid as LP's fluid container item, for its icon, name and to identify it when clearing. */
        public ItemIdentifier fluid;
        public long litres;
        public int deliveries;
        public long ticksAgo;
        /** How many overflow sinks took some. */
        public int sinks;
        /** The sink that took it last, to locate. */
        public int dimension;
        public int x, y, z;
        /**
         * Who sent it, most recent first. Not part of {@link #write}: the list packet sends these after all entries, so
         * a client from before senders were listed reads the entries and ignores the rest.
         */
        public List<Source> sources = new ArrayList<>();

        public void write(LPDataOutputStream out) throws IOException {
            out.writeItemIdentifier(fluid);
            out.writeLong(litres);
            out.writeInt(deliveries);
            out.writeLong(ticksAgo);
            out.writeInt(sinks);
            out.writeInt(dimension);
            out.writeInt(x);
            out.writeInt(y);
            out.writeInt(z);
        }

        public static Entry read(LPDataInputStream in) throws IOException {
            Entry e = new Entry();
            e.fluid = in.readItemIdentifier();
            e.litres = in.readLong();
            e.deliveries = in.readInt();
            e.ticksAgo = in.readLong();
            e.sinks = in.readInt();
            e.dimension = in.readInt();
            e.x = in.readInt();
            e.y = in.readInt();
            e.z = in.readInt();
            return e;
        }
    }

    /** One pipe that sent a fluid to overflow sinks. */
    public static class Source {

        /** The sending pipe is there; {@link #pipe} and maybe {@link #machine} say what it is. */
        public static final byte FOUND = 0;
        /** Sent before senders were kept. */
        public static final byte UNKNOWN = 1;
        /** Its chunk isn't loaded, so what is there can't be looked up. */
        public static final byte UNLOADED = 2;
        /** No pipe is there any more. */
        public static final byte GONE = 3;

        public byte state;
        public int dimension;
        public int x, y, z;
        public long litres;
        public int deliveries;
        public long ticksAgo;
        /** The sending pipe as an item, or null. */
        public ItemIdentifier pipe;
        /** The machine the pipe faces, as its pick-block item, or null. */
        public ItemIdentifier machine;
        public boolean hasMachine;
        public int machineX, machineY, machineZ;
        /** A chassis label's name or a satellite's ID, or empty. */
        public String note = "";

        public void write(LPDataOutputStream out) throws IOException {
            out.writeByte(state);
            out.writeInt(dimension);
            out.writeInt(x);
            out.writeInt(y);
            out.writeInt(z);
            out.writeLong(litres);
            out.writeInt(deliveries);
            out.writeLong(ticksAgo);
            out.writeItemIdentifier(pipe);
            out.writeItemIdentifier(machine);
            out.writeBoolean(hasMachine);
            out.writeInt(machineX);
            out.writeInt(machineY);
            out.writeInt(machineZ);
            out.writeUTF(note);
        }

        public static Source read(LPDataInputStream in) throws IOException {
            Source s = new Source();
            s.state = in.readByte();
            s.dimension = in.readInt();
            s.x = in.readInt();
            s.y = in.readInt();
            s.z = in.readInt();
            s.litres = in.readLong();
            s.deliveries = in.readInt();
            s.ticksAgo = in.readLong();
            s.pipe = in.readItemIdentifier();
            s.machine = in.readItemIdentifier();
            s.hasMachine = in.readBoolean();
            s.machineX = in.readInt();
            s.machineY = in.readInt();
            s.machineZ = in.readInt();
            s.note = in.readUTF();
            return s;
        }
    }

    /** Every logged fluid on the network reachable from this router, most recent first, with its senders. */
    public static List<Entry> collect(IRouter router) {
        Map<FluidIdentifier, Entry> byFluid = new LinkedHashMap<>();
        Map<FluidIdentifier, Map<ModuleFluidSink.Origin, Source>> sourcesByFluid = new HashMap<>();
        Map<ModuleFluidSink.Origin, Source> described = new HashMap<>();
        for (ModuleFluidSink sink : sinks(router)) {
            World world = sink.getSinkWorld();
            if (world == null) {
                continue;
            }
            long now = world.getTotalWorldTime();
            for (Map.Entry<FluidIdentifier, ModuleFluidSink.OverflowRecord> log : sink.getOverflowLog().entrySet()) {
                ModuleFluidSink.OverflowRecord record = log.getValue();
                long ago = Math.max(0, now - record.lastTime);
                Entry e = byFluid.get(log.getKey());
                if (e == null) {
                    e = new Entry();
                    e.fluid = log.getKey().getItemIdentifier();
                    e.ticksAgo = Long.MAX_VALUE;
                    byFluid.put(log.getKey(), e);
                }
                e.litres += record.litres;
                e.deliveries += record.deliveries;
                e.sinks++;
                if (ago < e.ticksAgo) {
                    e.ticksAgo = ago;
                    e.dimension = world.provider.dimensionId;
                    e.x = sink.getX();
                    e.y = sink.getY();
                    e.z = sink.getZ();
                }
                Map<ModuleFluidSink.Origin, Source> sources = sourcesByFluid
                        .computeIfAbsent(log.getKey(), k -> new LinkedHashMap<>());
                for (Map.Entry<ModuleFluidSink.Origin, ModuleFluidSink.Totals> from : record.sources.entrySet()) {
                    long sourceAgo = Math.max(0, now - from.getValue().lastTime);
                    Source s = sources.get(from.getKey());
                    if (s == null) {
                        s = describedCopy(from.getKey(), described);
                        s.ticksAgo = Long.MAX_VALUE;
                        sources.put(from.getKey(), s);
                    }
                    s.litres += from.getValue().litres;
                    s.deliveries += from.getValue().deliveries;
                    s.ticksAgo = Math.min(s.ticksAgo, sourceAgo);
                }
            }
        }
        List<Entry> entries = new ArrayList<>(byFluid.values());
        for (Map.Entry<FluidIdentifier, Entry> e : byFluid.entrySet()) {
            Map<ModuleFluidSink.Origin, Source> sources = sourcesByFluid.get(e.getKey());
            if (sources != null) {
                e.getValue().sources.addAll(sources.values());
                e.getValue().sources.sort((a, b) -> Long.compare(a.ticksAgo, b.ticksAgo));
            }
        }
        entries.sort((a, b) -> Long.compare(a.ticksAgo, b.ticksAgo));
        return entries;
    }

    /** A fresh source row for this sender, looking up what is there only once per collect. */
    private static Source describedCopy(ModuleFluidSink.Origin origin, Map<ModuleFluidSink.Origin, Source> described) {
        Source template = described.get(origin);
        if (template == null) {
            template = describe(origin);
            described.put(origin, template);
        }
        Source s = new Source();
        s.state = template.state;
        s.dimension = template.dimension;
        s.x = template.x;
        s.y = template.y;
        s.z = template.z;
        s.pipe = template.pipe;
        s.machine = template.machine;
        s.hasMachine = template.hasMachine;
        s.machineX = template.machineX;
        s.machineY = template.machineY;
        s.machineZ = template.machineZ;
        s.note = template.note;
        return s;
    }

    /** What is at a sender's position now: the pipe, the machine it faces, and its label or satellite ID. */
    private static Source describe(ModuleFluidSink.Origin origin) {
        Source s = new Source();
        s.dimension = origin.dim;
        s.x = origin.x;
        s.y = origin.y;
        s.z = origin.z;
        if (!origin.isKnown()) {
            s.state = Source.UNKNOWN;
            return s;
        }
        World world = DimensionManager.getWorld(origin.dim);
        if (world == null || !world.blockExists(origin.x, origin.y, origin.z)) {
            s.state = Source.UNLOADED;
            return s;
        }
        TileEntity tile = world.getTileEntity(origin.x, origin.y, origin.z);
        if (!(tile instanceof LogisticsTileGenericPipe)
                || !(((LogisticsTileGenericPipe) tile).pipe instanceof CoreRoutedPipe)) {
            s.state = Source.GONE;
            return s;
        }
        CoreRoutedPipe pipe = (CoreRoutedPipe) ((LogisticsTileGenericPipe) tile).pipe;
        s.state = Source.FOUND;
        s.pipe = pipe.item == null ? null : ItemIdentifier.get(new ItemStack(pipe.item));
        ForgeDirection dir;
        ItemStack labelIcon = null;
        if (pipe instanceof PipeSmartSatellite) {
            PipeSmartSatellite sat = (PipeSmartSatellite) pipe;
            s.note = "ID " + sat.satelliteId;
            dir = sat.getMachineFacing();
        } else {
            dir = CrafterLocator.machineSide(pipe);
            if (pipe instanceof PipeLogisticsChassi && ((PipeLogisticsChassi) pipe).hasLabelUpgrade()) {
                PipeLogisticsChassi chassis = (PipeLogisticsChassi) pipe;
                s.note = chassis.getLabel().getName();
                labelIcon = chassis.getLabel().getIcon();
            }
        }
        if (dir == null || dir == ForgeDirection.UNKNOWN) {
            dir = fluidNeighbour(world, origin);
        }
        if (dir != ForgeDirection.UNKNOWN) {
            s.hasMachine = true;
            s.machineX = origin.x + dir.offsetX;
            s.machineY = origin.y + dir.offsetY;
            s.machineZ = origin.z + dir.offsetZ;
            // Auto found a multiblock behind the bus or hatch the chassis faces; show that rather than the bus.
            ItemStack machine = labelIcon != null ? labelIcon
                    : CrafterLocator.machineStack(world, s.machineX, s.machineY, s.machineZ, dir);
            s.machine = machine == null || machine.getItem() == null ? null : ItemIdentifier.get(machine);
        }
        return s;
    }

    /** A neighbouring tank that isn't a pipe, for fluid pipes, which have no inventory to face. */
    private static ForgeDirection fluidNeighbour(World world, ModuleFluidSink.Origin origin) {
        for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS) {
            TileEntity tile = world
                    .getTileEntity(origin.x + side.offsetX, origin.y + side.offsetY, origin.z + side.offsetZ);
            if (tile instanceof IFluidHandler && !(tile instanceof LogisticsTileGenericPipe)) {
                return side;
            }
        }
        return ForgeDirection.UNKNOWN;
    }

    /** Forgets one fluid on every overflow sink of the network, or everything when {@code fluid} is null. */
    public static void clear(IRouter router, ItemIdentifier fluid) {
        FluidIdentifier ident = fluid == null ? null : FluidIdentifier.get(fluid);
        if (fluid != null && ident == null) {
            return;
        }
        for (ModuleFluidSink sink : sinks(router)) {
            sink.clearOverflowLog(ident);
        }
    }

    /** Forgets one sender of one fluid on every overflow sink of the network. */
    public static void clearSource(IRouter router, ItemIdentifier fluid, ModuleFluidSink.Origin origin) {
        FluidIdentifier ident = fluid == null ? null : FluidIdentifier.get(fluid);
        if (ident == null || origin == null) {
            return;
        }
        for (ModuleFluidSink sink : sinks(router)) {
            sink.clearOverflowSource(ident, origin);
        }
    }

    /** The Fluid Sink modules in every chassis reachable from this router, the router's own pipe included. */
    private static List<ModuleFluidSink> sinks(IRouter router) {
        List<ModuleFluidSink> found = new ArrayList<>();
        if (router == null) {
            return found;
        }
        Set<Integer> seen = new HashSet<>();
        addSinks(router, found, seen);
        for (ExitRoute route : router.getIRoutersByCost()) {
            if (route != null && route.destination != null) {
                addSinks(route.destination, found, seen);
            }
        }
        return found;
    }

    private static void addSinks(IRouter router, List<ModuleFluidSink> found, Set<Integer> seen) {
        if (!seen.add(router.getSimpleID())) {
            return;
        }
        CoreRoutedPipe pipe = router.getPipe();
        if (!(pipe instanceof PipeLogisticsChassi)) {
            return;
        }
        PipeLogisticsChassi chassis = (PipeLogisticsChassi) pipe;
        for (int slot = 0; slot < chassis.getChassiSize(); slot++) {
            LogisticsModule module = chassis.getModules().getSubModule(slot);
            if (module instanceof ModuleFluidSink) {
                found.add((ModuleFluidSink) module);
            }
        }
    }
}
