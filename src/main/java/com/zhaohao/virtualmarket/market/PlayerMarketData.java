package com.zhaohao.virtualmarket.market;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 手机的全部持久化数据。
 *
 * <p><b>每个玩家拥有完全独立的一套市场</b>（设计文档：「手机的所有数据仅局限于单个玩家，
 * 防止其他玩家捣乱」）。也就是说：
 *
 * <ul>
 *   <li>每个玩家有自己的<b>存款</b>（纯数值，初始 0）</li>
 *   <li>每个玩家有自己的<b>每物品 B/S</b>与由此算出的价格</li>
 *   <li>别的玩家怎么买卖，都不会影响你的价格</li>
 * </ul>
 *
 * <p>所谓「可交易物品清单」不再单独存储 —— <b>有市场状态的物品，就是该玩家卖过的物品</b>。
 * 这与设计文档「存在哪些可交易物品取决于玩家卖出过什么物品」是等价的，
 * 同时天然满足「只以物品 ID 作为市场身份」。
 *
 * <p>数据仍写在主世界的存档里（按 UUID 分桶），因此跨维度统一、重启不丢。
 */
public class PlayerMarketData extends SavedData {

    public static final String DATA_NAME = "virtual_market_players";

    private static final String KEY_PLAYERS = "Players";
    private static final String KEY_UUID = "Id";
    private static final String KEY_DEPOSIT = "Deposit";
    private static final String KEY_ITEMS = "Items";
    private static final String KEY_ITEM = "Item";
    private static final String KEY_B = "B";
    private static final String KEY_S = "S";

    private final Map<UUID, Entry> entries = new LinkedHashMap<>();

    public PlayerMarketData() {
    }

    /** 单个玩家的市场。 */
    public static final class Entry {
        private double deposit;
        /** 物品 id → 市场状态。用 LinkedHashMap 保持首次卖出顺序，货架绑定才稳定。 */
        private final Map<ResourceLocation, MarketState> states = new LinkedHashMap<>();
    }

    // ------------------------------------------------------------------
    // 取得
    // ------------------------------------------------------------------

    @Nullable
    public static PlayerMarketData get(@Nullable Level level) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return null;
        }
        ServerLevel overworld = serverLevel.getServer().overworld();
        return overworld.getDataStorage()
                .computeIfAbsent(PlayerMarketData::load, PlayerMarketData::new, DATA_NAME);
    }

    private Entry entry(UUID id) {
        return this.entries.computeIfAbsent(id, k -> new Entry());
    }

    // ------------------------------------------------------------------
    // 存款
    // ------------------------------------------------------------------

    public double deposit(UUID id) {
        Entry e = this.entries.get(id);
        return e == null ? 0.0D : e.deposit;
    }

    /** 直接设置存款（夹到 >= 0）。 */
    public void setDeposit(UUID id, double value) {
        entry(id).deposit = Math.max(0.0D, value);
        setDirty();
    }

    public void addDeposit(UUID id, double delta) {
        setDeposit(id, deposit(id) + delta);
    }

    /**
     * 尝试扣款。
     *
     * @return 余额足够并已扣除则 true；否则 false 且不做任何改动
     */
    public boolean spend(UUID id, double amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("amount must be >= 0");
        }
        double current = deposit(id);
        if (current + 1.0E-9D < amount) {
            return false;
        }
        setDeposit(id, current - amount);
        return true;
    }

    // ------------------------------------------------------------------
    // 物品市场
    // ------------------------------------------------------------------

    /** 该玩家卖过的全部物品 id（即货架内容的来源）。 */
    public Set<ResourceLocation> knownItems(UUID id) {
        Entry e = this.entries.get(id);
        return e == null ? Collections.emptySet() : Collections.unmodifiableSet(e.states.keySet());
    }

    public boolean knows(UUID id, ResourceLocation item) {
        Entry e = this.entries.get(id);
        return e != null && e.states.containsKey(item);
    }

    /** 该物品的市场状态；没记录过就新建一个初始状态并登记（= 首次卖出）。 */
    public MarketState stateOf(UUID id, ResourceLocation item) {
        Entry e = entry(id);
        MarketState state = e.states.get(item);
        if (state == null) {
            state = new MarketState();
            e.states.put(item, state);
            setDirty();
        }
        return state;
    }

    /** 该物品的市场状态；没记录过返回 null（不产生副作用）。 */
    @Nullable
    public MarketState stateOrNull(UUID id, @Nullable ResourceLocation item) {
        if (item == null) {
            return null;
        }
        Entry e = this.entries.get(id);
        return e == null ? null : e.states.get(item);
    }

    /** 当前价格 √(B/S)；没记录过的物品返回初始价 1.0。 */
    public double priceOf(UUID id, ResourceLocation item) {
        MarketState state = stateOrNull(id, item);
        return state == null ? MarketState.INITIAL : state.price();
    }

    /**
     * 买入：以<b>交易后</b>的价格成交（见 {@link MarketState}）。
     *
     * @return 本次成交的单价
     */
    public double buy(UUID id, ResourceLocation item, double amount) {
        double unit = stateOf(id, item).applyBuy(amount);
        setDirty();
        return unit;
    }

    /**
     * 卖出：以<b>交易后</b>的价格成交。
     *
     * @return 本次成交的单价
     */
    public double sell(UUID id, ResourceLocation item, double amount) {
        double unit = stateOf(id, item).applySell(amount);
        setDirty();
        return unit;
    }

    // ------------------------------------------------------------------
    // 持久化
    // ------------------------------------------------------------------

    public static PlayerMarketData load(CompoundTag tag) {
        PlayerMarketData data = new PlayerMarketData();
        ListTag players = tag.getList(KEY_PLAYERS, Tag.TAG_COMPOUND);
        for (int i = 0; i < players.size(); i++) {
            CompoundTag p = players.getCompound(i);
            UUID id;
            try {
                id = UUID.fromString(p.getString(KEY_UUID));
            } catch (IllegalArgumentException ex) {
                continue;
            }
            Entry e = new Entry();
            e.deposit = Math.max(0.0D, p.getDouble(KEY_DEPOSIT));

            ListTag items = p.getList(KEY_ITEMS, Tag.TAG_COMPOUND);
            for (int j = 0; j < items.size(); j++) {
                CompoundTag it = items.getCompound(j);
                ResourceLocation rl = ResourceLocation.tryParse(it.getString(KEY_ITEM));
                if (rl != null) {
                    e.states.put(rl, new MarketState(it.getDouble(KEY_B), it.getDouble(KEY_S)));
                }
            }
            data.entries.put(id, e);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag players = new ListTag();
        for (Map.Entry<UUID, Entry> player : this.entries.entrySet()) {
            Entry e = player.getValue();
            CompoundTag p = new CompoundTag();
            p.putString(KEY_UUID, player.getKey().toString());
            p.putDouble(KEY_DEPOSIT, e.deposit);

            ListTag items = new ListTag();
            for (Map.Entry<ResourceLocation, MarketState> it : e.states.entrySet()) {
                CompoundTag t = new CompoundTag();
                t.putString(KEY_ITEM, it.getKey().toString());
                t.putDouble(KEY_B, it.getValue().bought());
                t.putDouble(KEY_S, it.getValue().sold());
                items.add(t);
            }
            p.put(KEY_ITEMS, items);
            players.add(p);
        }
        tag.put(KEY_PLAYERS, players);
        return tag;
    }
}
