package com.zhaohao.virtualmarket.network;

import com.zhaohao.virtualmarket.client.ClientMarketCache;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 服务端 → 客户端：同步「可交易商品的展示栈 + 当前价格」。
 *
 * <p>为什么要同步：价格存在服务端的 {@code SavedData} 里，而物品信息卡片（tooltip）
 * 是客户端渲染的，客户端拿不到服务端存档。所以在打开界面时、以及每次成交之后推一次。
 *
 * <p><b>为什么不传身份键的哈希串</b>：客户端拿展示栈用同一个 {@code MarketKey.of(stack)}
 * 重算即可，既省带宽，也不会出现两端算法漂移。变体规则（哪些物品读 NBT、读哪些键）
 * 来自 {@link VariantRulesPacket}，它总在价目表之前发送。
 *
 * <p><b>顺序有意义</b>：编码/解码都按「首次卖出的先后」保持顺序，
 * 客户端靠它实现「加入时间」排序，所以解码后必须装进有序列表。
 */
public class MarketSyncPacket {

    /** 防御性上限：客户端传来的包长度不能全信。 */
    private static final int MAX_ENTRIES = 8192;

    /** 一件商品：展示栈 + 当前价格。 */
    public record Entry(ItemStack stack, double price) {
    }

    private final List<Entry> entries;

    public MarketSyncPacket(List<Entry> entries) {
        this.entries = entries;
    }

    public List<Entry> entries() {
        return this.entries;
    }

    public static void encode(MarketSyncPacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.entries.size());
        for (Entry entry : msg.entries) {
            buf.writeItem(entry.stack());
            buf.writeDouble(entry.price());
        }
    }

    public static MarketSyncPacket decode(FriendlyByteBuf buf) {
        int size = Math.min(buf.readVarInt(), MAX_ENTRIES);
        List<Entry> entries = new ArrayList<>(Math.max(4, size));
        for (int i = 0; i < size; i++) {
            ItemStack stack = buf.readItem();
            double price = buf.readDouble();
            entries.add(new Entry(stack, price));
        }
        return new MarketSyncPacket(entries);
    }

    public static void handle(MarketSyncPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientMarketCache.accept(msg.entries())));
        context.setPacketHandled(true);
    }
}
