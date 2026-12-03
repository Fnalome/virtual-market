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
 * 「哪些物品按 NBT 区分身份、看哪些键」的规则引擎。
 *
 * <p>规则来自配置文件（{@link com.zhaohao.virtualmarket.config.VirtualMarketVariantConfig}），
 * 服务端在玩家登录 / 推价目表前把原始规则串同步给客户端，两端用同一套解析。
 *
 * <p><b>语法是本模组自定义的</b>（TOML 只把它们当普通字符串）：
 *
 * <ul>
 *   <li>物品 ID / 身份键 / 忽略键 / 清空键都支持 {@code *} 通配（任意位置，匹配任意字符串），如 {@code minecraft:*_banner}、{@code Attachment*}、{@code *Amount}；</li>
 *   <li>{@code key_filter_items} 的格式是 {@code "物品ID=身份键1,身份键2|清空键1,清空键2"}；</li>
 *   <li>{@code full_nbt_items} 的格式是 {@code "物品ID|排除键1,排除键2"}（整包模式下的排除项）；</li>
 *   <li>{@code |} 后面统一语义：既不参与区分，也会从货架样品里清掉。</li>
 * </ul>
 *
 * <p>药水 / 附魔书 / 旗帜写在配置默认值里（见配置文件教程 1），和其他模组物品一样可增删。
 *
 * <p>哈希算法冻结在 h1：本类只决定「取哪些键」，不改变规范化文法；默认规则下
 * 旧存档的药水 / 附魔书变体哈希不变。
 */
public final class VariantRules {

    private static final Logger LOGGER = LogManager.getLogger("virtual_market");

    /** 星号表示「任意长度字符串」的通配符，可出现在任意位置。 */
    public static final String WILDCARD_SUFFIX = "*";

    /** 单条规则的键数上限。 */
    public static final int MAX_KEYS_PER_ITEM = 256;

    /** 配置项 / 同步包里的列表条数上限。 */
    public static final int MAX_RULES = 1024;


    /** 默认全局忽略键：与 5.0.0 写死的行为一致。 */
    private static final List<String> DEFAULT_IGNORED = List.of("Damage", "RepairCost", "display");

    /** 默认全局重置键：只放通用键。 */
    private static final List<String> DEFAULT_RESET = List.of("Damage", "RepairCost", "display");

    /** 配置尚未加载时的兜底规则：全部键、默认忽略。 */
    private static final Rule FALLBACK = new Rule(Set.of(), Set.copyOf(DEFAULT_IGNORED), Set.of());

    /**
     * 一条规则。
     *
     * @param keys    参与身份的顶层键（空集 = 全部键，只用于整包模式）
     * @param ignored 不参与身份的顶层键（已并入全局忽略）
     * @param reset   生成货架样品时额外剔除的顶层键
     */
    public record Rule(Set<String> keys, Set<String> ignored, Set<String> reset) {

        public Rule {
            keys = Set.copyOf(keys);
            ignored = Set.copyOf(ignored);
            reset = Set.copyOf(reset);
        }
    }

    /** 前缀通配的规则（{@code somemod:*}、{@code Attachment*}）。 */
    private record PatternRule(String pattern, Rule rule) {
    }

    /** 同步给客户端的一整套规则（原始字符串形态）。 */
    public record Snapshot(List<String> fullNbtItems,
                           List<String> keyFilterItems,
                           List<String> ignoredNbtKeys,
                           List<String> blueprintResetKeys) {
    }

    private static volatile Map<ResourceLocation, Rule> exact = Map.of();
    private static volatile List<PatternRule> patterns = List.of();
    private static volatile List<String> rawFullNbtItems = List.of();
    private static volatile List<String> rawKeyFilterItems = List.of();
    private static volatile Set<String> ignoredKeys = Set.copyOf(DEFAULT_IGNORED);
    private static volatile Set<String> resetKeys = Set.copyOf(DEFAULT_RESET);

    private VariantRules() {
    }

    /** 用配置（或服务端同步来的）规则整体替换当前规则。 */
    public static synchronized void apply(List<String> fullNbtItems,
                                          List<String> keyFilterItems,
                                          List<String> ignoredNbtKeys,
                                          List<String> blueprintResetKeys) {
        Set<String> globalIgnored = normalize(ignoredNbtKeys, DEFAULT_IGNORED);
        Map<ResourceLocation, Rule> exactMap = new HashMap<>();
        List<PatternRule> patternList = new ArrayList<>();

        int count = 0;
        for (String raw : safe(fullNbtItems)) {
            if (++count > MAX_RULES) {
                LOGGER.warn("[virtual_market] full_nbt_items 超过 {} 条，多余的条目被忽略", MAX_RULES);
                break;
            }
            parseFullEntry(raw, globalIgnored, exactMap, patternList);
        }

        count = 0;
        for (String raw : safe(keyFilterItems)) {
            if (++count > MAX_RULES) {
                LOGGER.warn("[virtual_market] key_filter_items 超过 {} 条，多余的条目被忽略", MAX_RULES);
                break;
            }
            parseFilterEntry(raw, globalIgnored, exactMap, patternList);
        }

        exact = Map.copyOf(exactMap);
        patterns = List.copyOf(patternList);
        ignoredKeys = globalIgnored;
        resetKeys = normalize(blueprintResetKeys, DEFAULT_RESET);
        rawFullNbtItems = List.copyOf(safe(fullNbtItems));
        rawKeyFilterItems = List.copyOf(safe(keyFilterItems));
    }

    /** 该物品 id 是否读 NBT 区分身份（配置规则）。 */
    public static boolean hasVariant(ResourceLocation id) {
        if (exact.containsKey(id)) {
            return true;
        }
        String text = id.toString();
        for (PatternRule rule : patterns) {
            if (matches(rule.pattern(), text)) {
                return true;
            }
        }
        return false;
    }

    /** 该物品的规则；没配置过返回兜底规则。 */
    public static Rule ruleFor(ResourceLocation id) {
        Rule rule = exact.get(id);
        if (rule != null) {
            return rule;
        }
        String text = id.toString();
        for (PatternRule pattern : patterns) {
            if (matches(pattern.pattern(), text)) {
                return pattern.rule();
            }
        }
        return FALLBACK;
    }

    /** 全局忽略的顶层键。 */
    public static Set<String> ignoredKeys() {
        return ignoredKeys;
    }

    /** 生成代表栈时要剔除的顶层键（全局）。 */
    public static Set<String> resetKeys() {
        return resetKeys;
    }

    /** 当前规则的原始串快照（服务端 → 客户端）。 */
    public static Snapshot snapshot() {
        return new Snapshot(rawFullNbtItems, rawKeyFilterItems,
                sorted(ignoredKeys), sorted(resetKeys));
    }

    // ------------------------------------------------------------------
    // 解析：整包模式
    // ------------------------------------------------------------------

    /**
     * {@code "物品ID[|排除键1,排除键2]"}；物品 ID 支持 {@code *} 通配。
     *
     * <p>排除键 = 不参与区分，同时会从货架样品里清掉。
     */
    private static void parseFullEntry(String raw, Set<String> globalIgnored,
                                       Map<ResourceLocation, Rule> exactMap,
                                       List<PatternRule> patternList) {
        String body = raw.trim();
        int bar = body.indexOf('|');
        String idPart = (bar >= 0 ? body.substring(0, bar) : body).trim();
        Set<String> excluded = bar >= 0 ? parseKeyList(body.substring(bar + 1)) : Set.of();
        Set<String> ignored = union(globalIgnored, excluded);
        putTarget(idPart, new Rule(Set.of(), ignored, excluded), exactMap, patternList);
    }

    // ------------------------------------------------------------------
    // 解析：键筛选模式
    // ------------------------------------------------------------------

    /**
     * {@code "物品ID=身份键1,身份键2[|清空键1,清空键2]"}；物品 ID 与身份键都支持 {@code *} 通配。
     */
    private static void parseFilterEntry(String raw, Set<String> globalIgnored,
                                         Map<ResourceLocation, Rule> exactMap,
                                         List<PatternRule> patternList) {
        String body = raw.trim();
        int eq = body.indexOf('=');
        if (eq <= 0) {
            LOGGER.warn("[virtual_market] key_filter_items 条目缺少 物品ID=身份键 的格式，已忽略: {}", raw);
            return;
        }
        int bar = body.indexOf('|', eq + 1);
        String idPart = body.substring(0, eq).trim();
        String identityPart = (bar >= 0 ? body.substring(eq + 1, bar) : body.substring(eq + 1)).trim();
        String resetPart = bar >= 0 ? body.substring(bar + 1) : "";
        Set<String> keys = parseKeyList(identityPart);
        if (keys.isEmpty()) {
            LOGGER.warn("[virtual_market] key_filter_items 条目没有列出任何身份键，已忽略: {}", raw);
            return;
        }
        Set<String> reset = parseKeyList(resetPart);
        putTarget(idPart, new Rule(keys, globalIgnored, reset), exactMap, patternList);
    }

    /** 物品 ID 含 {@code *} 时按 glob 通配登记（{@code somemod:*}、{@code minecraft:*_banner}）；否则按完整 id 登记。 */
    private static void putTarget(String token, Rule rule,
                                  Map<ResourceLocation, Rule> exactMap,
                                  List<PatternRule> patternList) {
        if (token.isEmpty()) {
            LOGGER.warn("[virtual_market] 规则里的物品 ID 为空，已忽略");
            return;
        }
        if (token.indexOf('*') >= 0) {
            if (token.equals(WILDCARD_SUFFIX)) {
                LOGGER.warn("[virtual_market] 单独一个 * 会匹配所有物品，已忽略；请写出前缀，如 somemod:*");
                return;
            }
            patternList.add(new PatternRule(token, rule));
            return;
        }
        ResourceLocation id = ResourceLocation.tryParse(token);
        if (id == null) {
            LOGGER.warn("[virtual_market] 规则里的物品 id 不合法，已忽略: {}", token);
            return;
        }
        exactMap.put(id, rule);
    }

    /**
     * 逗号分隔的键名列表。
     *
     */
    private static Set<String> parseKeyList(String text) {
        Set<String> keys = new LinkedHashSet<>();
        for (String part : text.split(",")) {
            String key = part.trim();
            if (key.isEmpty()) {
                continue;
            }
            keys.add(key);
        }
        if (keys.size() > MAX_KEYS_PER_ITEM) {
            LOGGER.warn("[virtual_market] 单条规则的键数超过 {}，已截断（原文本: {}）", MAX_KEYS_PER_ITEM, text);
            return new LinkedHashSet<>(new ArrayList<>(keys).subList(0, MAX_KEYS_PER_ITEM));
        }
        return keys;
    }

    private static Set<String> normalize(@Nullable List<String> input, List<String> fallback) {
        List<String> source = input == null ? fallback : input;
        Set<String> out = new LinkedHashSet<>();
        int count = 0;
        for (String raw : source) {
            if (++count > MAX_RULES) {
                break;
            }
            if (raw == null) {
                continue;
            }
            String key = raw.trim();
            if (key.isEmpty()) {
                continue;
            }
            if (key.indexOf('|') >= 0) {
                LOGGER.warn("[virtual_market] 这个列表里不能写 |，已忽略: {}", key);
                continue;
            }
            out.add(key);
        }
        return Collections.unmodifiableSet(out);
    }

    /**
     * glob 匹配：{@code *} 代表任意长度（含空）的字符，可出现在任意位置。
     *
     * <p>例如 {@code minecraft:*_banner}、{@code Attachment*}、{@code *Amount}。
     */
    public static boolean matches(String pattern, String text) {
        int pi = 0;
        int ti = 0;
        int star = -1;
        int mark = 0;
        while (ti < text.length()) {
            if (pi < pattern.length() && pattern.charAt(pi) == '*') {
                star = pi++;
                mark = ti;
            } else if (pi < pattern.length() && pattern.charAt(pi) == text.charAt(ti)) {
                pi++;
                ti++;
            } else if (star >= 0) {
                pi = star + 1;
                ti = ++mark;
            } else {
                return false;
            }
        }
        while (pi < pattern.length() && pattern.charAt(pi) == '*') {
            pi++;
        }
        return pi == pattern.length();
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        if (b.isEmpty()) {
            return a;
        }
        Set<String> out = new LinkedHashSet<>(a);
        out.addAll(b);
        return Collections.unmodifiableSet(out);
    }

    private static List<String> sorted(Set<String> set) {
        List<String> list = new ArrayList<>(set);
        list.sort(String::compareTo);
        return list;
    }

    private static List<String> safe(@Nullable List<String> input) {
        return input == null ? List.of() : input;
    }
}
