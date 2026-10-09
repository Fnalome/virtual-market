package com.zhaohao.virtualmarket.config;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * 客户端配置，落在 {@code config/virtual_market-client.toml}。
 *
 * <p>为什么排序设置放<b>客户端配置</b>而不是存档数据：它是「本机的使用习惯」，
 * 玩家换世界、换存档都希望它记得住；而市场的价格和存款才是跟着世界走的。
 */
public final class VirtualMarketClientConfig {

    private VirtualMarketClientConfig() {
    }

    public static final ForgeConfigSpec SPEC;

    /** 排序依据。 */
    public static final ForgeConfigSpec.EnumValue<SortKey> SORT_KEY;

    /** true = 反序，false = 正序。 */
    public static final ForgeConfigSpec.BooleanValue SORT_DESCENDING;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment("手机交易界面的排序设置").push("sort");
        SORT_KEY = builder
                .comment("排序依据：NAME=名称，ITEM_ID=物品ID，ADDED=加入时间")
                .defineEnum("key", SortKey.NAME);
        SORT_DESCENDING = builder
                .comment("true = 反序，false = 正序")
                .define("descending", false);
        builder.pop();

        SPEC = builder.build();
    }
}
