package logisticspipes.routing;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import logisticspipes.LogisticsPipes;
import logisticspipes.config.Configs;
import logisticspipes.proxy.SimpleServiceLocator;
import logisticspipes.ticks.RoutingTableUpdateThread;

/**
 * Counts routing table rebuilds, switched on with the routingRebuilds debug config. Logs one [Routing DIAG] line every
 * 20 server ticks (with the real time they took) while anything happened or any router is still out of date, and
 * nothing while the network is settled.
 * Only counts: routing behaves the same with it on or off.
 */
public final class RoutingRebuildStats {

    /** Who asked for a rebuild that ran on the calling thread instead of a routing thread. */
    public static final int ITEM = 0; // hasRoute, getExitFor: items entering a router
    public static final int TABLE = 1; // getRouteTable
    public static final int COSTS = 2; // getIRoutersByCost: requests, sinks, providers
    public static final int DISTANCE = 3; // getDistanceTo: buffer choice, isReachable
    public static final int TICK = 4; // pipe tick with routing threads off (multiThreadNumber = 0)
    private static final String[] CALLER_NAMES = { "items", "table", "costs", "distance", "tick" };

    private static final AtomicLong[] forcedCount = newCounters(CALLER_NAMES.length);
    private static final AtomicLong[] forcedNanos = newCounters(CALLER_NAMES.length);
    private static final AtomicLong edits = new AtomicLong();
    private static final AtomicLong queued = new AtomicLong();
    private static final AtomicLong backgroundBuilt = new AtomicLong();
    private static final AtomicLong backgroundNanos = new AtomicLong();
    private static final AtomicLong backgroundSkipped = new AtomicLong();
    private static final AtomicLong discarded = new AtomicLong();
    private static final AtomicLong discardedNanos = new AtomicLong();

    private static int ticks = 0;
    private static long lastReportNanos = 0;

    private RoutingRebuildStats() {}

    private static AtomicLong[] newCounters(int n) {
        AtomicLong[] a = new AtomicLong[n];
        for (int i = 0; i < n; i++) {
            a[i] = new AtomicLong();
        }
        return a;
    }

    public static boolean enabled() {
        return Configs.DEBUG_ROUTING_REBUILDS;
    }

    /** A change to the network was flooded (every router reached is now out of date). */
    public static void edit() {
        edits.incrementAndGet();
    }

    /** A rebuild job was put on the routing threads' queue. */
    public static void queued() {
        queued.incrementAndGet();
    }

    /** A rebuild ran on the calling thread (usually the server thread). */
    public static void forced(ServerRouter router, int caller, long nanos) {
        forcedCount[caller].incrementAndGet();
        forcedNanos[caller].addAndGet(nanos);
        if (nanos > slowestForcedNanos) {
            noteSlowestForced(router, caller, nanos);
        }
    }

    /** A queued job built a table on a routing thread. */
    public static void backgroundBuilt(ServerRouter router, long nanos) {
        backgroundBuilt.incrementAndGet();
        backgroundNanos.addAndGet(nanos);
        if (nanos > slowestBackgroundNanos) {
            noteSlowestBackground(router, nanos);
        }
    }

    // Slowest single rebuild in the current window. Unsynchronized reads above are only a quick filter.
    private static volatile long slowestForcedNanos = 0;
    private static int slowestForcedCaller = 0;
    private static String slowestForcedRouter = null;
    private static volatile long slowestBackgroundNanos = 0;
    private static String slowestBackgroundRouter = null;

    private static synchronized void noteSlowestForced(ServerRouter router, int caller, long nanos) {
        if (nanos > slowestForcedNanos) {
            slowestForcedNanos = nanos;
            slowestForcedCaller = caller;
            slowestForcedRouter = router.describeForStats();
        }
    }

    private static synchronized void noteSlowestBackground(ServerRouter router, long nanos) {
        if (nanos > slowestBackgroundNanos) {
            slowestBackgroundNanos = nanos;
            slowestBackgroundRouter = router.describeForStats();
        }
    }

    /** Reads and clears the slowest-rebuild fields; empty when nothing was rebuilt in the window. */
    private static synchronized String takeSlowest() {
        StringBuilder sb = new StringBuilder();
        if (slowestForcedRouter != null) {
            sb.append(" | slowest forced: ").append(ms(slowestForcedNanos)).append(" ms (")
                    .append(CALLER_NAMES[slowestForcedCaller]).append(") at ").append(slowestForcedRouter);
        }
        if (slowestBackgroundRouter != null) {
            sb.append(" | slowest background: ").append(ms(slowestBackgroundNanos)).append(" ms at ")
                    .append(slowestBackgroundRouter);
        }
        slowestForcedNanos = 0;
        slowestForcedRouter = null;
        slowestBackgroundNanos = 0;
        slowestBackgroundRouter = null;
        return sb.toString();
    }

    /** A queued job found its router already up to date (rebuilt by an earlier job or by a forced rebuild). */
    public static void backgroundSkipped() {
        backgroundSkipped.incrementAndGet();
    }

    /** A table was built, but the network changed again meanwhile, so the result was thrown away. */
    public static void discarded(long nanos) {
        discarded.incrementAndGet();
        discardedNanos.addAndGet(nanos);
    }

    /** Called every server tick; logs every 20 ticks. */
    public static void serverTick() {
        if (!enabled()) {
            return;
        }
        if (++ticks < 20) {
            return;
        }
        ticks = 0;
        long now = System.nanoTime();
        long elapsedNanos = lastReportNanos == 0 ? 0 : now - lastReportNanos;
        lastReportNanos = now;

        int stale = 0;
        int routers = 0;
        List<IRouter> all = SimpleServiceLocator.routerManager.getRouters();
        for (IRouter r : all) {
            if (r instanceof ServerRouter) {
                routers++;
                if (((ServerRouter) r).isRouteTableStale()) {
                    stale++;
                }
            }
        }

        long e = edits.getAndSet(0);
        long q = queued.getAndSet(0);
        long bb = backgroundBuilt.getAndSet(0);
        long bn = backgroundNanos.getAndSet(0);
        long bs = backgroundSkipped.getAndSet(0);
        long d = discarded.getAndSet(0);
        long dn = discardedNanos.getAndSet(0);
        long[] fc = new long[CALLER_NAMES.length];
        long[] fn = new long[CALLER_NAMES.length];
        long forcedTotal = 0;
        long forcedTotalNanos = 0;
        for (int i = 0; i < CALLER_NAMES.length; i++) {
            fc[i] = forcedCount[i].getAndSet(0);
            fn[i] = forcedNanos[i].getAndSet(0);
            forcedTotal += fc[i];
            forcedTotalNanos += fn[i];
        }

        String slowest = takeSlowest(); // taken every window so a quiet one can't carry it into the next

        if (e == 0 && q == 0 && bb == 0 && bs == 0 && d == 0 && forcedTotal == 0 && stale == 0) {
            return; // settled and quiet
        }

        StringBuilder sb = new StringBuilder("[Routing DIAG] last 20 ticks (")
                .append(String.format("%.1f", elapsedNanos / 1e9)).append(" s): edits=").append(e).append(" stale=")
                .append(stale)
                .append('/').append(routers).append(" queue=").append(RoutingTableUpdateThread.size())
                .append(" | forced=").append(forcedTotal).append(" (").append(ms(forcedTotalNanos)).append(" ms):");
        for (int i = 0; i < CALLER_NAMES.length; i++) {
            if (fc[i] > 0) {
                sb.append(' ').append(CALLER_NAMES[i]).append('=').append(fc[i]).append(" (").append(ms(fn[i]))
                        .append(" ms)");
            }
        }
        sb.append(" | background: queued=").append(q).append(" built=").append(bb).append(" (").append(ms(bn))
                .append(" ms) skipped=").append(bs).append(" | discarded=").append(d).append(" (").append(ms(dn))
                .append(" ms)");
        sb.append(slowest);
        LogisticsPipes.log.info(sb.toString());
    }

    private static long ms(long nanos) {
        return nanos / 1_000_000L;
    }
}
