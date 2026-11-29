package com.zhaohao.virtualmarket.client;

import com.zhaohao.virtualmarket.VirtualMarketMod;
import com.zhaohao.virtualmarket.market.PriceAdjust;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 物品信息卡片：在悬停提示里加一行「价值」。
 *
 * <p>文案走语言文件（{@code tooltip.virtual_market.value}），不写死在代码里。
 * 价格来自 {@link ClientMarketCache}（由服务端同步包填充）。
 */
@Mod.EventBusSubscriber(modid = VirtualMarketMod.MOD_ID, value = Dist.CLIENT)
public class MarketTooltipHandler {

    private MarketTooltipHandler() {
    }

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        ItemStack stack = event.getItemStack();
        if (stack.isEmpty()) {
            return;
        }

        // 传整叠而不是 Item：药水 / 附魔书的价按 NBT 变体分开，光看 Item 分不出来
        Double price = ClientMarketCache.priceOf(stack);
        if (price == null) {
            return;
        }

        double factor = PriceAdjust.durabilityFactor(stack);

        MutableComponent line = Component.translatable(
                "tooltip.virtual_market.value", format(price)).withStyle(ChatFormatting.GOLD);

        if (factor < 1.0D) {
            line.append(Component.translatable("tooltip.virtual_market.durability",
                            format(factor * 100), format(price * factor))
                    .withStyle(ChatFormatting.DARK_GRAY));
        }

        event.getToolTip().add(line);
    }

    /** 统一保留 4 位小数。 */
    private static String format(double value) {
        return String.format("%.4f", value);
    }

    /** 退出世界时清空价格缓存，免得把上个存档的价格带过来。 */
    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientMarketCache.clear();
    }
}
