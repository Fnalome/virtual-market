package com.zhaohao.virtualmarket.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 服务端 → 客户端：同步「物品 id → 当前价格」。
 *
 * <p>为什么要同步：价格存在服务端的 {@code SavedData} 里，而物品信息卡片（tooltip）
 * 是客户端渲染的，客户端拿不到服务端存档。所以在打开界面时、以及每次成交之后推一次。
 *
 * <p><b>顺序有意义</b>：编码/解码都按「首次卖出的先后」保持顺序，
 * 客户端靠它实现「加入时间」排序。所以解码后必须装进 {@link LinkedHashMap}。
 */
public class MarketSyncPacket {

    private final Map<ResourceLocation, Double> prices;

    public MarketSyncPacket(Map<ResourceLocation, Double> prices) {
        this.prices = prices;
    }

    public Map<ResourceLocation, Double> prices() {
        return this.prices;
    }

    public static void encode(MarketSyncPacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.prices.size());
        for (Map.Entry<ResourceLocation, Double> e : msg.prices.entrySet()) {
            buf.writeResourceLocation(e.getKey());
            buf.writeDouble(e.getValue());
        }
    }

    public static MarketSyncPacket decode(FriendlyByteBuf buf) {
        int size = buf.readVarInt();
        Map<ResourceLocation, Double> map = new LinkedHashMap<>(Math.max(4, size));
        for (int i = 0; i < size; i++) {
            map.put(buf.readResourceLocation(), buf.readDouble());
        }
        return new MarketSyncPacket(map);
    }

    public static void handle(MarketSyncPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.zhaohao.virtualmarket.client.ClientMarketCache.accept(msg.prices())));
        context.setPacketHandled(true);
    }
}
