package com.zhaohao.virtualmarket.network;

import com.zhaohao.virtualmarket.VirtualMarketMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.List;
import java.util.Map;

/**
 * 模组的网络通道。
 *
 * <p>用的是 Forge 1.20.1 的经典 API（{@code NetworkRegistry.ChannelBuilder}）。
 * 注意这个版本的 {@code SimpleChannel} 在 {@code net.minecraftforge.network.simple} 子包里，
 * 而且 {@code send} 的参数顺序是<b>先目标、后数据包</b>。
 * （更新版的 Forge 才有顶层 {@code ChannelBuilder}，别照抄新文档。）
 */
public final class VirtualMarketNetwork {

    private VirtualMarketNetwork() {
    }

    /** 协议版本号；改了包结构就要 +1。2 = 加了「显式买入」包（MarketActionPacket）。 */
    private static final String PROTOCOL = "2";

    public static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(VirtualMarketMod.id("main"))
            .networkProtocolVersion(() -> PROTOCOL)
            .clientAcceptedVersions(PROTOCOL::equals)
            .serverAcceptedVersions(PROTOCOL::equals)
            .simpleChannel();

    /** 在模组构造时调用（双端都要注册）。 */
    public static void register() {
        CHANNEL.registerMessage(
                0,
                MarketSyncPacket.class,
                MarketSyncPacket::encode,
                MarketSyncPacket::decode,
                MarketSyncPacket::handle);

        CHANNEL.registerMessage(
                1,
                SearchPacket.class,
                SearchPacket::encode,
                SearchPacket::decode,
                SearchPacket::handle);

        CHANNEL.registerMessage(
                2,
                PagePacket.class,
                PagePacket::encode,
                PagePacket::decode,
                PagePacket::handle);

        CHANNEL.registerMessage(
                3,
                MarketActionPacket.class,
                MarketActionPacket::encode,
                MarketActionPacket::decode,
                MarketActionPacket::handle);
    }

    /** 把价格表推给某个玩家。 */
    public static void syncPrices(ServerPlayer player, Map<ResourceLocation, Double> prices) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new MarketSyncPacket(prices));
    }

    /** 客户端把搜到的物品列表发给服务端。 */
    public static void sendSearch(List<ResourceLocation> matching) {
        CHANNEL.sendToServer(new SearchPacket(matching));
    }

    /** 客户端请求翻到第几页。 */
    public static void sendPage(int page) {
        CHANNEL.sendToServer(new PagePacket(page));
    }

    /**
     * 客户端请求买入货架上的第 {@code slot} 格。
     *
     * <p>买入只能走这条路 —— 货架上的原版点击在服务端一律不买（见 {@code MarketMenu.clicked}），
     * 因为原版 {@code ClickType} 可以被客户端模组伪造（MouseTweaks 的 Shift 拖动就是沿路发 QUICK_MOVE）。
     */
    public static void sendBuy(int slot, boolean bulk) {
        CHANNEL.sendToServer(new MarketActionPacket(slot, bulk));
    }
}
