package com.zhaohao.virtualmarket.menu;

import com.zhaohao.virtualmarket.market.PlayerMarketData;
import net.minecraft.world.inventory.ContainerData;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 把玩家的 {@code double} 存款通过 {@link ContainerData} 同步到客户端。
 *
 * <p>{@code ContainerData} 只能传 {@code int}，而存款是 {@code double}，
 * 所以这里拆成 {@link Double#doubleToLongBits(long)} 的高 32 位与低 32 位两个格子来传，
 * 往返无损（不像「乘以 100 再取整」那样丢精度）。
 *
 * <p>服务端：{@link #get(int)} 直接读真实存款。
 * 客户端：{@link #set(int, int)} 接收服务端推来的位，{@link #value()} 拼回 double。
 */
public class DepositData implements ContainerData {

    /** @return 该值需要两个 int 格子来传 */
    @Override
    public int getCount() {
        return 2;
    }

    @Nullable
    private final PlayerMarketData serverData;
    @Nullable
    private final UUID owner;

    /** 客户端缓存（服务端不用） */
    private int lowBits;
    private int highBits;

    /** 服务端用：真实数据 + 归属玩家。 */
    public DepositData(PlayerMarketData serverData, UUID owner) {
        this.serverData = serverData;
        this.owner = owner;
    }

    /** 客户端用：只接同步值。 */
    public DepositData() {
        this.serverData = null;
        this.owner = null;
    }

    @Override
    public int get(int index) {
        if (this.serverData != null && this.owner != null) {
            long bits = Double.doubleToLongBits(this.serverData.deposit(this.owner));
            return index == 0 ? (int) (bits & 0xFFFFFFFFL) : (int) (bits >>> 32);
        }
        return index == 0 ? this.lowBits : this.highBits;
    }

    @Override
    public void set(int index, int value) {
        if (index == 0) {
            this.lowBits = value;
        } else {
            this.highBits = value;
        }
    }

    /** 当前存款。服务端读真实值，客户端读同步值。 */
    public double value() {
        if (this.serverData != null && this.owner != null) {
            return this.serverData.deposit(this.owner);
        }
        long bits = ((long) this.highBits << 32) | (this.lowBits & 0xFFFFFFFFL);
        return Double.longBitsToDouble(bits);
    }
}
