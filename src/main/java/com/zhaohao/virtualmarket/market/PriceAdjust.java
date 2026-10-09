package com.zhaohao.virtualmarket.market;

import net.minecraft.world.item.ItemStack;

/**
 * 价格折算。
 *
 * <p>设计文档规定：「倘若物品本身带有耐久属性，则按照剩余耐久的占比乘以该物品的成交价，
 * 作为最终成交价。」
 *
 * <p>注意这是<b>折算金额</b>，不是折算数量：B/S 仍按原始数量累积。
 */
public final class PriceAdjust {

    private PriceAdjust() {
    }

    /**
     * 耐久折算系数 = 剩余耐久 ÷ 最大耐久。
     *
     * @return 不可损坏的物品返回 1.0；其余返回 [0, 1]
     */
    public static double durabilityFactor(ItemStack stack) {
        if (stack.isEmpty() || !stack.isDamageableItem()) {
            return 1.0D;
        }
        int max = stack.getMaxDamage();
        if (max <= 0) {
            return 1.0D;
        }
        int remaining = max - stack.getDamageValue();
        return Math.max(0.0D, Math.min(1.0D, (double) remaining / (double) max));
    }
}
