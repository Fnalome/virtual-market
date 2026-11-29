package com.zhaohao.virtualmarket.network;

import com.zhaohao.virtualmarket.market.MarketKey;
import com.zhaohao.virtualmarket.menu.MarketMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 客户端 → 服务端：搜索栏的结果。
 *
 * <p>为什么由客户端算匹配：商品的<b>显示名是分语言的</b>（中文客户端叫「治疗药水」，
 * 服务端只知道英文名），服务端没法按中文匹配。所以让客户端按本地语言筛，
 * 把匹配到的<b>身份键</b>列表发上来；服务端只做一件事 ——
 * <b>校验这些键确实在该玩家的市场里</b>，然后照单重建货架。
 */
public class SearchPacket {

    private static final int MAX_ENTRIES = 4096;
    /** 变体串最长也就是 {@code h1:} + 64 位 hex。 */
    private static final int MAX_VARIANT = 80;

    private final List<MarketKey> matching;

    public SearchPacket(List<MarketKey> matching) {
        this.matching = matching;
    }

    public List<MarketKey> matching() {
        return this.matching;
    }

    public static void encode(SearchPacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.matching.size());
        for (MarketKey key : msg.matching) {
            buf.writeResourceLocation(key.id());
            buf.writeUtf(key.variant(), MAX_VARIANT);
        }
    }

    public static SearchPacket decode(FriendlyByteBuf buf) {
        int size = Math.min(buf.readVarInt(), MAX_ENTRIES);
        List<MarketKey> list = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ResourceLocation id = buf.readResourceLocation();
            String variant = buf.readUtf(MAX_VARIANT);
            list.add(MarketKey.of(id, variant));
        }
        return new SearchPacket(list);
    }

    public static void handle(SearchPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null && player.containerMenu instanceof MarketMenu menu) {
                menu.applySearch(msg.matching());
            }
        });
        context.setPacketHandled(true);
    }
}
