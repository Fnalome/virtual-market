package com.zhaohao.virtualmarket.network;

import com.zhaohao.virtualmarket.menu.MarketMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 客户端 → 服务端：翻页。
 *
 * <p>传的是<b>目标页号</b>（从 0 起）。服务端会把它夹到合法范围 ——
 * 客户端传来的值不能全信。
 */
public class PagePacket {

    private final int page;

    public PagePacket(int page) {
        this.page = Math.max(0, page);
    }

    public int page() {
        return this.page;
    }

    public static void encode(PagePacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.page);
    }

    public static PagePacket decode(FriendlyByteBuf buf) {
        return new PagePacket(buf.readVarInt());
    }

    public static void handle(PagePacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null && player.containerMenu instanceof MarketMenu menu) {
                menu.gotoPage(msg.page());
            }
        });
        context.setPacketHandled(true);
    }
}
