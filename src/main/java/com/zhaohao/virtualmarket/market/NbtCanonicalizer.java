package com.zhaohao.virtualmarket.market;

import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/**
 * 把 NBT 规范化成<b>确定性的紧凑文本</b>，供 {@link MarketKey} 取哈希。
 *
 * <p>为什么不直接 {@code tag.getAsString()}：
 *
 * <ul>
 *   <li>{@link CompoundTag} 底层是 {@code HashMap}，迭代顺序不保证（同桶冲突时与插入顺序有关）；</li>
 *   <li>SNBT 带数字类型后缀，逻辑上同一个 {@code 5} 可能写成 {@code 5b} 也可能是 {@code 5}；</li>
 *   <li>附魔书的效果列表顺序可能与合成路径有关，内容相同的两本书应视为同一商品；</li>
 *   <li>自定义名 / 耐久不构成身份，必须剔除。</li>
 * </ul>
 *
 * <p>产出文法（无空格紧凑文本）：
 * <pre>
 *   复合：{"a":1,"b":"x"}          键按 String.compareTo 排序
 *   列表：[1,2]                     默认保序；集合语义的列表按元素文本排序
 *   数组：[B;1,2] [I;..] [L;..]
 *   字符串：双引号，转义 \" 与控制字符
 *   数字：整型统一成十进制 long；float/double 按 double 输出
 * </pre>
 *
 * <p><b>取哪些键由调用方决定</b>（{@link VariantRules}）：顶层可以只挑几个键
 * （例如 TACZ 的 {@code GunId} / {@code Attachment*}），其余键一律不参与本文本；
 * 顶层还有一个全局忽略键集合。嵌套层不再过滤 —— 选中 {@code Attachment*} 就等于
 * 让整棵配件 NBT 参与身份。
 *
 * <p><b>附魔信息不会被过滤</b>：{@code Enchantments} / {@code StoredEnchantments}
 * 都是完整参与哈希的（其中 {@link #SET_LISTS} 里的列表按集合处理，顺序不影响结果），
 * 所以附魔书按「附魔种类 + 等级」分开、附魔装备也不会互相混同。
 * 会被剔除的只有顶层 {@code Damage} / {@code RepairCost} / {@code display}
 * 这类不构成身份、或一变就换商品的键。
 */
public final class NbtCanonicalizer {

    /**
     * 语义上是「集合」的列表：元素顺序无关，规范化时按元素文本排序。
     *
     * <p>{@code StoredEnchantments}：附魔书；{@code Enchantments}：普通附魔装备；
     * {@code CustomPotionEffects}：自定义药水效果。
     * 其余列表（例如 Lore 行）保持原顺序。
     */
    private static final Set<String> SET_LISTS = Set.of("StoredEnchantments", "Enchantments", "CustomPotionEffects");

    private NbtCanonicalizer() {
    }

    /** 规范化整棵 NBT 树；null / 空标签返回 {@code {}}。 */
    public static String canonicalText(@Nullable CompoundTag tag) {
        return canonicalText(tag, Set.of(), Set.of());
    }

    /**
     * 按规则规范化 NBT 树。
     *
     * @param includedKeys 参与身份的顶层键；<b>空集 = 全部顶层键</b>。含 {@code *} 时按 glob 通配（任意位置）
     * @param ignoredKeys  顶层一律剔除的键（{@link #canonicalText(CompoundTag)} 的空集版本不做剔除）
     * @return null / 空标签 / 选中键全都不存在时返回 {@code {}}
     */
    public static String canonicalText(@Nullable CompoundTag tag,
                                       Set<String> includedKeys,
                                       Set<String> ignoredKeys) {
        if (tag == null || tag.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder(64);
        writeCompound(sb, tag, true, includedKeys, ignoredKeys);
        return sb.toString();
    }

    /** UTF-8 字节的 SHA-256，输出 64 位小写 hex（完整 256 位，不截断）。 */
    public static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            // JDK 一定带 SHA-256，这里只可能出现在被阉割的运行时上
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    // ------------------------------------------------------------------
    // 遍历
    // ------------------------------------------------------------------

    private static void writeCompound(StringBuilder sb, CompoundTag tag, boolean topLevel,
                                      Set<String> includedKeys, Set<String> ignoredKeys) {
        List<String> keys = new ArrayList<>(tag.getAllKeys());
        keys.sort(String::compareTo);

        sb.append('{');
        boolean first = true;
        for (String key : keys) {
            if (topLevel && !selected(key, includedKeys, ignoredKeys)) {
                continue;
            }
            Tag value = tag.get(key);
            if (value == null) {
                continue;
            }
            if (!first) {
                sb.append(',');
            }
            first = false;
            writeString(sb, key);
            sb.append(':');
            writeValue(sb, value, key);
        }
        sb.append('}');
    }

    /** 顶层键是否参与身份：不在忽略集合里，且（没设筛选 或）命中筛选规则。 */
    private static boolean selected(String key, Set<String> includedKeys, Set<String> ignoredKeys) {
        if (matchesAny(ignoredKeys, key)) {
            return false;
        }
        if (includedKeys.isEmpty()) {
            return true;
        }
        return matchesAny(includedKeys, key);
    }

    /** 精确名或 glob 通配（{@code *}）任一命中即可。 */
    private static boolean matchesAny(Set<String> patterns, String key) {
        for (String pattern : patterns) {
            if (pattern.equals(key)) {
                return true;
            }
            if (pattern.indexOf('*') >= 0 && VariantRules.matches(pattern, key)) {
                return true;
            }
        }
        return false;
    }

    private static void writeValue(StringBuilder sb, Tag value, String path) {
        switch (value.getId()) {
            case Tag.TAG_COMPOUND -> writeCompound(sb, (CompoundTag) value, false, Set.of(), Set.of());
            case Tag.TAG_LIST -> writeList(sb, (ListTag) value, path);
            case Tag.TAG_BYTE_ARRAY -> {
                sb.append("[B;");
                byte[] bytes = ((ByteArrayTag) value).getAsByteArray();
                for (int i = 0; i < bytes.length; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(bytes[i]);
                }
                sb.append(']');
            }
            case Tag.TAG_INT_ARRAY -> {
                sb.append("[I;");
                int[] ints = ((IntArrayTag) value).getAsIntArray();
                for (int i = 0; i < ints.length; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(ints[i]);
                }
                sb.append(']');
            }
            case Tag.TAG_LONG_ARRAY -> {
                sb.append("[L;");
                long[] longs = ((LongArrayTag) value).getAsLongArray();
                for (int i = 0; i < longs.length; i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(longs[i]);
                }
                sb.append(']');
            }
            case Tag.TAG_STRING -> writeString(sb, ((StringTag) value).getAsString());
            default -> sb.append(numberText((NumericTag) value));
        }
    }

    private static void writeList(StringBuilder sb, ListTag list, String path) {
        List<String> elements = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            Tag element = list.get(i);
            StringBuilder elementSb = new StringBuilder(32);
            writeValue(elementSb, element, path);
            elements.add(elementSb.toString());
        }
        if (SET_LISTS.contains(path)) {
            elements.sort(String::compareTo);
        }
        sb.append('[');
        for (int i = 0; i < elements.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(elements.get(i));
        }
        sb.append(']');
    }

    /**
     * 数字统一：整型按 long 输出，float / double 统一按 double 输出。
     *
     * <p>这样 {@code 5b}、{@code 5s}、{@code 5}（int）在哈希文本里都是 {@code 5}。
     */
    private static String numberText(NumericTag tag) {
        return switch (tag.getId()) {
            case Tag.TAG_BYTE, Tag.TAG_SHORT, Tag.TAG_INT, Tag.TAG_LONG -> Long.toString(tag.getAsLong());
            default -> Double.toString(tag.getAsDouble());
        };
    }

    private static void writeString(StringBuilder sb, String text) {
        sb.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }
}
