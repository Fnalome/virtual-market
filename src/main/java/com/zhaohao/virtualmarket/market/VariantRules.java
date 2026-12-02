package com.zhaohao.virtualmarket.market;

import net.minecraft.resources.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「哪些物品读 NBT 区分身份」的可配置规则。
 *
 * <p>4.x / 5.x 早期把白名单写死在 {@link MarketKey} 里（药水、附魔书）。枪械/弹药/配件
 * 这类模组（TACZ 等）靠 NBT 里的 {@code GunId} / {@code AmmoId} / {@code AttachmentId}
 * 区分具体物品，光看 item id 全是一种商品 —— 现在改成：
 *
 * <ul>
 *   <li><b>内置白名单</b>：药水 / 附魔书，永远读 NBT（旧存档与旧行为不变）；</li>
 *   <li><b>整包模式</b>（{@code full_nbt_items}）：只给 item id，除全局忽略键外的全部顶层 NBT 参与身份；</li>
 *   <li><b>键筛选模式</b>（{@code key_filter_items}）：{@code "mod:item=KeyA,KeyB,Attachment*"}，
 *       只有列出的顶层键参与身份，其余一律不看（枪的弹药数、开火模式、热度这类易变状态就不会把商品打散）；</li>
 *   <li><b>全局忽略键</b>（{@code ignored_nbt_keys}）与<b>代表栈重置键</b>（{@code blueprint_reset_keys}）。</li>
 * </ul>
 *
 * <p><b>只在本类做解析、合并与快照</b>，{@link MarketKey} 只问 {@link #hasVariant} /
 * {@link #ruleFor}。配置值由 {@code VirtualMarketVariantConfig} 读取后灌进来，
 * 服务端在玩家登录 / 打开界面时把 {@link #snapshot()} 推给客户端，
 * 保证两端用<b>同一套</b>规则算哈希（哈希由客户端现算，规则漂移会让货架与 tooltip 全部失配）。
 *
 * <p><b>哈希算法仍冻结在 h1</b>：本类只改变「取哪些键」，不改变规范化文法。
 * 默认忽略键与内置白名单跟 5.0.0 完全一致，所以旧存档的药水 / 附魔书变体不变。
 * 玩家自行改规则后，已登记商品可能对不上旧变体 —— 这是预期，改规则前请先清空市场或接受旧条目失联。
 */
public final class VariantRules {

    private static final Logger LOGGER = LogManager.getLogger("virtual_market");

    /** 键名末尾的星号表示前缀匹配，例如 {@code Attachment*} 命中 AttachmentSCOPE / AttachmentMUZZLE... */
    public static final String WILDCARD_SUFFIX = "*";

    /** 单条规则的键数上限：防止配置写错（比如把整段文档贴进去）撑爆内存。 */
    public static final int MAX_KEYS_PER_ITEM = 256;

    /** 配置项 / 同步包里的列表条数上限。 */
    public static final int MAX_RULES = 1024;

    /** 内置白名单：这些物品永远按 NBT 区分，即使配置文件被清空。 */
    private static final Set<ResourceLocation> BUILTIN = Set.of(
            new ResourceLocation("minecraft", "potion"),
            new ResourceLocation("minecraft", "splash_potion"),
            new ResourceLocation("minecraft", "lingering_potion"),
            new ResourceLocation("minecraft", "enchanted_book"));

    /** 「全部顶层键都参与、没有额外重置键」的规则。 */
    private static final Rule ALL_KEYS = new Rule(Set.of(), Set.of());

    /** 默认全局忽略键：与 5.0.0 写死的行为一致（见旧版 {@code DROPPED_TOP_KEYS}）。 */
    private static final List<String> DEFAULT_IGNORED = List.of("Damage", "RepairCost", "display");

    /**
     * 全局默认的代表栈重置键：只放「任何模组身上都说得通」的通用键。
     *
     * <p>模组专用状态（TACZ 的弹药数、热度……）走<b>规则里的</b> {@code resetKeys()}，
     * 也就是配置项 {@code key_filter_items} 里 {@code |} 后半段 —— 这样它们只作用在
     * 该物品上，不会误伤别的模组里同名的键。
     */
    private static final List<String> DEFAULT_RESET = List.of("Damage", "RepairCost", "display");

    /**
     * 一条规则。
     *
     * @param keys      参与身份的顶层键（空集 = 全部键）
     * @param resetKeys 生成代表栈时额外剔除的顶层键（只作用于本物品；与全局重置键取并集）
     */
    public record Rule(Set<String> keys, Set<String> resetKeys) {

        public Rule {
            keys = Set.copyOf(keys);
            resetKeys = Set.copyOf(resetKeys);
        }
    }

    /** 同步给客户端的一整套规则（字符串形态，避免包结构跟着配置结构变）。 */
    public record Snapshot(List<String> fullNbtItems,
                           List<String> keyFilterItems,
                           List<String> ignoredNbtKeys,
                           List<String> blueprintResetKeys) {
    }

    private static volatile Map<ResourceLocation, Rule> rules = Map.of();
    private static volatile Set<String> ignoredKeys = Set.copyOf(DEFAULT_IGNORED);
    private static volatile Set<String> resetKeys = Set.copyOf(DEFAULT_RESET);

    private VariantRules() {
    }

    /**
     * 用配置（或服务端同步来的）规则整体替换当前规则。
     *
     * <p>内置白名单仍会并入：配置文件里删掉某一行不会让药水/附魔书退化成普通物品。
     */
    public static synchronized void apply(List<String> fullNbtItems,
                                          List<String> keyFilterItems,
                                          List<String> ignoredNbtKeys,
                                          List<String> blueprintResetKeys) {
        Map<ResourceLocation, Rule> next = new HashMap<>();
        for (ResourceLocation id : BUILTIN) {
            next.put(id, ALL_KEYS);
        }

        int count = 0;
        for (String raw : safe(fullNbtItems)) {
            if (++count > MAX_RULES) {
                LOGGER.warn("[virtual_market] full_nbt_items 超过 {} 条，多余的条目被忽略", MAX_RULES);
                break;
            }
            ResourceLocation id = parseId(raw);
            if (id == null) {
                continue;
            }
            next.put(id, ALL_KEYS);
        }

        count = 0;
        for (String raw : safe(keyFilterItems)) {
            if (++count > MAX_RULES) {
                LOGGER.warn("[virtual_market] key_filter_items 超过 {} 条，多余的条目被忽略", MAX_RULES);
                break;
            }
            int eq = raw.indexOf('=');
            if (eq <= 0) {
                LOGGER.warn("[virtual_market] key_filter_items 条目缺少 \"mod:item=Key\" 格式，已忽略: {}", raw);
                continue;
            }
            ResourceLocation id = parseId(raw.substring(0, eq));
            Rule rule = id == null ? null : parseKeyFilter(raw);
            if (rule != null) {
                next.put(id, rule);
            }
        }

        rules = Collections.unmodifiableMap(next);
        ignoredKeys = normalize(ignoredNbtKeys, DEFAULT_IGNORED);
        resetKeys = normalize(blueprintResetKeys, DEFAULT_RESET);
    }

    /** 该物品 id 是否读 NBT 区分身份（内置白名单 + 配置）。 */
    public static boolean hasVariant(ResourceLocation id) {
        return BUILTIN.contains(id) || rules.containsKey(id);
    }

    /** 该物品的键筛选规则；没配置过的物品返回「全部键」。 */
    public static Rule ruleFor(ResourceLocation id) {
        return rules.getOrDefault(id, ALL_KEYS);
    }

    /** 全局忽略的顶层键（任何按 NBT 区分的物品都不参与身份）。 */
    public static Set<String> ignoredKeys() {
        return ignoredKeys;
    }

    /** 生成代表栈时要剔除的顶层键（身份键不在此列时才会被剔掉）。 */
    public static Set<String> resetKeys() {
        return resetKeys;
    }

    /** 当前规则的可传输快照（服务端 → 客户端）。 */
    public static Snapshot snapshot() {
        List<String> fullItems = new ArrayList<>();
        List<String> keyFilters = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Rule> entry : rules.entrySet()) {
            Rule rule = entry.getValue();
            if (rule.keys().isEmpty()) {
                // 内置白名单也会进 fullItems；客户端解析后是等价规则，无副作用
                fullItems.add(entry.getKey().toString());
            } else {
                String text = entry.getKey() + "=" + String.join(",", rule.keys());
                if (!rule.resetKeys().isEmpty()) {
                    text += "|" + String.join(",", rule.resetKeys());
                }
                keyFilters.add(text);
            }
        }
        fullItems.sort(String::compareTo);
        keyFilters.sort(String::compareTo);
        List<String> ignored = new ArrayList<>(ignoredKeys);
        ignored.sort(String::compareTo);
        List<String> reset = new ArrayList<>(resetKeys);
        reset.sort(String::compareTo);
        return new Snapshot(fullItems, keyFilters, ignored, reset);
    }

    // ------------------------------------------------------------------
    // 解析
    // ------------------------------------------------------------------

    @Nullable
    private static Rule parseKeyFilter(String raw) {
        int eq = raw.indexOf('=');
        if (eq <= 0 || eq == raw.length() - 1) {
            LOGGER.warn("[virtual_market] key_filter_items 条目格式应为 \"mod:item=Key1,Key2\"，已忽略: {}", raw);
            return null;
        }
        String body = raw.substring(eq + 1);
        String identityPart = body;
        String resetPart = "";
        int bar = body.indexOf('|');
        if (bar >= 0) {
            identityPart = body.substring(0, bar);
            resetPart = body.substring(bar + 1);
        }

        Set<String> keys = parseKeyList(identityPart);
        if (keys.isEmpty()) {
            LOGGER.warn("[virtual_market] key_filter_items 条目没有列出任何身份键，已忽略: {}", raw);
            return null;
        }
        return new Rule(keys, parseKeyList(resetPart));
    }

    /** 逗号分隔的键名列表；空串返回空集合。 */
    private static Set<String> parseKeyList(String text) {
        Set<String> keys = new LinkedHashSet<>();
        for (String part : text.split(",")) {
            String key = part.trim();
            if (!key.isEmpty()) {
                keys.add(key);
            }
        }
        if (keys.size() > MAX_KEYS_PER_ITEM) {
            LOGGER.warn("[virtual_market] 单条规则的键数超过 {}，已截断（原文本: {}）", MAX_KEYS_PER_ITEM, text);
            List<String> truncated = new ArrayList<>(keys).subList(0, MAX_KEYS_PER_ITEM);
            keys = new LinkedHashSet<>(truncated);
        }
        return keys;
    }

    @Nullable
    private static ResourceLocation parseId(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (text.isEmpty()) {
            return null;
        }
        ResourceLocation id = ResourceLocation.tryParse(text);
        if (id == null) {
            LOGGER.warn("[virtual_market] 变体规则里的物品 id 不合法，已忽略: {}", text);
        }
        return id;
    }

    private static Set<String> normalize(@Nullable List<String> input, List<String> fallback) {
        List<String> source = input == null ? fallback : input;
        Set<String> out = new LinkedHashSet<>();
        int count = 0;
        for (String raw : source) {
            if (++count > MAX_RULES) {
                break;
            }
            if (raw != null && !raw.isBlank()) {
                out.add(raw.trim());
            }
        }
        return Collections.unmodifiableSet(out);
    }

    private static List<String> safe(@Nullable List<String> input) {
        return input == null ? List.of() : input;
    }
}
