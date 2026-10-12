package com.zhaohao.virtualmarket.network;

import com.zhaohao.virtualmarket.menu.MarketMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 客户端 → 服务端：<b>显式买入请求</b>。
 *
 * <p>为什么买入必须走自己的包，而不是像原来那样「货架上空手点一下就买」：
 * 原版点击可以被任何客户端模组伪造。MouseTweaks 就是活例子 —— 它的
 * 「Shift + 左键拖动」会对<b>每一个新划进的格子</b>各发一次 {@code QUICK_MOVE}
 * （见 MouseTweaks 的 {@code Main.onMouseDrag}），在「空手 = 买入」的旧语义下
 * 等于沿路把货架上的东西<b>整叠买一遍</b>，玩家只是拖了一下鼠标就静默花了钱。
 *
 * <p>而且 MouseTweaks 的伪造点击走的是
 * {@code AbstractContainerScreen.slotClicked(...)} → 原版发包，
 * <b>完全绕开 {@code Screen.mouseClicked}</b>。于是最干净的切法就是：
 * <ul>
 *   <li>货架上的原版点击 → 只认「卖出」（服务端光标非空才算）；空手一律不动。</li>
 *   <li>买入 → 由客户端真正收到鼠标点击时（{@code MarketScreen.mouseClicked}）发这个包。</li>
 * </ul>
 */
public class MarketActionPacket {

    /** 货架格子在菜单 slots 里的下标。 */
    private final int slot;

    /** true = 买一整叠（按下 Shift）。 */
    private final boolean bulk;

    public MarketActionPacket(int slot, boolean bulk) {
        this.slot = slot;
        this.bulk = bulk;
    }

    public int slot() {
        return this.slot;
    }

    public boolean bulk() {
        return this.bulk;
    }

    public static void encode(MarketActionPacket msg, FriendlyByteBuf buf) {
        buf.writeVarInt(msg.slot);
        buf.writeBoolean(msg.bulk);
    }

    public static MarketActionPacket decode(FriendlyByteBuf buf) {
        return new MarketActionPacket(buf.readVarInt(), buf.readBoolean());
    }

    public static void handle(MarketActionPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            // 只认「确实开着这个菜单」的玩家；槽位合法性由菜单自己再校验一遍
            if (player != null && player.containerMenu instanceof MarketMenu menu) {
                menu.requestBuy(player, msg.slot, msg.bulk);
            }
        });
        context.setPacketHandled(true);
    }
}
