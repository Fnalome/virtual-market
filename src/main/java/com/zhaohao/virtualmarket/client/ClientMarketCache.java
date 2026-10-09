package com.zhaohao.virtualmarket.client;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端缓存的价格表。
 *
 * <p>由 {@link com.zhaohao.virtualmarket.network.MarketSyncPacket} 填充，
 * 供两处使用：物品信息卡片（tooltip）读价格，交易界面读「有哪些物品」。
 *
 * <p><b>这里必须用 {@link LinkedHashMap}</b>：服务端是按「首次卖出的先后」发送的，
 * 而这个顺序就是界面里「加入时间」这一项排序的依据。换成 HashMap 顺序就丢了。
 *
 * <p><b>{@link #revision()} 是界面自动刷新的关键。</b>服务端每次成交后都会推一次价目表
 * （见 {@code MarketMenu#syncPrices}）。如果这一推<b>带来了新物品</b>，说明
 * 「可交易清单」变了 —— 打开着的 {@link MarketScreen} 必须据此重新提交一次搜索/排序，
 * 否则货架仍停留在旧清单上（旧清单里当然没有那个新 id），表现为
 * 「新物品明明已经能交易，格子里却看不见，要关掉手机重开才行」。
 */
public final class ClientMarketCache {

    private ClientMarketCache() {
    }

    private static volatile Map<ResourceLocation, Double> prices = new LinkedHashMap<>();

    /**
     * 「可交易清单」的版本号：每当 id 集合或其顺序发生变化就 +1。
     *
     * <p>只比价格变化（B/S 涨跌）<b>不算</b>变化 —— 那种情况货架不用重建，
     * 否则每买一次东西都会白跑一趟网络包。
     */
    private static volatile long revision;

    /** 收到同步包时调用。 */
    public static void accept(Map<ResourceLocation, Double> incoming) {
        Map<ResourceLocation, Double> next = new LinkedHashMap<>(incoming);
        if (catalogChanged(prices, next)) {
            revision++;
        }
        prices = next;
    }

    /** 断开连接时清空，避免把上个存档的价格带到下一个。 */
    public static void clear() {
        if (!prices.isEmpty()) {
            revision++;
        }
        prices = new LinkedHashMap<>();
    }

    /** 当前「可交易清单」版本号；与上次不同就说明该重建货架了。 */
    public static long revision() {
        return revision;
    }

    /** 两份价格表的「物品清单」是否不同（只看 id 与顺序，不看价格）。 */
    private static boolean catalogChanged(Map<ResourceLocation, Double> old,
                                          Map<ResourceLocation, Double> now) {
        if (old.size() != now.size()) {
            return true;
        }
        Iterator<ResourceLocation> a = old.keySet().iterator();
        Iterator<ResourceLocation> b = now.keySet().iterator();
        while (a.hasNext()) {
            if (!a.next().equals(b.next())) {
                return true;
            }
        }
        return false;
    }

    /** 该物品的价格；不知道则返回 null。 */
    public static Double priceOf(Item item) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(item);
        return id == null ? null : prices.get(id);
    }

    /** 全部已知物品 id，<b>按加入时间从早到晚</b>。 */
    public static List<ResourceLocation> allIds() {
        return new ArrayList<>(prices.keySet());
    }
}
