package com.zhaohao.virtualmarket.network;

import com.zhaohao.virtualmarket.VirtualMarketMod;
import com.zhaohao.virtualmarket.market.MarketKey;
import com.zhaohao.virtualmarket.market.VariantRules;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.List;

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

    /**
     * 协议版本号；改了包结构就要 +1。
     *
     * <p>5.0.0：价目表改成传展示栈（带 NBT），搜索包改成传身份键（id + 变体）。
     * <p>5.2.0：新增变体规则同步包（服务端 → 客户端），协议升到 3。
     */
    private static final String PROTOCOL = "3";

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
                VariantRulesPacket.class,
                VariantRulesPacket::encode,
                VariantRulesPacket::decode,
                VariantRulesPacket::handle);
    }

    /** 把价目表推给某个玩家。 */
    public static void syncPrices(ServerPlayer player, List<MarketSyncPacket.Entry> entries) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new MarketSyncPacket(entries));
    }

    /** 客户端把搜到的商品列表发给服务端。 */
    public static void sendSearch(List<MarketKey> matching) {
        CHANNEL.sendToServer(new SearchPacket(matching));
    }

    /**
     * 把服务端当前生效的 NBT 变体规则推给某个玩家。
     *
     * <p>顺序在 {@link #syncPrices} 之前：客户端要先拿到规则，才能用展示栈算出和服务器
     * 一致的身份键。
     */
    public static void sendRules(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new VariantRulesPacket(VariantRules.snapshot()));
    }

    /** 客户端请求翻到第几页。 */
    public static void sendPage(int page) {
        CHANNEL.sendToServer(new PagePacket(page));
    }

}
