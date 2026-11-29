package com.zhaohao.virtualmarket;

import com.zhaohao.virtualmarket.market.MarketKey;
import com.zhaohao.virtualmarket.market.MarketState;
import com.zhaohao.virtualmarket.market.PhoneInUse;
import com.zhaohao.virtualmarket.market.PlayerMarketData;
import com.zhaohao.virtualmarket.menu.MarketMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 手机（大哥大造型）。拿在手上右键打开交易界面。
 *
 * <ul>
 *   <li><b>右键</b> —— 打开交易界面</li>
 *   <li><b>潜行右键</b> —— 把<b>你自己的</b>市场行情打印到聊天框（调试用，也方便验收存档数据）</li>
 * </ul>
 *
 * <p>因为设计文档规定「所有数据仅局限于单个玩家」，这里打印的只是你自己的市场。
 * 文案一律走语言文件。
 */
public class PhoneItem extends Item {

    /** 调试输出时一次最多列多少条。 */
    private static final int MAX_LISTED = 10;

    public PhoneItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);

        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                this.printMarket(player, level);
            } else if (player instanceof ServerPlayer serverPlayer) {
                // 「手上这一叠」会被打上"正在使用"标记，只有它不可交易；
                // 背包里其它同样的手机不受影响（判定看 NBT 令牌，不看对象身份）。
                //
                // 每次打开都开一个新会话（拿到一个非 0 令牌）：令牌写进手机的 NBT，
                // 关闭时擦掉。即便某次没擦干净，旧令牌也永远不会等于未来会话的令牌，
                // 所以不会出现"手机被永久锁住、再也卖不掉"的情况。
                int session = PhoneInUse.newSession();
                ItemStack inUse = stack;
                serverPlayer.openMenu(new SimpleMenuProvider(
                        (windowId, inventory, p) -> new MarketMenu(windowId, inventory, p, inUse, session),
                        Component.translatable(MarketMenu.TITLE_KEY)));
                // 标记是在菜单构造器里写进 NBT 的，这里同步一次给客户端
                serverPlayer.containerMenu.broadcastChanges();
            }
        }

        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    /** 把该玩家自己的市场行情与存款打印到聊天框。 */
    private void printMarket(Player player, Level level) {
        PlayerMarketData data = PlayerMarketData.get(level);
        if (data == null) {
            player.displayClientMessage(Component.translatable("debug.virtual_market.no_data")
                    .withStyle(ChatFormatting.RED), false);
            return;
        }

        UUID id = player.getUUID();
        player.displayClientMessage(Component.translatable("debug.virtual_market.header")
                .withStyle(ChatFormatting.GOLD), false);
        player.displayClientMessage(Component.translatable("debug.virtual_market.my_deposit",
                        String.format("%.4f", data.deposit(id)))
                .withStyle(ChatFormatting.YELLOW), false);

        Set<MarketKey> known = data.knownKeys(id);
        if (known.isEmpty()) {
            player.displayClientMessage(Component.translatable("debug.virtual_market.empty")
                    .withStyle(ChatFormatting.GRAY), false);
            return;
        }

        List<MarketKey> keys = new ArrayList<>(known);
        keys.sort(Comparator.naturalOrder());

        for (int i = 0; i < keys.size() && i < MAX_LISTED; i++) {
            MarketKey key = keys.get(i);
            MarketState state = data.stateOrNull(id, key);
            if (state == null) {
                continue;
            }
            // 这一行是技术性调试输出（身份键 + B/S 原始数值），不含需要翻译的语句；
            // 白名单商品会打印成 id#h1:<64 位 hex>，方便对账时区分不同变体
            player.displayClientMessage(
                    Component.literal(String.format("%s  →  %.4f", key, state.price()))
                            .withStyle(ChatFormatting.AQUA)
                            .append(Component.literal(String.format(
                                            "   (B=%.2f, S=%.2f)", state.bought(), state.sold()))
                                    .withStyle(ChatFormatting.DARK_GRAY)),
                    false);
        }

        if (keys.size() > MAX_LISTED) {
            player.displayClientMessage(Component.translatable("debug.virtual_market.more",
                            String.valueOf(keys.size() - MAX_LISTED))
                    .withStyle(ChatFormatting.DARK_GRAY), false);
        }
    }
}
