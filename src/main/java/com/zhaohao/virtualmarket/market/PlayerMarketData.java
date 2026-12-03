package com.zhaohao.virtualmarket.market;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 手机的全部持久化数据。
 *
 * <p><b>每个玩家拥有完全独立的一套市场</b>（设计文档：「所有数据仅局限于单个玩家，
 * 防止其他玩家捣乱」）。也就是说：
 *
 * <ul>
 *   <li>每个玩家有自己的<b>存款</b>（纯数值，初始 0）</li>
 *   <li>每个玩家有自己的<b>每商品 B/S</b>与由此算出的价格</li>
 *   <li>别的玩家怎么买卖，都不会影响你的价格</li>
 * </ul>
 *
 * <p>商品的身份是 {@link MarketKey}：普通物品只有 id，药水 / 附魔书额外带一个
 * NBT 哈希变体（见 {@link MarketKey} 的类注释）。<b>有市场状态的键，就是该玩家卖过的商品</b>。
 *
 * <p>变体是哈希、不可逆，所以白名单商品的每个键还额外保存一份「代表栈」，
 * 用于货架展示与买入发货。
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
    private static final String KEY_VARIANT = "Variant";
    private static final String KEY_STACK = "Stack";
    private static final String KEY_B = "B";
    private static final String KEY_S = "S";

    private final Map<UUID, Entry> entries = new LinkedHashMap<>();

    public PlayerMarketData() {
    }

    /** 单个玩家的市场。 */
    public static final class Entry {
        private double deposit;
        /** 身份键 → 该商品的持仓。用 LinkedHashMap 保持首次卖出顺序，货架绑定才稳定。 */
        private final Map<MarketKey, Holding> holdings = new LinkedHashMap<>();

        /**
         * 新商品的初始 B、S：该玩家<b>所有已登记商品</b>的算术平均（分别平均）。
         *
         * <p>设计文档在这一条上给过论证：若固定从 1 起步，新物品与它的合成材料之间会
         * 出现巨大的价格脱节（例如大量购买材料推高材料价、成品却仍按 1 收购），
         * 玩家可以借此做无风险套利。用已有均价起步就把这条缝补上了。
         *
         * @return {@code [B 均值, S 均值]}；市场为空时回退 {@link MarketState#DEFAULT}
         */
        private double[] initialValues() {
            if (this.holdings.isEmpty()) {
                return new double[]{MarketState.DEFAULT, MarketState.DEFAULT};
            }
            double sumB = 0.0D;
            double sumS = 0.0D;
            for (Holding holding : this.holdings.values()) {
                sumB += holding.state.bought();
                sumS += holding.state.sold();
            }
            double count = this.holdings.size();
            return new double[]{sumB / count, sumS / count};
        }
    }

    /** 一个身份键下的持仓：市场状态 + 可选的代表栈。 */
    public static final class Holding {
        private final MarketState state;
        @Nullable
        private final ItemStack blueprint;

        Holding(MarketState state, @Nullable ItemStack blueprint) {
            this.state = state;
            this.blueprint = blueprint;
        }

        public MarketState state() {
            return this.state;
        }

        /** 代表栈；普通物品（空变体）为 null。 */
        @Nullable
        public ItemStack blueprint() {
            return this.blueprint;
        }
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
    // 商品市场
    // ------------------------------------------------------------------

    /** 该玩家卖过的全部身份键（即货架内容的来源），按首次卖出顺序。 */
    public Set<MarketKey> knownKeys(UUID id) {
        Entry e = this.entries.get(id);
        return e == null ? Collections.emptySet() : Collections.unmodifiableSet(e.holdings.keySet());
    }

    public boolean knows(UUID id, MarketKey key) {
        Entry e = this.entries.get(id);
        return e != null && e.holdings.containsKey(key);
    }

    /** 该键的持仓；没记录过返回 null（不产生副作用）。 */
    @Nullable
    public Holding holding(UUID id, @Nullable MarketKey key) {
        if (key == null) {
            return null;
        }
        Entry e = this.entries.get(id);
        return e == null ? null : e.holdings.get(key);
    }

    /**
     * 该玩家全部已登记商品的 B、S 均值（作弊指令先展示「若登记会用什么初值」）。
     *
     * @return {@code [B 均值, S 均值]}；市场为空时回退 {@link MarketState#DEFAULT}
     */
    public double[] initialValues(UUID id) {
        Entry e = this.entries.get(id);
        if (e == null) {
            return new double[]{MarketState.DEFAULT, MarketState.DEFAULT};
        }
        return e.initialValues();
    }

    /**
     * 直接把某个身份键的 B、S 设成给定值（只给作弊指令用）；没登记过就顺手登记。
     *
     * <p>正常路径下 B/S 只能由买卖累积（{@link #buy} / {@link #sell}），这里是唯一的例外。
     *
     * @param blueprintSource 主手那一叠：键属于白名单商品（药水 / 附魔书）时用它生成代表栈，
     *                        否则忽略（可为 null）
     */
    public MarketState setValues(UUID id, MarketKey key, double bought, double sold,
                                 @Nullable ItemStack blueprintSource) {
        Entry e = entry(id);
        Holding holding = e.holdings.get(key);
        if (holding == null) {
            ItemStack blueprint = (blueprintSource != null && MarketKey.hasVariant(key.id()))
                    ? MarketKey.blueprintOf(blueprintSource)
                    : null;
            holding = new Holding(new MarketState(bought, sold), blueprint);
            e.holdings.put(key, holding);
        } else {
            holding.state.set(bought, sold);
        }
        setDirty();
        return holding.state;
    }

    /**
     * 从该玩家的可交易列表里删掉一个身份键（作弊指令用）。
     *
     * <p>只删市场记录：不动玩家的物品、不动存款；货架与价格由调用方刷新。
     *
     * @return 确实删掉了返回 true；本来就不存在返回 false
     */
    public boolean removeKey(UUID id, MarketKey key) {
        Entry e = this.entries.get(id);
        if (e == null || e.holdings.remove(key) == null) {
            return false;
        }
        setDirty();
        return true;
    }

    /**
     * 清空该玩家的可交易列表（作弊指令用）。<b>存款保留</b>。
     *
     * @return 清掉的条目数
     */
    public int clearKeys(UUID id) {
        Entry e = this.entries.get(id);
        if (e == null || e.holdings.isEmpty()) {
            return 0;
        }
        int count = e.holdings.size();
        e.holdings.clear();
        setDirty();
        return count;
    }

    /** 该键的市场状态；没记录过返回 null（不产生副作用）。 */
    @Nullable
    public MarketState stateOrNull(UUID id, @Nullable MarketKey key) {
        Holding holding = holding(id, key);
        return holding == null ? null : holding.state();
    }

    /**
     * 该键的市场状态；没记录过就<b>登记</b>一个新商品。
     *
     * <p>登记时做两件事：B、S 取该玩家已有商品的均值；白名单商品顺手把卖出那一叠
     * 洗成代表栈存起来（哈希不可逆，发货要靠它）。
     *
     * @param soldStack 触发登记的卖出栈；仅白名单商品会用到，其余情况可传 null
     */
    public MarketState stateOf(UUID id, MarketKey key, @Nullable ItemStack soldStack) {
        Entry e = entry(id);
        Holding holding = e.holdings.get(key);
        if (holding == null) {
            double[] initial = e.initialValues();
            MarketState state = new MarketState(initial[0], initial[1]);
            ItemStack blueprint = (soldStack != null && MarketKey.hasVariant(key.id()))
                    ? MarketKey.blueprintOf(soldStack)
                    : null;
            holding = new Holding(state, blueprint);
            e.holdings.put(key, holding);
            setDirty();
        }
        return holding.state();
    }

    /** 用于展示 / 发货的那一叠：优先代表栈，否则用该 id 新建一个。 */
    public ItemStack displayStack(UUID id, MarketKey key) {
        Holding holding = holding(id, key);
        if (holding != null && holding.blueprint() != null) {
            return holding.blueprint().copy();
        }
        Item item = ForgeRegistries.ITEMS.getValue(key.id());
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    /**
     * 买入：以<b>交易后</b>的价格成交（见 {@link MarketState}）。
     *
     * @return 本次成交的单价
     */
    public double buy(UUID id, MarketKey key, double amount) {
        double unit = stateOf(id, key, null).applyBuy(amount);
        setDirty();
        return unit;
    }

    /**
     * 卖出：以<b>交易后</b>的价格成交。首次卖出会登记该商品并保存代表栈。
     *
     * @return 本次成交的单价
     */
    public double sell(UUID id, MarketKey key, double amount, ItemStack soldStack) {
        double unit = stateOf(id, key, soldStack).applySell(amount);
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
                if (rl == null) {
                    continue;
                }
                // 旧存档没有 Variant 字段 → 空变体，行为与改造前一致
                String variant = it.contains(KEY_VARIANT, Tag.TAG_STRING)
                        ? it.getString(KEY_VARIANT)
                        : MarketKey.PLAIN;
                MarketKey key = MarketKey.of(rl, variant);

                ItemStack blueprint = null;
                if (!key.isPlain() && it.contains(KEY_STACK, Tag.TAG_COMPOUND)) {
                    ItemStack stored = ItemStack.of(it.getCompound(KEY_STACK));
                    blueprint = stored.isEmpty() ? null : stored;
                }
                e.holdings.put(key, new Holding(
                        new MarketState(it.getDouble(KEY_B), it.getDouble(KEY_S)), blueprint));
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
            for (Map.Entry<MarketKey, Holding> it : e.holdings.entrySet()) {
                MarketKey key = it.getKey();
                Holding holding = it.getValue();
                CompoundTag t = new CompoundTag();
                t.putString(KEY_ITEM, key.id().toString());
                if (!key.isPlain()) {
                    t.putString(KEY_VARIANT, key.variant());
                }
                if (holding.blueprint() != null) {
                    t.put(KEY_STACK, holding.blueprint().save(new CompoundTag()));
                }
                t.putDouble(KEY_B, holding.state().bought());
                t.putDouble(KEY_S, holding.state().sold());
                items.add(t);
            }
            p.put(KEY_ITEMS, items);
            players.add(p);
        }
        tag.put(KEY_PLAYERS, players);
        return tag;
    }
}
