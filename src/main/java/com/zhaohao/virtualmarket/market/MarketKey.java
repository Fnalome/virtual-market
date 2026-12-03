package com.zhaohao.virtualmarket.market;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/**
 * 市场身份键：<b>物品 id + 变体指纹</b>。
 *
 * 设计文档规定「只以物品 ID 作为市场身份」，但给药水 / 附魔书开了白名单。
 * 枪械 / 弹药 / 配件这类模组（TACZ 等）的 NBT 里才有真正的具体物品，所以白名单现在是
 * <b>可配置的</b>（见 {@link VariantRules} 与 {@code config/virtual_market-common.toml}）：
 *
 * <ul>
 *   <li><b>规则命中的物品</b>：{@code variant = "h1:" + SHA-256(规范化 NBT)}，
 *       “规范化”的取键范围由 {@link VariantRules} 决定（可只取 GunId / AmmoId 这几个键）；</li>
 *   <li><b>其他物品</b>：{@code variant = ""}（{@link #PLAIN}），<b>完全不读 NBT</b> —— 与改造前一致，
 *       旧存档天然兼容；</li>
 *   <li>命中规则的物品若 NBT 为空、或选中的键一个都没剩下（{@code {}}），也退化为空变体。</li>
 * </ul>
 *
 * <p><b>为什么必须有白名单</b>：若对所有物品都按 NBT 分行，箱子/背包类物品的每个内容状态
 * 都会变成一种新商品，状态空间按 (I·Q+1)^n 爆炸（见《容器状态空间爆炸》），
 * 存档、货架、初始均价池都会被打穿。所以「哪些物品读 NBT、读哪些键」必须显式配置。
 *
 * <p><b>算法冻结</b>：前缀 {@code h1} 表示当前规范化规则。规则一旦改动，旧变体全部失配，
 * 所以任何改动都必须换成 {@code h2} 并写清迁移方式。
 *
 * <p>哈希不可逆，所以每个变体必须额外保存一份「代表栈」（{@link #blueprintOf}），
 * 用于货架展示与买入发货。
 */
public record MarketKey(ResourceLocation id, String variant) implements Comparable<MarketKey> {

    /** 普通物品的变体标记：空串表示「只有物品 id」。 */
    public static final String PLAIN = "";

    /** 哈希前缀（规范化算法版本）。 */
    public static final String HASH_PREFIX = "h1:";

    public MarketKey {
        if (variant == null) {
            variant = PLAIN;
        }
    }

    /** 普通物品的键（只有物品 id）。 */
    public static MarketKey plain(ResourceLocation id) {
        return new MarketKey(id, PLAIN);
    }

    public static MarketKey of(ResourceLocation id, String variant) {
        return new MarketKey(id, variant);
    }

    /** 从一叠物品推出身份键；空栈 / 未注册物品返回 null。 */
    @Nullable
    public static MarketKey of(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) {
            return null;
        }
        return new MarketKey(id, variantOf(id, stack.getTag()));
    }

    /** 该物品 id 是否读 NBT 区分身份（由配置规则决定，见 {@link VariantRules}）。 */
    public static boolean hasVariant(ResourceLocation id) {
        return VariantRules.hasVariant(id);
    }

    /**
     * 计算变体指纹。
     *
     * @return 未命中规则 / 空标签 / 选中键后为 {@code {}} 时返回 {@link #PLAIN}
     */
    public static String variantOf(ResourceLocation id, @Nullable CompoundTag tag) {
        if (!hasVariant(id) || tag == null || tag.isEmpty()) {
            return PLAIN;
        }
        String text = NbtCanonicalizer.canonicalText(tag,
                VariantRules.ruleFor(id).keys(), VariantRules.ruleFor(id).ignored());
        if ("{}".equals(text)) {
            return PLAIN;
        }
        return HASH_PREFIX + NbtCanonicalizer.sha256Hex(text);
    }

    /**
     * 生成「代表栈」：数量 1、不带耐久、不带自定义名。
     *
     * <p>哈希丢掉了名字、耐久，以及（对枪械这类模组）弹药数 / 热度等状态，而货架展示、
     * 买入发货都需要一叠真实物品。所以变体首次卖出时把那一叠洗成这个模板存起来：
     * 身份键保留（买回来的仍是同一件商品），易变键清空。
     *
     * <p>重置键 = 全局 {@link VariantRules#resetKeys()} ∪ 该物品规则自己的重置键。
     * 模组专用状态（TACZ 的弹药数等）只挂在该物品上，不会误伤别的模组里同名的键。
     */
    public static ItemStack blueprintOf(ItemStack stack) {
        ItemStack copy = stack.copy();
        copy.setCount(1);
        CompoundTag tag = copy.getTag();
        if (tag != null) {
            Set<String> reset = new HashSet<>(VariantRules.resetKeys());
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
            if (id != null) {
                reset.addAll(VariantRules.ruleFor(id).reset());
            }
            for (String key : new ArrayList<>(tag.getAllKeys())) {
                if (shouldReset(reset, key)) {
                    tag.remove(key);
                }
            }
            if (tag.isEmpty()) {
                copy.setTag(null);
            }
        }
        return copy;
    }

    /** 这个键是否命中重置列表（精确名或 glob 通配）。 */
    private static boolean shouldReset(Set<String> reset, String key) {
        if (reset.contains(key)) {
            return true;
        }
        for (String pattern : reset) {
            if (pattern.indexOf('*') >= 0 && VariantRules.matches(pattern, key)) {
                return true;
            }
        }
        return false;
    }

    /** 是否只是普通物品（不读 NBT）。 */
    public boolean isPlain() {
        return this.variant.isEmpty();
    }

    /** 变体前缀是否是当前这一版算法。 */
    public boolean isCurrentHash() {
        return this.variant.startsWith(HASH_PREFIX) && this.variant.length() == HASH_PREFIX.length() + 64;
    }

    @Override
    public String toString() {
        return this.variant.isEmpty() ? this.id.toString() : this.id + "#" + this.variant;
    }

    @Override
    public int compareTo(MarketKey other) {
        int byId = this.id.compareTo(other.id);
        return byId != 0 ? byId : this.variant.compareTo(other.variant);
    }
}
