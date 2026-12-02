package com.zhaohao.virtualmarket.config;

import com.zhaohao.virtualmarket.market.VariantRules;
import net.minecraftforge.common.ForgeConfigSpec;

import java.util.List;

/**
 * 变体规则配置，落在 {@code config/virtual_market-common.toml}。
 *
 * <p>这里决定「哪些物品按 NBT 区分身份、看哪些键」。默认值已经带上了 TACZ
 * （{@code tacz:modern_kinetic_gun} / {@code tacz:ammo} / {@code tacz:attachment} /
 * {@code tacz:ammo_box} / {@code tacz:workbench_a|b|c}）的规则，装没装 TACZ 都不影响别的物品。
 *
 * <p>用 {@link ModConfig.Type#COMMON} 而不是 SERVER：COMMON 配置在 {@code config/} 下，
 * 玩家和整合包作者都好找；跨端一致性由模组自己同步 —— 服务端在玩家登录 / 打开界面时
 * 把 {@link VariantRules#snapshot()} 推给客户端，多人时以服务端那份为准。
 *
 * <p>改了规则之后，已经登记过的商品可能因为哈希变化而对不上旧变体（表现为货架上多出一个
 * 同 id 的新条目）。这是预期，不是 bug：身份规则本来就不该在存档中途随便改。
 */
public final class VirtualMarketVariantConfig {

    private VirtualMarketVariantConfig() {
    }

    public static final ForgeConfigSpec SPEC;

    /** 整包 NBT 模式的物品 id 列表。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> FULL_NBT_ITEMS;

    /** 键筛选模式的条目列表，格式 {@code "mod:item=Key1,Key2,Prefix*"}。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> KEY_FILTER_ITEMS;

    /** 全局忽略的顶层 NBT 键。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> IGNORED_NBT_KEYS;

    /** 全局：生成代表栈时剔除的顶层 NBT 键（模组专用键走 key_filter_items 的 | 后半段）。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> BLUEPRINT_RESET_KEYS;

    private static final List<String> DEFAULT_KEY_FILTERS = List.of(
            // TACZ 的枪：具体型号看 GunId；皮肤看 GunDisplayId；配件槽是 AttachmentSCOPE / ATTACHMENTMUZZLE ...
            // | 后面是「只对这把枪生效」的代表栈重置键（弹药数、热度、等级这类状态不该被买回来）
            "tacz:modern_kinetic_gun=GunId,GunDisplayId,Attachment*"
                    + "|GunCurrentAmmoCount,HasBulletInBarrel,GunFireMode,HeatAmount,OverHeated,"
                    + "DummyAmmo,MaxDummyAmmo,GunLevelExp,AttachmentLock",
            // 子弹：具体弹种看 AmmoId
            "tacz:ammo=AmmoId",
            // 配件本体：具体配件看 AttachmentId
            "tacz:attachment=AttachmentId",
            // 弹药盒：具体弹种看 AmmoId；盒里剩多少发不算身份，买回来给空盒
            "tacz:ammo_box=AmmoId|AmmoCount",
            // 枪械工作台：同一 item id 下靠 BlockId 区分具体工作台（内容包会换模型 / 界面）
            "tacz:workbench_a=BlockId",
            "tacz:workbench_b=BlockId",
            "tacz:workbench_c=BlockId");

    /** 与 5.0.0 写死的行为一致；改它 = 改变药水 / 附魔书的哈希。 */
    private static final List<String> DEFAULT_IGNORED = List.of("Damage", "RepairCost", "display");

    /** 只放通用键；模组专用状态写进 key_filter_items 的 {@code |} 后半段。 */
    private static final List<String> DEFAULT_RESET = List.of("Damage", "RepairCost", "display");

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment(
                "哪些物品按 NBT 区分交易身份（不配置的话，同 item id 的所有 NBT 变体都会被当成同一个商品）。",
                "药水 / 附魔书是内置白名单，永远按 NBT 区分，不需要写在这里。").push("variant");

        FULL_NBT_ITEMS = builder
                .comment(
                        "【整包模式】列出物品 id，除 ignored_nbt_keys 外的<全部顶层 NBT>参与身份。",
                        "适合「NBT 里只有身份信息、没有易变状态」的模组物品。",
                        "⚠ 不要往里加箱子 / 背包 / 潜影盒：内容状态会让商品数量爆炸。",
                        "示例：\"somemod:custom_item\"")
                .defineListAllowEmpty("full_nbt_items", List.of(), VirtualMarketVariantConfig::isNonBlankString);

        KEY_FILTER_ITEMS = builder
                .comment(
                        "【键筛选模式】格式：\"mod:item=Key1,Key2,Prefix*\"，只让列出的顶层键参与身份。",
                        "键名末尾的 * 是前缀匹配（Attachment* 命中 AttachmentSCOPE / AttachmentMUZZLE ...）。",
                        "这是给枪械 / 弹药 / 配件这类模组用的：具体型号在 NBT 里，但弹药数、开火模式、热度",
                        "这种状态每变一次就换一个新商品，必须排除掉。",
                        "可选：再用 | 追加「只对本物品生效的代表栈重置键」，避免把模组专用状态名写进全局重置键。",
                        "默认已配置 TACZ；别的模组照样子加一行即可。",
                        "示例：\"somemod:gun=GunId,Attachment*|AmmoCount,Heat\"")
                .defineListAllowEmpty("key_filter_items", DEFAULT_KEY_FILTERS, VirtualMarketVariantConfig::isNonBlankString);

        IGNORED_NBT_KEYS = builder
                .comment(
                        "全局忽略的顶层 NBT 键：所有按 NBT 区分的物品都不看这些键。",
                        "默认 Damage/RepairCost（耐久只折算价格，不构成身份）、display（自定义名 / Lore）。",
                        "改动这里会让已有变体的哈希变化，谨慎。")
                .defineListAllowEmpty("ignored_nbt_keys", DEFAULT_IGNORED, VirtualMarketVariantConfig::isNonBlankString);

        BLUEPRINT_RESET_KEYS = builder
                .comment(
                        "全局：生成「代表栈」（货架展示 / 买入发货用的那一叠）时剔除的顶层 NBT 键。",
                        "只放通用键（默认 Damage/RepairCost/display）；模组专用的计数器请写在",
                        "key_filter_items 的 | 后半段，不要写在这里 —— 全局键会作用到所有按 NBT 区分的物品。",
                        "剔除只发生在复制出来当模板的那一叠上；⚠ 不要把参与身份的键写进这里，",
                        "否则展示栈算出的哈希会和卖出时的哈希不一致（货架绑定会错位）。")
                .defineListAllowEmpty("blueprint_reset_keys", DEFAULT_RESET, VirtualMarketVariantConfig::isNonBlankString);

        builder.pop();
        SPEC = builder.build();
    }

    private static boolean isNonBlankString(Object value) {
        return value instanceof String text && !text.isBlank();
    }

    /**
     * 把配置文件里的规则灌进 {@link VariantRules}。
     *
     * <p>配置尚未加载（开发环境下 {@code get()} 会抛异常）时直接返回，规则保持默认值。
     */
    public static void reload() {
        if (!SPEC.isLoaded()) {
            return;
        }
        // ConfigValue 的类型是 List<? extends String>，copyOf 顺便把类型收敛成 List<String>
        VariantRules.apply(
                List.copyOf(FULL_NBT_ITEMS.get()),
                List.copyOf(KEY_FILTER_ITEMS.get()),
                List.copyOf(IGNORED_NBT_KEYS.get()),
                List.copyOf(BLUEPRINT_RESET_KEYS.get()));
    }
}
