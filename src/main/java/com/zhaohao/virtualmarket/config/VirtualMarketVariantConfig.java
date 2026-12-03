package com.zhaohao.virtualmarket.config;

import com.zhaohao.virtualmarket.market.VariantRules;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.loading.FMLPaths;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 变体规则配置，落在 {@code config/virtual_market-common.toml}。
 *
 * <p>注释按玩家视角写：每项配置一份【教程 N】，只讲「适合什么 / 怎么写 / 别拿它干什么」。
 *
 * <p>升级合并：本类额外维护一个内部记账文件 {@value #STATE_FILE}，记录「上一版默认值」。
 * 版本号变化时，把新版默认值里<b>新增</b>的条目并进玩家配置，不改动玩家自己加 / 删的内容；
 * 合并后写回配置文件。首次引入机制时只记账不合并，避免把玩家删掉的默认值又塞回去。
 *
 * <p>实现侧用 {@link ModConfig.Type#COMMON}：多人时以服务端这份为准，服务端在玩家登录 /
 * 打开界面时把规则推给客户端（{@link VariantRules#snapshot()}）。
 */
public final class VirtualMarketVariantConfig {

    private VirtualMarketVariantConfig() {
    }

    private static final Logger LOGGER = LogManager.getLogger("virtual_market");

    /** 默认值版本：每次改动 DEFAULT_* 内容就 +1，玩家升级时会自动合并新增项。 */
    private static final int DEFAULTS_VERSION = 2;

    /** 内部记账文件（就在 config 目录下，不是给玩家改的）。 */
    private static final String STATE_FILE = "virtual_market-defaults.txt";

    public static final ForgeConfigSpec SPEC;

    /** 整包 NBT 模式的可交易物品ID（物品 id，可带末尾 *）。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> FULL_NBT_ITEMS;

    /** 键筛选模式的可交易物品ID 规则列表。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> KEY_FILTER_ITEMS;

    /** 全局忽略的顶层 NBT 键。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> IGNORED_NBT_KEYS;

    /** 全局：生成代表栈时剔除的顶层 NBT 键。 */
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> BLUEPRINT_RESET_KEYS;

    /**
     * 默认整包列表：药水 / 附魔书 / 旗帜和普通模组物品一样放在配置里，玩家可以删改。
     *
     * <p>哈希兼容：整包模式 + 默认忽略键，与旧版代码里写死的白名单算出的规范化文本一致，
     * 所以旧存档里这些商品的变体哈希不变。
     */
    private static final List<String> DEFAULT_FULL = List.of(
            "minecraft:potion",
            "minecraft:splash_potion",
            "minecraft:lingering_potion",
            "minecraft:enchanted_book",
            "minecraft:white_banner",
            "minecraft:orange_banner",
            "minecraft:magenta_banner",
            "minecraft:light_blue_banner",
            "minecraft:yellow_banner",
            "minecraft:lime_banner",
            "minecraft:pink_banner",
            "minecraft:gray_banner",
            "minecraft:light_gray_banner",
            "minecraft:cyan_banner",
            "minecraft:purple_banner",
            "minecraft:blue_banner",
            "minecraft:brown_banner",
            "minecraft:green_banner",
            "minecraft:red_banner",
            "minecraft:black_banner");

    /** 默认键筛选规则：TACZ 的现成示例，用不到可整条删掉。 */
    private static final List<String> DEFAULT_KEY_FILTERS = List.of(
            // 枪：型号 / 皮肤 / 配件参与区分；弹药数、热度、等级等状态只在样品里清掉
            "tacz:modern_kinetic_gun=GunId,GunDisplayId,Attachment*"
                    + "|GunCurrentAmmoCount,HasBulletInBarrel,GunFireMode,HeatAmount,OverHeated,"
                    + "DummyAmmo,MaxDummyAmmo,GunLevelExp,AttachmentLock",
            "tacz:ammo=AmmoId",
            "tacz:attachment=AttachmentId",
            "tacz:ammo_box=AmmoId|AmmoCount",
            "tacz:workbench_a=BlockId",
            "tacz:workbench_b=BlockId",
            "tacz:workbench_c=BlockId");

    private static final List<String> DEFAULT_IGNORED = List.of("Damage", "RepairCost", "display");

    private static final List<String> DEFAULT_RESET = List.of("Damage", "RepairCost", "display");

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();

        builder.comment(
                        "============================================================",
                        " Virtual Market · 交易身份配置（玩家说明）",
                        "",
                        " 这个文件决定：市场怎么判断两个物品是不是同一种商品。",
                        "",
                        " 默认规则：物品 ID 相同，就是同一种商品。",
                        " 有些模组用附加数据（NBT）区分具体物品。",
                        "",
                        " 这里告诉市场：哪些物品要看 NBT，看哪些 NBT。",
                        " 改完保存，重启游戏生效；联机时以服务端这份文件为准。",
                        "",
                        " 物品 ID 怎么查：",
                        "  1. 按 F3 + H 打开高级提示，鼠标放物品上看。",
                        "  2. 拿在手里执行 /vm price，输出里“交易 ID：”冒号前就是物品 ID。",
                        "",
                        " 本文件里填的每一项（可交易物品ID）：",
                        "  要么是一个物品 ID（可带末尾 *）；",
                        "  要么是“物品ID=数据名”整条规则。",
                        "",
                        " * 和 | 是本模组自定义的写法，不是文件格式自带的功能：",
                        "  *  写在物品 ID 或身份数据名的末尾，表示“以它开头的都算”。",
                        "     例：somemod:*、somemod:gun*、Attachment*",
                        "  |  分隔“参与区分的 NBT”和“不参与区分、并会从货架样品清空的 NBT”。",
                        " 教程 3、4 的列表只接受精确名字，不支持这两个符号。",
                        "",
                        " 升级本模组时，新增的默认规则会自动合并进来，不会覆盖你改过的内容。",
                        " 注意：改规则后，以前卖过的商品可能对不上新规则，",
                        " 表现为货架上多出同 ID 的新条目。这是正常的。",
                        "============================================================")
                .push("variant");

        FULL_NBT_ITEMS = builder
                .comment(
                        "------------------------------------------------------------",
                        "教程 1：full_nbt_items —— 全部 NBT 都参与区分",
                        "",
                        "写法：",
                        "  full_nbt_items = [\"物品ID\", \"物品ID\"]",
                        "  物品 ID 末尾可加 * 表示前缀通配：",
                        "    \"somemod:*\"      这个模组的所有物品",
                        "    \"somemod:gun*\"   这个模组里 Gun 开头的物品",
                        "  想排除某些 NBT（不参与区分、样品里也清掉），用 | 追加：",
                        "    \"somemod:item|Counter,Heat\"",
                        "",
                        "效果：",
                        "  NBT 有任何不同，就当成不同商品。",
                        "",
                        "适合：",
                        "  NBT 里只有固定分类数据，没有使用后会变化的数值或内容物。",
                        "",
                        "默认值里已经包含（删掉就不再按 NBT 区分）：",
                        "  minecraft:potion / splash_potion / lingering_potion",
                        "  minecraft:enchanted_book",
                        "  16 色旗帜（white_banner … black_banner）",
                        "",
                        "不要用于：",
                        "  箱子、背包、潜影盒：内容物 NBT 会变，里面东西一变就成新商品。",
                        "  有弹药的枪：弹药数 NBT 会变，打几发就成新商品。",
                        "------------------------------------------------------------")
                .defineListAllowEmpty("full_nbt_items", DEFAULT_FULL, VirtualMarketVariantConfig::isNonBlankString);

        KEY_FILTER_ITEMS = builder
                .comment(
                        "------------------------------------------------------------",
                        "教程 2：key_filter_items —— 只让指定 NBT 参与区分",
                        "",
                        "写法：",
                        "  key_filter_items = [\"物品ID=数据名1,数据名2\"]",
                        "  物品 ID 同样支持末尾 *（见教程 1）。",
                        "",
                        "数据名后面加 *：",
                        "  表示以它开头的都算。",
                        "  例：Attachment* 会匹配 AttachmentSCOPE、AttachmentMUZZLE 等。",
                        "  只匹配顶层数据名；写在数据名中间的 * 无效。",
                        "",
                        "| 后面写“不参与区分、并会从样品清空”的 NBT：",
                        "  写法：\"物品ID=参与区分的NBT|要清空的NBT\"",
                        "  例：\"somemod:gun=GunId,Attachment*|AmmoCount\"",
                        "  意思：商品只看 GunId 和配件；货架样品里的 AmmoCount 会清空。",
                        "",
                        "适合：",
                        "  NBT 里同时有固定分类数据和可变状态，只让固定分类数据参与区分。",
                        "",
                        "现成示例：",
                        "  下面列表里默认带着 TACZ 的几条规则，装没装 TACZ 都不影响别的物品，",
                        "  用不到整条删掉即可；NBT 名以你的 TACZ 版本为准。",
                        "------------------------------------------------------------")
                .defineListAllowEmpty("key_filter_items", DEFAULT_KEY_FILTERS, VirtualMarketVariantConfig::isNonBlankString);

        IGNORED_NBT_KEYS = builder
                .comment(
                        "------------------------------------------------------------",
                        "教程 3：ignored_nbt_keys —— 这些 NBT 不参与区分",
                        "",
                        "默认：",
                        "  Damage（耐久磨损）",
                        "  RepairCost（修理消耗）",
                        "  display（自定义名字和描述）",
                        "",
                        "效果：",
                        "  同一件物品掉耐久、改名字，仍然算同一种商品、同一个价格。",
                        "",
                        "只接受精确的 NBT 名，不支持 * 或 |。",
                        "一般不用改；改了之后，以前卖过的商品可能对不上新规则。",
                        "------------------------------------------------------------")
                .defineListAllowEmpty("ignored_nbt_keys", DEFAULT_IGNORED, VirtualMarketVariantConfig::isNonBlankString);

        BLUEPRINT_RESET_KEYS = builder
                .comment(
                        "------------------------------------------------------------",
                        "教程 4：blueprint_reset_keys —— 做货架样品时清空这些 NBT",
                        "",
                        "市场会保存一件样品用来展示和发货。",
                        "买家拿到的是样品的复制品。",
                        "这里列出的 NBT，会在做样品时清掉。",
                        "",
                        "默认清掉：",
                        "  Damage、RepairCost、display",
                        "效果：",
                        "  卖一件用旧的物品，买回来是新的。",
                        "",
                        "只接受精确的 NBT 名，不支持 * 或 |。",
                        "模组自己的计数器，不要写在这里；写到上面教程 2 的 | 后面。",
                        "------------------------------------------------------------")
                .defineListAllowEmpty("blueprint_reset_keys", DEFAULT_RESET, VirtualMarketVariantConfig::isNonBlankString);

        builder.pop();
        SPEC = builder.build();
    }

    private static boolean isNonBlankString(Object value) {
        return value instanceof String text && !text.isBlank();
    }

    /** 配置加载 / 重载时调用；能拿到 ModConfig 时顺便做默认值合并。 */
    public static void reload(@Nullable ModConfig config) {
        if (!SPEC.isLoaded()) {
            return;
        }
        if (config != null) {
            mergeDefaults(config);
        }
        // ConfigValue 的类型是 List<? extends String>，copyOf 顺便把类型收敛成 List<String>
        VariantRules.apply(
                List.copyOf(FULL_NBT_ITEMS.get()),
                List.copyOf(KEY_FILTER_ITEMS.get()),
                List.copyOf(IGNORED_NBT_KEYS.get()),
                List.copyOf(BLUEPRINT_RESET_KEYS.get()));
    }

    /** 兼容没有 ModConfig 的调用（例如 FMLCommonSetup 的兜底）。 */
    public static void reload() {
        reload(null);
    }

    // ------------------------------------------------------------------
    // 默认值合并（升级时自动把新增默认项并进玩家配置）
    // ------------------------------------------------------------------

    /**
     * 与上次记账的默认值比较，把<b>新增</b>的默认条目并入玩家列表。
     *
     * <p>只加不改：玩家自己加的条目原样保留；玩家删掉的旧默认条目不会被重新加回来
     * （因为它已经在上一次的记账里，不算“新增”）。首次引入记账时只记录、不合并。
     */
    private static void mergeDefaults(ModConfig config) {
        Path statePath = FMLPaths.CONFIGDIR.get().resolve(STATE_FILE);
        Map<String, List<String>> state;
        try {
            state = readState(statePath);
        } catch (IOException ex) {
            LOGGER.warn("[virtual_market] 读取默认值记账文件失败，跳过自动合并: {}", statePath, ex);
            return;
        }

        Map<String, List<String>> current = currentDefaults();
        if (state == null) {
            // 第一次运行合并机制：把当前默认值里玩家配置缺少的条目补进去（缺什么补什么）
            state = Map.of();
        }

        int version = parseVersion(state);
        if (version >= DEFAULTS_VERSION) {
            return;
        }

        boolean changed = false;
        changed |= mergeList(FULL_NBT_ITEMS, current.get("full"), state.getOrDefault("full", List.of()));
        changed |= mergeList(KEY_FILTER_ITEMS, current.get("filter"), state.getOrDefault("filter", List.of()));
        changed |= mergeList(IGNORED_NBT_KEYS, current.get("ignored"), state.getOrDefault("ignored", List.of()));
        changed |= mergeList(BLUEPRINT_RESET_KEYS, current.get("reset"), state.getOrDefault("reset", List.of()));
        if (changed) {
            try {
                config.save();
            } catch (Exception ex) {
                LOGGER.warn("[virtual_market] 保存合并后的配置失败（本次运行仍使用合并结果）", ex);
            }
        }
        writeState(statePath, current);
        LOGGER.info("[virtual_market] 默认配置已从版本 {} 合并到 {}（只新增，不覆盖自定义内容）",
                version, DEFAULTS_VERSION);
    }

    /** 把 defaults 中「上次记账里没有、玩家列表里也没有」的条目追加到玩家列表。 */
    private static boolean mergeList(ForgeConfigSpec.ConfigValue<List<? extends String>> value,
                                     List<String> defaults, List<String> applied) {
        List<String> current = new ArrayList<>(value.get());
        List<String> additions = new ArrayList<>();
        for (String entry : defaults) {
            if (!applied.contains(entry) && !current.contains(entry)) {
                additions.add(entry);
            }
        }
        if (additions.isEmpty()) {
            return false;
        }
        current.addAll(additions);
        value.set(current);
        return true;
    }

    private static Map<String, List<String>> currentDefaults() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        map.put("full", DEFAULT_FULL);
        map.put("filter", DEFAULT_KEY_FILTERS);
        map.put("ignored", DEFAULT_IGNORED);
        map.put("reset", DEFAULT_RESET);
        return map;
    }

    /** 读记账文件；文件不存在返回 null。每行 {@code key=value}，同一个 key 可重复。 */
    @Nullable
    private static Map<String, List<String>> readState(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            return null;
        }
        Map<String, List<String>> state = new LinkedHashMap<>();
        for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            state.computeIfAbsent(key, k -> new ArrayList<>()).add(line.substring(eq + 1));
        }
        return state;
    }

    private static void writeState(Path path, Map<String, List<String>> defaults) {
        List<String> lines = new ArrayList<>();
        lines.add("version=" + DEFAULTS_VERSION);
        defaults.forEach((key, values) -> values.forEach(value -> lines.add(key + "=" + value)));
        try {
            Files.createDirectories(path.getParent());
            Files.write(path, lines, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            LOGGER.warn("[virtual_market] 写入默认值记账文件失败: {}", path, ex);
        }
    }

    private static int parseVersion(Map<String, List<String>> state) {
        List<String> values = state.get("version");
        if (values == null || values.isEmpty()) {
            return 0;
        }
        try {
            return Integer.parseInt(values.get(0).trim());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
}
