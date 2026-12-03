package com.zhaohao.virtualmarket.config;

import com.zhaohao.virtualmarket.market.VariantRules;
import net.minecraftforge.common.ForgeConfigSpec;

import java.util.List;

/**
 * 变体规则配置，落在 {@code config/virtual_market-common.toml}。
 *
 * <p>决定三件事：哪些物品按 NBT 区分交易身份、区分时看/忽略哪些字段、以及卖出后
 * 留下的「代表栈」要清掉哪些字段。
 *
 * <p>用 {@link ModConfig.Type#COMMON} 而不是 SERVER：COMMON 配置在 {@code config/} 下，
 * 玩家和整合包作者都好找；跨端一致性由模组自己同步 —— 服务端在玩家登录 / 打开界面时
 * 把 {@link VariantRules#snapshot()} 推给客户端，多人时以服务端那份为准。
 *
 * <p>配置文件里每个配置项都配了一份以【教程 N · 配置项名】开头的通用教程
 * （不依赖任何具体模组）；默认值里顺带附了 TACZ 的现成规则作为参考示例。
 *
 * <p>改了规则之后，已经登记过的商品可能因为哈希变化而对不上旧变体（表现为货架上多出一个
 * 同 id 的新条目）。这是预期，不是 bug：身份规则本来就不该在存档中途随便改。
 */
public final class VirtualMarketVariantConfig {

    private VirtualMarketVariantConfig() {
    }

    public static final ForgeConfigSpec SPEC;

    /** 整包 NBT 模式的可交易物品ID（只有物品 id）。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> FULL_NBT_ITEMS;

    /** 键筛选模式的可交易物品ID 规则列表，格式 {@code "mod:item=Key1,Key2,Prefix*|ResetKey"}。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> KEY_FILTER_ITEMS;

    /** 全局忽略的顶层 NBT 键。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> IGNORED_NBT_KEYS;

    /** 全局：生成代表栈时剔除的顶层 NBT 键（模组专用键走 key_filter_items 的 | 后半段）。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> BLUEPRINT_RESET_KEYS;

    /**
     * 默认的键筛选规则：TACZ 的现成示例（可整条删掉，不影响其他模组）。
     *
     * <p>这里只是给玩家一个「照着改」的模板；教程在配置文件注释里。
     */
    private static final List<String> DEFAULT_KEY_FILTERS = List.of(
            // 枪：型号 / 皮肤 / 配件参与身份；弹药数、热度、等级等状态只在代表栈里清掉
            "tacz:modern_kinetic_gun=GunId,GunDisplayId,Attachment*"
                    + "|GunCurrentAmmoCount,HasBulletInBarrel,GunFireMode,HeatAmount,OverHeated,"
                    + "DummyAmmo,MaxDummyAmmo,GunLevelExp,AttachmentLock",
            // 子弹：具体弹种看 AmmoId
            "tacz:ammo=AmmoId",
            // 配件本体：具体配件看 AttachmentId
            "tacz:attachment=AttachmentId",
            // 弹药盒：具体弹种看 AmmoId；剩多少发不算身份，买回来给空盒
            "tacz:ammo_box=AmmoId|AmmoCount",
            // 工作台：同一 item id 下靠 BlockId 区分具体工作台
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
                        "=====================================================================",
                        " virtual-market · NBT 变体规则",
                        "",
                        " 术语：本文件里的「可交易物品ID」指你配置的那一项 —— 整包模式下是一个物品 id，",
                        " 键筛选模式下是 \"物品id=身份键...\" 整条规则。它不是市场里的「交易 ID」",
                        " （那个是 物品id + 变体哈希，用 /vm price 查）。",
                        "",
                        " 这个文件决定三件事：",
                        "   1. 哪些可交易物品ID 按 NBT 区分身份    -> full_nbt_items / key_filter_items",
                        "   2. 区分身份时忽略哪些 NBT 字段        -> ignored_nbt_keys",
                        "   3. 代表栈（货架展示 / 买入发货那一叠）清掉哪些字段",
                        "                                       -> blueprint_reset_keys / key_filter_items 的 | 段",
                        "",
                        " 生效方式：保存后重启游戏（或重载配置）。多人游戏以服务端这份为准，",
                        " 服务端会在玩家登录 / 打开界面时把规则同步给客户端。",
                        " 药水 / 附魔书是内置白名单，永远按 NBT 区分，不需要写在这里。",
                        "",
                        " 铁律：一个键如果「参与身份」，就不能出现在任何重置键里",
                        " （blueprint_reset_keys 或 key_filter_items 的 | 后半段），",
                        " 否则货架展示栈算出的哈希会和卖出时不一致，货架绑定会错位。",
                        "",
                        " 每项配置下面都有一份以【教程 N · 配置项名】开头的通用教程；",
                        " 默认值里附了 TACZ 的现成规则，可当作教程 2 的参考示例，不需要可删。",
                        "=====================================================================")
                .push("variant");

        FULL_NBT_ITEMS = builder
                .comment(
                        "---------------------------------------------------------------------",
                        "【教程 1 · full_nbt_items】整包模式：可交易物品ID 的整个 NBT 都参与身份",
                        "",
                        " 什么时候用：物品的 NBT 里只有「它是什么」的信息，没有随使用变化的状态。",
                        " 怎么写：可交易物品ID 列表 —— 整包模式下每条就是一个物品 id，",
                        "         如 \"somemod:custom_item\"。",
                        " 效果：该物品除 ignored_nbt_keys 外的全部顶层 NBT 参与身份哈希。",
                        " 不适合：枪械 / 工具 / 容器 / 背包 —— 弹药数、耐久、内容物一变就多一个商品。",
                        " 注意：",
                        "  · 没写进任何规则、也不是药水 / 附魔书的物品，只按 item id 交易（不看 NBT）。",
                        "  · 箱子 / 潜影盒 / 背包类一律不要加，内容状态会让商品数量爆炸。",
                        "---------------------------------------------------------------------")
                .defineListAllowEmpty("full_nbt_items", List.of(), VirtualMarketVariantConfig::isNonBlankString);

        KEY_FILTER_ITEMS = builder
                .comment(
                        "---------------------------------------------------------------------",
                        "【教程 2 · key_filter_items】键筛选模式：只让可交易物品ID 的指定字段参与身份",
                        "",
                        " 什么时候用：NBT 里既有身份信息、又有易变状态（枪、弹药、配件、工作台等）。",
                        " 写法：每条是一个可交易物品ID，格式 \"物品id=身份键1,身份键2\"",
                        "  · = 左边是物品 id；右边是参与身份的顶层 NBT 键，逗号分隔；",
                        "  · 键名末尾的 * 表示前缀匹配：Attachment* 会命中 AttachmentSCOPE / AttachmentMUZZLE；",
                        "  · 可再用 | 追加「只对本物品生效的代表栈重置键」，例如：",
                        "      \"somemod:gun=GunId,Attachment*|AmmoCount,Heat\"",
                        "    表示：身份只看 GunId 和配件；生成货架模板时清掉 AmmoCount / Heat。",
                        " 为什么需要重置段：身份不看的状态如果留在代表栈里，买家会拿到卖出那一刻的状态，",
                        " 可能白拿弹药 / 热度。",
                        " 注意：| 后面的键不能同时出现在 = 右边的身份键里（见文件顶部铁律）。",
                        "---------------------------------------------------------------------")
                .defineListAllowEmpty("key_filter_items", DEFAULT_KEY_FILTERS, VirtualMarketVariantConfig::isNonBlankString);

        IGNORED_NBT_KEYS = builder
                .comment(
                        "---------------------------------------------------------------------",
                        "【教程 3 · ignored_nbt_keys】算身份时全局忽略的字段",
                        "",
                        " 什么时候用：某个 NBT 键「不应该决定这是什么商品」，且对所有可交易物品ID 都成立。",
                        " 默认值：",
                        "  · Damage      耐久损耗（价格按耐久折算，但不算不同商品）",
                        "  · RepairCost  铁砧累计惩罚",
                        "  · display     自定义名 / Lore",
                        " 效果：所有按 NBT 分身份的可交易物品ID 都不看这些键 -> 掉耐久、改名不会分裂商品。",
                        " 与教程 4 的区别：这里只影响算哈希，不改代表栈里的实际数据。",
                        " 注意：改动这里会改变已有变体的哈希，已登记商品可能对不上旧条目。",
                        "---------------------------------------------------------------------")
                .defineListAllowEmpty("ignored_nbt_keys", DEFAULT_IGNORED, VirtualMarketVariantConfig::isNonBlankString);

        BLUEPRINT_RESET_KEYS = builder
                .comment(
                        "---------------------------------------------------------------------",
                        "【教程 4 · blueprint_reset_keys】生成代表栈时全局删除的字段",
                        "",
                        " 什么时候用：某个状态字段不参与身份，但必须从货架模板里清掉。",
                        " 代表栈 = 卖出时复制出来、用于货架展示和买入发货的那一叠。",
                        " 与教程 3 的区别：教程 3 只影响算哈希；这里是真的从模板上删掉数据。",
                        " 默认 Damage/RepairCost/display：卖受损物品后，买回来是满耐久、无自定义名的那一叠。",
                        " 模组专用的计数器（弹药数等）请写进该物品的 | 段（教程 2），不要写在这里 ——",
                        " 这里的键会作用于所有按 NBT 区分的可交易物品ID。",
                        " 铁律：参与身份的键不能写在这里，否则展示栈哈希与卖出时不一致（货架绑定错位）。",
                        "---------------------------------------------------------------------")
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
