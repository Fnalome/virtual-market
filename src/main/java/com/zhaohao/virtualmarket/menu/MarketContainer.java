package com.zhaohao.virtualmarket.menu;

import com.zhaohao.virtualmarket.market.MarketKey;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * 手机的「货架」容器：每个格子绑定一个商品身份键（{@link MarketKey}），只作为<b>展示</b>存在。
 *
 * <p>真正的买卖逻辑不在这里，而在 {@link MarketMenu#clicked}。
 * 这样可以把物品搬运动作完全接管，避免和原版槽位机制打架。
 *
 * <p>格子里的展示物是「代表栈」：普通物品就是该物品本身，药水 / 附魔书则是首次卖出时
 * 存下的那一叠（带正确的药水类型 / 附魔），否则货架上只能看到一个没有 NBT 的空壳。
 *
 * <p>展示堆叠固定为 1 个 —— 「取出」一次就是买 1 个。
 */
public class MarketContainer implements Container {

    /** 货架格数：6 行 × 9 列（用原版大箱子的贴图 {@code generic_54.png}）。 */
    public static final int ROWS = 6;
    public static final int SIZE = ROWS * 9;

    /** 一格货架：绑定一个身份键，并用这个栈展示。 */
    public record Cell(MarketKey key, ItemStack stack) {
    }

    private final ItemStack[] items = new ItemStack[SIZE];

    /** 记录每格绑定的身份键，null 表示空格。 */
    private final MarketKey[] bound = new MarketKey[SIZE];

    public MarketContainer() {
        for (int i = 0; i < SIZE; i++) {
            this.items[i] = ItemStack.EMPTY;
        }
    }

    /**
     * 按给定顺序把商品铺进货架，其余格子清空。
     *
     * <p>只在服务端调用；客户端是通过原版槽位同步拿到这些内容的（NBT 一起同步）。
     */
    public void rebuild(List<Cell> cells) {
        for (int i = 0; i < SIZE; i++) {
            if (i < cells.size()) {
                Cell cell = cells.get(i);
                this.bound[i] = cell.key();
                ItemStack stack = cell.stack();
                this.items[i] = stack.isEmpty() ? ItemStack.EMPTY : stack;
            } else {
                this.bound[i] = null;
                this.items[i] = ItemStack.EMPTY;
            }
        }
        setChanged();
    }

    /** 该格绑定的身份键；空格返回 null。 */
    public MarketKey boundKey(int slot) {
        return this.bound[slot];
    }

    /** 该格是否已绑定商品。 */
    public boolean isBound(int slot) {
        return this.bound[slot] != null && !this.items[slot].isEmpty();
    }

    // ------------------------------------------------------------------
    // Container
    // ------------------------------------------------------------------

    @Override
    public int getContainerSize() {
        return SIZE;
    }

    @Override
    public boolean isEmpty() {
        for (ItemStack stack : this.items) {
            if (!stack.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public ItemStack getItem(int slot) {
        return this.items[slot];
    }

    @Override
    public ItemStack removeItem(int slot, int amount) {
        // 货架不会被真正取空：取出行为由 MarketMenu 接管并即时结算
        ItemStack stack = this.items[slot];
        return stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    @Override
    public ItemStack removeItemNoUpdate(int slot) {
        return this.items[slot];
    }

    @Override
    public void setItem(int slot, ItemStack stack) {
        // 客户端同步会走到这里：内容只当展示更新，身份键按同一套规则重算（与服务器一致）
        this.items[slot] = stack;
        this.bound[slot] = MarketKey.of(stack);
    }

    @Override
    public void setChanged() {
        // 展示内容由服务端主动 rebuild，这里不需要额外处理
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    @Override
    public void clearContent() {
        for (int i = 0; i < SIZE; i++) {
            this.items[i] = ItemStack.EMPTY;
            this.bound[i] = null;
        }
    }
}
