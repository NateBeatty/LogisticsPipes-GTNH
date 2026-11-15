package logisticspipes.routing.order;

import java.util.ArrayList;
import java.util.List;

import lombok.Getter;

public class LinkedLogisticsOrderList extends ArrayList<IOrderInfoProvider> {

    private static final long serialVersionUID = 4328359512757178338L;

    @Getter
    private final List<LinkedLogisticsOrderList> subOrders = new ArrayList<>();

    private List<IOrderInfoProvider> cachedList = null;
    private List<Float> cachedProgress = null;

    private void generateCache() {
        cachedList = new ArrayList<>();
        cachedList.addAll(this);
        for (LinkedLogisticsOrderList sub : subOrders) {
            cachedList.addAll(sub.getList());
        }
    }

    public List<IOrderInfoProvider> getList() {
        if (cachedList == null) {
            generateCache();
        }
        return cachedList;
    }

    /**
     * A frozen copy of this tree, for packets. Packets are written on the compressor thread while the main thread keeps
     * changing the live orders, which garbled the order list on the client.
     */
    public LinkedLogisticsOrderList snapshot() {
        LinkedLogisticsOrderList copy = new LinkedLogisticsOrderList();
        for (IOrderInfoProvider order : this) {
            copy.add(
                    new ClientSideOrderInfo(
                            order.getAsDisplayItem(),
                            order.isFinished(),
                            order.getType(),
                            order.isInProgress(),
                            order.getRouterId(),
                            new ArrayList<>(order.getProgresses()),
                            order.getMachineProgress(),
                            order.getTargetPosition(),
                            order.getTargetType()));
        }
        for (LinkedLogisticsOrderList sub : subOrders) {
            copy.subOrders.add(sub.snapshot());
        }
        return copy;
    }

    public int getTreeRootSize() {
        int subSize = 0;
        for (LinkedLogisticsOrderList sub : subOrders) {
            subSize += sub.getTreeRootSize();
        }
        return Math.max(size(), subSize);
    }

    public int getSubTreeRootSize() {
        int subSize = 0;
        for (LinkedLogisticsOrderList sub : subOrders) {
            subSize += sub.getTreeRootSize();
        }
        return subSize;
    }

    public void setWatched() {
        for (IOrderInfoProvider order : this) {
            order.setWatched();
        }
        for (LinkedLogisticsOrderList sub : subOrders) {
            sub.setWatched();
        }
    }

    private void createProgressCache() {
        cachedProgress = new ArrayList<>();
        for (IOrderInfoProvider order : this) {
            for (Float n : order.getProgresses()) {
                if (!cachedProgress.contains(n)) {
                    cachedProgress.add(n);
                }
            }
        }
    }

    public List<Float> getProgresses() {
        if (cachedProgress == null) {
            createProgressCache();
        }
        return cachedProgress;
    }
}
