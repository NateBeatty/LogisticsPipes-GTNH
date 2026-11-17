package logisticspipes.request;

import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;

import logisticspipes.interfaces.routing.IAdditionalTargetInformation;
import logisticspipes.interfaces.routing.IProvide;
import logisticspipes.interfaces.routing.IRequest;
import logisticspipes.interfaces.routing.IRequestFluid;
import logisticspipes.interfaces.routing.IRequestItems;
import logisticspipes.request.resources.FluidResource;
import logisticspipes.request.resources.IResource;
import logisticspipes.request.resources.ItemResource;
import logisticspipes.routing.ExitRoute;
import logisticspipes.routing.IRouter;
import logisticspipes.routing.order.CraftingJob;
import logisticspipes.routing.order.CraftingJobs;
import logisticspipes.routing.order.LinkedLogisticsOrderList;
import logisticspipes.utils.FinalPair;
import logisticspipes.utils.FluidIdentifier;
import logisticspipes.utils.IHavePriority;
import logisticspipes.utils.item.ItemIdentifier;
import logisticspipes.utils.item.ItemIdentifierStack;

public class RequestTree extends RequestTreeNode {

    public enum ActiveRequestType {
        Provide,
        Craft,
        AcceptPartial,
        SimulateOnly,
        LogMissing,
        LogUsed
    }

    public static final EnumSet<ActiveRequestType> defaultRequestFlags = EnumSet
            .of(ActiveRequestType.Provide, ActiveRequestType.Craft);
    private HashMap<FinalPair<IProvide, ItemIdentifier>, Integer> _promisetotals;

    public RequestTree(IResource requestType, RequestTree parent, EnumSet<ActiveRequestType> requestFlags,
            IAdditionalTargetInformation info) {
        super(requestType, parent, requestFlags, info);
    }

    private int getExistingPromisesFor(FinalPair<IProvide, ItemIdentifier> key) {
        if (_promisetotals == null) {
            _promisetotals = new HashMap<>();
        }
        Integer n = _promisetotals.get(key);
        if (n == null) {
            return 0;
        }
        return n;
    }

    /**
     * What a provider can't offer this tree: what the tree itself has promised from it, plus what a player request
     * being planned over several ticks has promised from it ({@link SlicedRequests#heldFor}).
     */
    public int getAllPromissesFor(IProvide provider, ItemIdentifier item) {
        FinalPair<IProvide, ItemIdentifier> key = new FinalPair<>(provider, item);
        return getExistingPromisesFor(key) + SlicedRequests.heldFor(this, key);
    }

    /** What this tree has promised from a provider, read without changing the tree. */
    int promisedFor(FinalPair<IProvide, ItemIdentifier> key) {
        if (_promisetotals == null) {
            return 0;
        }
        Integer n = _promisetotals.get(key);
        return n == null ? 0 : n;
    }

    public LinkedList<IExtraPromise> getExtrasFor(IResource item) {
        HashMap<IProvide, List<IExtraPromise>> extraMap = new HashMap<>();
        checkForExtras(item, extraMap);
        removeUsedExtras(item, extraMap);
        LinkedList<IExtraPromise> extras = new LinkedList<>();
        for (List<IExtraPromise> sublist : extraMap.values()) {
            extras.addAll(sublist);
        }
        return extras;
    }

    protected LinkedLogisticsOrderList fullFillAll() {
        return fullFill();
    }

    /**
     * Fulfils a planned request as one {@link CraftingJob}: every order it creates, on any pipe, is stamped with the
     * job so the request can be listed and cancelled as a whole. Joins the job already being worked on, if any.
     *
     * @param itemsOneLevelDown true when the tree's root is a placeholder whose children are the requested items
     */
    private static LinkedLogisticsOrderList fullFillAsJob(RequestTree tree, List<ItemIdentifierStack> requested,
            IRouter requester, boolean itemsOneLevelDown) {
        boolean joined = CraftingJobs.current() != null;
        CraftingJob job = CraftingJobs.beginRequest(requested, requester);
        CraftingJob previous = CraftingJobs.enter(job);
        LinkedLogisticsOrderList list;
        try {
            list = tree.fullFillAll();
        } finally {
            CraftingJobs.exit(previous);
        }
        List<LinkedLogisticsOrderList> rootLevels = itemsOneLevelDown ? list.getSubOrders()
                : Collections.singletonList(list);
        CraftingJobs.endRequest(job, joined, rootLevels);
        return list;
    }

    private static IRouter routerOf(IRequest requester) {
        return requester == null ? null : requester.getRouter();
    }

    public void sendMissingMessage(RequestLog log) {
        Map<IResource, Integer> missing = new HashMap<>();
        buildMissingMap(missing);
        log.handleMissingItems(RequestTreeNode.shrinkToList(missing));
    }

    public void sendUsedMessage(RequestLog log) {
        Map<IResource, Integer> used = new HashMap<>();
        Map<IResource, Integer> missing = new HashMap<>();
        buildUsedMap(used, missing);
        log.handleSucessfullRequestOfList(RequestTreeNode.shrinkToList(used), new LinkedLogisticsOrderList());
        log.handleMissingItems(RequestTreeNode.shrinkToList(missing));
    }

    protected void promiseAdded(IPromise promise) {
        FinalPair<IProvide, ItemIdentifier> key = new FinalPair<>(promise.getProvider(), promise.getItemType());
        if (_promisetotals == null) {
            _promisetotals = new HashMap<>();
        }
        _promisetotals.put(key, getExistingPromisesFor(key) + promise.getAmount());
    }

    protected void promiseRemoved(IPromise promise) {
        FinalPair<IProvide, ItemIdentifier> key = new FinalPair<>(promise.getProvider(), promise.getItemType());
        int r = getExistingPromisesFor(key) - promise.getAmount();
        if (r == 0) {
            _promisetotals.remove(key);
        } else {
            _promisetotals.put(key, r);
        }
    }

    public static class workWeightedSorter implements Comparator<ExitRoute> {

        public final double distanceWeight;

        public workWeightedSorter(double distanceWeight) {
            this.distanceWeight = distanceWeight;
        }

        @Override
        public int compare(ExitRoute o1, ExitRoute o2) {
            int c;
            if (o1.destination.getPipe() instanceof IHavePriority) {
                if (o2.destination.getPipe() instanceof IHavePriority) {
                    c = ((IHavePriority) o2.destination.getCachedPipe()).getPriority()
                            - ((IHavePriority) o1.destination.getCachedPipe()).getPriority();
                    if (c != 0) {
                        return c;
                    }
                } else {
                    return -1;
                }
            } else {
                if (o2.destination.getPipe() instanceof IHavePriority) {
                    return 1;
                }
            }

            return Double.compare(sortKey(o1), sortKey(o2));
        }

        // Compared as doubles: routes missing a direction flag (e.g. through a BC iron pipe) carry
        // Integer.MAX_VALUE as that direction's distance, and the old int arithmetic clamped on them, breaking the
        // comparator contract (TimSort "Comparison method violates its general contract!").
        private double sortKey(ExitRoute route) {
            // GetLoadFactor*64 should be an integer anyway.
            double key = Math.floor(route.destination.getCachedPipe().getLoadFactor() * 64);
            if (distanceWeight != 0) {
                // Requested items travel from the provider back to the requester, so rank by that direction.
                key += Math.floor(route.destinationDistanceToRoot * 64) * distanceWeight;
            }
            return key;
        }

        /**
         * Sorts the routes in the same order as {@link #compare}, but works out each route's priority and load once
         * instead of on every comparison: a sort compares each route many times, and asking a pipe for its load factor
         * is not free.
         */
        public void sort(List<ExitRoute> routes) {
            int n = routes.size();
            if (n < 2) {
                return;
            }
            Keyed[] keyed = new Keyed[n];
            for (int i = 0; i < n; i++) {
                keyed[i] = new Keyed(routes.get(i));
            }
            Arrays.sort(keyed, (a, b) -> {
                if (a.hasPriority != b.hasPriority) {
                    return a.hasPriority ? -1 : 1;
                }
                if (a.hasPriority && a.priority != b.priority) {
                    return Integer.compare(b.priority, a.priority);
                }
                return Double.compare(a.key, b.key);
            });
            for (int i = 0; i < n; i++) {
                routes.set(i, keyed[i].route);
            }
        }

        private final class Keyed {

            final ExitRoute route;
            final boolean hasPriority;
            final int priority;
            final double key;

            Keyed(ExitRoute route) {
                this.route = route;
                hasPriority = route.destination.getPipe() instanceof IHavePriority;
                priority = hasPriority ? ((IHavePriority) route.destination.getCachedPipe()).getPriority() : 0;
                key = sortKey(route);
            }
        }
    }

    public static boolean request(List<ItemIdentifierStack> items, IRequestItems requester, RequestLog log,
            EnumSet<ActiveRequestType> requestFlags, IAdditionalTargetInformation info) {
        Map<IResource, Integer> messages = new HashMap<>();
        RequestTree tree = new RequestTree(
                new ItemResource(
                        new ItemIdentifierStack(ItemIdentifier.get(Item.getItemFromBlock(Blocks.stone), 0, null), 0),
                        requester),
                null,
                requestFlags,
                info);
        boolean isDone = true;
        for (ItemIdentifierStack stack : items) {
            ItemIdentifier item = stack.getItem();
            Integer count = messages.get(item);
            if (count == null) {
                count = 0;
            }
            count += stack.getStackSize();
            ItemResource req = new ItemResource(stack, requester);
            messages.put(req, count);
            RequestTree node = new RequestTree(req, tree, requestFlags, info);
            isDone = isDone && node.isDone();
        }
        if (isDone) {
            // The root here is a placeholder with one child per requested item, so each item's own orders are one
            // level down.
            LinkedLogisticsOrderList list = fullFillAsJob(tree, items, routerOf(requester), true);
            if (log != null) {
                log.handleSucessfullRequestOfList(RequestTreeNode.shrinkToList(messages), list);
            }
            return true;
        } else {
            if (log != null) {
                tree.logFailedRequestTree(log);
            }
            return false;
        }
    }

    /**
     * {@link #request(List, IRequestItems, RequestLog, EnumSet, IAdditionalTargetInformation)} for a player, planned
     * over several ticks ({@link SlicedRequests}).
     */
    public static void requestSliced(EntityPlayer player, List<ItemIdentifierStack> items, IRequestItems requester,
            RequestLog log) {
        SlicedRequests.submit(player, describe(items), () -> {
            Map<IResource, Integer> messages = new HashMap<>();
            RequestTree tree = new RequestTree(
                    new ItemResource(
                            new ItemIdentifierStack(
                                    ItemIdentifier.get(Item.getItemFromBlock(Blocks.stone), 0, null),
                                    0),
                            requester),
                    null,
                    RequestTree.defaultRequestFlags,
                    null);
            boolean isDone = true;
            for (ItemIdentifierStack stack : items) {
                ItemIdentifier item = stack.getItem();
                Integer count = messages.get(item);
                if (count == null) {
                    count = 0;
                }
                count += stack.getStackSize();
                ItemResource req = new ItemResource(stack, requester);
                messages.put(req, count);
                RequestTree node = new RequestTree(req, tree, RequestTree.defaultRequestFlags, null);
                isDone = isDone && node.isDone();
            }
            if (isDone) {
                return () -> {
                    if (!tree.stillProvidable()) {
                        return SlicedRequests.Result.STALE;
                    }
                    LinkedLogisticsOrderList list = fullFillAsJob(tree, items, routerOf(requester), true);
                    if (log != null) {
                        log.handleSucessfullRequestOfList(RequestTreeNode.shrinkToList(messages), list);
                    }
                    return SlicedRequests.Result.PLACED;
                };
            }
            SlicedRequests.DeferredLog missing = new SlicedRequests.DeferredLog();
            tree.logFailedRequestTree(missing);
            return () -> {
                missing.replayTo(log);
                return SlicedRequests.Result.MISSING;
            };
        });
    }

    /**
     * {@link #request(ItemIdentifierStack, IRequestItems, RequestLog, IAdditionalTargetInformation)} for a player,
     * planned over several ticks ({@link SlicedRequests}).
     */
    public static void requestSliced(EntityPlayer player, ItemIdentifierStack item, IRequestItems requester,
            RequestLog log) {
        SlicedRequests.submit(player, describe(item), () -> {
            ItemResource req = new ItemResource(item, requester);
            RequestTree tree = new RequestTree(req, null, RequestTree.defaultRequestFlags, null);
            if (tree.isDone()) {
                return () -> {
                    if (!tree.stillProvidable()) {
                        return SlicedRequests.Result.STALE;
                    }
                    LinkedLogisticsOrderList list = fullFillAsJob(
                            tree,
                            Collections.singletonList(item.clone()),
                            routerOf(requester),
                            false);
                    if (log != null) {
                        log.handleSucessfullRequestOf(req.copyForDisplayWith(item.getStackSize()), list);
                    }
                    return SlicedRequests.Result.PLACED;
                };
            }
            tree.recurseFailedRequestTree();
            SlicedRequests.DeferredLog missing = new SlicedRequests.DeferredLog();
            tree.sendMissingMessage(missing);
            return () -> {
                missing.replayTo(log);
                return SlicedRequests.Result.MISSING;
            };
        });
    }

    /**
     * {@link #simulate} for a player, worked out over several ticks ({@link SlicedRequests}). Places nothing.
     *
     * @param then runs on the server thread once the log has been given the result
     */
    public static void simulateSliced(EntityPlayer player, ItemIdentifierStack item, IRequestItems requester,
            RequestLog log, Runnable then) {
        SlicedRequests.submit(player, "preview of " + describe(item), () -> {
            RequestTree tree = new RequestTree(
                    new ItemResource(item, requester),
                    null,
                    RequestTree.defaultRequestFlags,
                    null);
            if (!tree.isDone()) {
                tree.recurseFailedRequestTree();
            }
            SlicedRequests.DeferredLog result = new SlicedRequests.DeferredLog();
            tree.sendUsedMessage(result);
            return () -> {
                result.replayTo(log);
                then.run();
                return SlicedRequests.Result.SHOWN;
            };
        });
    }

    /** [Request DIAG]: what a request asked for. */
    static String describe(ItemIdentifierStack item) {
        return item.getStackSize() + "x " + item.getItem().getFriendlyName();
    }

    static String describe(List<ItemIdentifierStack> items) {
        if (items.isEmpty()) {
            return "nothing";
        }
        return items.size() == 1 ? describe(items.get(0))
                : items.size() + " kinds of item, first " + describe(items.get(0));
    }

    public static int request(ItemIdentifierStack item, IRequestItems requester, RequestLog log, boolean acceptPartial,
            boolean simulateOnly, boolean logMissing, boolean logUsed, EnumSet<ActiveRequestType> requestFlags,
            IAdditionalTargetInformation info) {
        ItemResource req = new ItemResource(item, requester);
        RequestTree tree = new RequestTree(req, null, requestFlags, info);
        if (!simulateOnly && (tree.isDone() || ((tree.getPromiseAmount() > 0) && acceptPartial))) {
            LinkedLogisticsOrderList list = fullFillAsJob(
                    tree,
                    Collections.singletonList(item.clone()),
                    routerOf(requester),
                    false);
            if (log != null) {
                log.handleSucessfullRequestOf(req.copyForDisplayWith(item.getStackSize()), list);
            }
            return tree.getPromiseAmount();
        } else {
            if (log != null) {
                boolean missingWanted = log.wantsMissingItems();
                if (!tree.isDone() && missingWanted) {
                    tree.recurseFailedRequestTree();
                }
                if (logMissing && missingWanted) {
                    tree.sendMissingMessage(log);
                }
                if (logUsed) {
                    tree.sendUsedMessage(log);
                }
            }
            return tree.getPromiseAmount();
        }
    }

    public static boolean request(ItemIdentifierStack item, IRequestItems requester, RequestLog log,
            IAdditionalTargetInformation info) {
        return RequestTree
                .request(item, requester, log, false, false, true, false, RequestTree.defaultRequestFlags, info)
                == item.getStackSize();
    }

    public static int requestPartial(ItemIdentifierStack item, IRequestItems requester,
            IAdditionalTargetInformation info) {
        return RequestTree
                .request(item, requester, null, true, false, true, false, RequestTree.defaultRequestFlags, info);
    }

    public static int simulate(ItemIdentifierStack item, IRequestItems requester, RequestLog log) {
        return RequestTree
                .request(item, requester, log, true, true, false, true, RequestTree.defaultRequestFlags, null);
    }

    public static int requestFluidPartial(FluidIdentifier liquid, int amount, IRequestFluid pipe, RequestLog log) {
        return RequestTree.requestFluid(liquid, amount, pipe, log, true, null);
    }

    /**
     * {@link #requestFluidPartial(FluidIdentifier, int, IRequestFluid, RequestLog)} with target information, so the
     * orders it places say which crafter slot they are for (a Smart Satellite shared by several recipes needs it).
     */
    public static int requestFluidPartial(FluidIdentifier liquid, int amount, IRequestFluid pipe, RequestLog log,
            IAdditionalTargetInformation info) {
        return RequestTree.requestFluid(liquid, amount, pipe, log, true, info);
    }

    public static boolean requestFluid(FluidIdentifier liquid, int amount, IRequestFluid pipe, RequestLog log) {
        return RequestTree.requestFluid(liquid, amount, pipe, log, false, null) == amount;
    }

    private static int requestFluid(FluidIdentifier liquid, int amount, IRequestFluid pipe, RequestLog log,
            boolean acceptPartial, IAdditionalTargetInformation info) {
        FluidResource req = new FluidResource(liquid, amount, pipe);
        RequestTree request = new RequestTree(req, null, RequestTree.defaultRequestFlags, info);
        if (request.isDone() || acceptPartial) {
            fullFillAsJob(
                    request,
                    Collections.singletonList(liquid.getItemIdentifier().makeStack(amount)),
                    routerOf(pipe),
                    false);
            if (log != null) {
                log.handleSucessfullRequestOf(req.copyForDisplayWith(req.getRequestedAmount()), null);
            }
            return request.getPromiseAmount();
        } else {
            if (log != null) {
                request.sendMissingMessage(log);
            }
            return request.getPromiseAmount();
        }
    }
}
