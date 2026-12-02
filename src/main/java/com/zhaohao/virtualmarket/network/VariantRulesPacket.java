package com.zhaohao.virtualmarket.network;

import com.zhaohao.virtualmarket.market.VariantRules;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 服务端 → 客户端：同步「NBT 变体规则」。
 *
 * <p>为什么必须同步：身份变体是<b>客户端现算</b>的（tooltip、货架展示栈、搜索过滤都要用
 * {@link com.zhaohao.virtualmarket.market.MarketKey#of}），而规则来自服务端的配置文件。
 * 两端规则不一致 → 同一叠物品算出的哈希不同 → 货架绑定错位、tooltip 查不到价。
 *
 * <p>发送时机：玩家登录时一次、每次推价目表前一次（{@code MarketMenu#pushPrices}）。
 * 走的是字符串形态，不随配置结构变化，旧客户端的反序列化也不会越界。
 */
public class VariantRulesPacket {

    private static final int MAX_ENTRIES = VariantRules.MAX_RULES + 16;
    /** 一条键筛选规则最多可能列 {@link VariantRules#MAX_KEYS_PER_ITEM} 个键，单串要留够长度。 */
    private static final int MAX_TEXT = 8192;

    private final List<String> fullNbtItems;
    private final List<String> keyFilterItems;
    private final List<String> ignoredNbtKeys;
    private final List<String> blueprintResetKeys;

    public VariantRulesPacket(VariantRules.Snapshot snapshot) {
        this.fullNbtItems = snapshot.fullNbtItems();
        this.keyFilterItems = snapshot.keyFilterItems();
        this.ignoredNbtKeys = snapshot.ignoredNbtKeys();
        this.blueprintResetKeys = snapshot.blueprintResetKeys();
    }

    public VariantRulesPacket(List<String> fullNbtItems, List<String> keyFilterItems,
                              List<String> ignoredNbtKeys, List<String> blueprintResetKeys) {
        this.fullNbtItems = fullNbtItems;
        this.keyFilterItems = keyFilterItems;
        this.ignoredNbtKeys = ignoredNbtKeys;
        this.blueprintResetKeys = blueprintResetKeys;
    }

    public static void encode(VariantRulesPacket msg, FriendlyByteBuf buf) {
        writeList(buf, msg.fullNbtItems);
        writeList(buf, msg.keyFilterItems);
        writeList(buf, msg.ignoredNbtKeys);
        writeList(buf, msg.blueprintResetKeys);
    }

    public static VariantRulesPacket decode(FriendlyByteBuf buf) {
        List<String> full = readList(buf);
        List<String> filters = readList(buf);
        List<String> ignored = readList(buf);
        List<String> reset = readList(buf);
        return new VariantRulesPacket(full, filters, ignored, reset);
    }

    public static void handle(VariantRulesPacket msg, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> VariantRules.apply(
                        msg.fullNbtItems, msg.keyFilterItems, msg.ignoredNbtKeys, msg.blueprintResetKeys)));
        context.setPacketHandled(true);
    }

    private static void writeList(FriendlyByteBuf buf, List<String> list) {
        int size = Math.min(list == null ? 0 : list.size(), MAX_ENTRIES);
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            buf.writeUtf(list.get(i), MAX_TEXT);
        }
    }

    private static List<String> readList(FriendlyByteBuf buf) {
        int size = Math.min(buf.readVarInt(), MAX_ENTRIES);
        List<String> out = new ArrayList<>(Math.max(4, size));
        for (int i = 0; i < size; i++) {
            out.add(buf.readUtf(MAX_TEXT));
        }
        return out;
    }
}
