package com.zhaohao.virtualmarket.client;

import com.zhaohao.virtualmarket.market.MarketKey;
import com.zhaohao.virtualmarket.network.MarketSyncPacket;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端缓存的价格表。
 *
 * <p>由 {@link MarketSyncPacket} 填充，供两处使用：物品信息卡片（tooltip）读价格，
 * 交易界面读「有哪些商品」。
 *
 * <p><b>键由展示栈现算</b>：包子里只带展示栈，客户端用同一个
 * {@link MarketKey#of(ItemStack)} 重算出身份键。这样既省带宽，也不会出现两端算法漂移 ——
 * 前提是变体规则已经同步过：服务端在推价目表之前会先发 {@code VariantRulesPacket}
 * （见 {@code MarketMenu#pushPrices}），所以这里拿到的规则一定就是服务端那份。
 *
 * <p><b>这里必须用 {@link LinkedHashMap}</b>：服务端是按「首次卖出的先后」发送的，
 * 而这个顺序就是界面里「加入时间」这一项排序的依据。换成 HashMap 顺序就丢了。
 *
 * <p><b>{@link #revision()} 是界面自动刷新的关键。</b>服务端每次成交后都会推一次价目表
 * （见 {@code MarketMenu#syncPrices}）。如果这一推<b>带来了新商品</b>，说明
 * 「可交易清单」变了 —— 打开着的 {@link MarketScreen} 必须据此重新提交一次搜索/排序，
 * 否则货架仍停留在旧清单上，表现为「新物品明明已经能交易，格子里却看不见」。
 */
public final class ClientMarketCache {

    private ClientMarketCache() {
    }

    /** 一件商品：展示栈 + 当前价格。 */
    public record Entry(ItemStack stack, double price) {
    }

    private static volatile Map<MarketKey, Entry> entries = new LinkedHashMap<>();

    /**
     * 「可交易清单」的版本号：每当键集合或其顺序发生变化就 +1。
     *
     * <p>只比价格变化（B/S 涨跌）<b>不算</b>变化 —— 那种情况货架不用重建。
     */
    private static volatile long revision;

    /** 收到同步包时调用。 */
    public static void accept(List<MarketSyncPacket.Entry> incoming) {
        Map<MarketKey, Entry> next = new LinkedHashMap<>();
        for (MarketSyncPacket.Entry entry : incoming) {
            MarketKey key = MarketKey.of(entry.stack());
            if (key != null) {
                next.put(key, new Entry(entry.stack(), entry.price()));
            }
        }
        if (catalogChanged(entries, next)) {
            revision++;
        }
        entries = next;
    }

    /** 断开连接时清空，避免把上个存档的价格带到下一个。 */
    public static void clear() {
        if (!entries.isEmpty()) {
            revision++;
        }
        entries = new LinkedHashMap<>();
    }

    /** 当前「可交易清单」版本号；与上次不同就说明该重建货架了。 */
    public static long revision() {
        return revision;
    }

    /** 两份价格表的「商品清单」是否不同（只看键与顺序，不看价格）。 */
    private static boolean catalogChanged(Map<MarketKey, Entry> old, Map<MarketKey, Entry> now) {
        if (old.size() != now.size()) {
            return true;
        }
        Iterator<MarketKey> a = old.keySet().iterator();
        Iterator<MarketKey> b = now.keySet().iterator();
        while (a.hasNext()) {
            if (!a.next().equals(b.next())) {
                return true;
            }
        }
        return false;
    }

    /** 这一叠物品的单价；没登记过（或只是不同变体）返回 null。 */
    @Nullable
    public static Double priceOf(ItemStack stack) {
        MarketKey key = MarketKey.of(stack);
        if (key == null) {
            return null;
        }
        Entry entry = entries.get(key);
        return entry == null ? null : entry.price();
    }

    /** 该商品键的展示栈；不知道返回 null。 */
    @Nullable
    public static ItemStack stackOf(MarketKey key) {
        Entry entry = entries.get(key);
        return entry == null ? null : entry.stack();
    }

    /** 全部已知商品键，<b>按加入时间从早到晚</b>。 */
    public static List<MarketKey> allKeys() {
        return new ArrayList<>(entries.keySet());
    }
}
