package com.zhaohao.virtualmarket.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.zhaohao.virtualmarket.market.MarketKey;
import com.zhaohao.virtualmarket.market.MarketState;
import com.zhaohao.virtualmarket.market.PlayerMarketData;
import com.zhaohao.virtualmarket.menu.MarketMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.RegisterCommandsEvent;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 作弊/调试指令：{@code /virtualmarket}（别名 {@code /vm}）。
 *
 * <p>只开放给权限等级 ≥ 2 的玩家（即「开启作弊 / 管理员」），指令做的事全部<b>绕过正常交易流程</b>：
 *
 * <pre>
 *   /vm price                 查看主手物品对应的交易 ID、B、S 与价格
 *   /vm price set &lt;b&gt; &lt;s&gt;     直接设置主手物品的 B、S（没登记过就当场登记）
 *   /vm deposit               查看当前存款
 *   /vm deposit set &lt;a&gt;       把存款设成 a
 *   /vm deposit add &lt;a&gt;       存款 +a
 *   /vm deposit remove &lt;a&gt;    存款 -a（最低夹到 0）
 *   /vm market                查看可交易列表里有几项
 *   /vm market add            把主手物品加入可交易列表（初值取已有商品均值）
 *   /vm market remove         把主手物品从可交易列表移除
 *   /vm market clear          清空可交易列表（存款保留）
 * </pre>
 *
 * <p><b>为什么用主手物品来确定交易 ID</b>：交易身份是 {@link MarketKey}（物品 id + 药水/附魔书的
 * NBT 变体哈希），光靠 id 字符串分不出变体。拿主手那一叠现算，正好和「卖进市场」用的是同一条
 * {@link MarketKey#of(ItemStack)}，所以指令看到的就是真正会成交的那个键。
 *
 * <p>指令改完数据后会顺手刷新：界面开着就重建货架并广播，没开就把价目表推给客户端，
 * 免得工具提示里还挂着旧价格。
 */
public final class MarketCommand {

    /** 主指令名。 */
    public static final String ROOT = "virtualmarket";
    /** 别名。 */
    public static final String ALIAS = "vm";

    /** B、S 的下限：与 {@link MarketState#MIN} 一致，0 会让 √(B/S) 失去意义。 */
    private static final double MIN_STATE = MarketState.MIN;

    private MarketCommand() {
    }

    /** 由模组主类挂在 Forge 事件总线上。 */
    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        // 两棵独立的树：Brigadier 的一个节点只能有一个父节点，别名不能共用同一批 builder
        dispatcher.register(build(ROOT));
        dispatcher.register(build(ALIAS));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> build(String name) {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(name)
                // 2 = 开启作弊 / 管理员（与 /give、/xp 同级）
                .requires(source -> source.hasPermission(2));

        LiteralArgumentBuilder<CommandSourceStack> price = Commands.literal("price")
                .executes(MarketCommand::showPrice)
                .then(Commands.literal("get").executes(MarketCommand::showPrice))
                .then(Commands.literal("set")
                        .then(Commands.argument("b", DoubleArgumentType.doubleArg(MIN_STATE))
                                .then(Commands.argument("s", DoubleArgumentType.doubleArg(MIN_STATE))
                                        .executes(MarketCommand::setPrice))));

        LiteralArgumentBuilder<CommandSourceStack> deposit = Commands.literal("deposit")
                .executes(MarketCommand::showDeposit)
                .then(Commands.literal("get").executes(MarketCommand::showDeposit))
                .then(Commands.literal("set")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.0D))
                                .executes(MarketCommand::setDeposit)))
                .then(Commands.literal("add")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.0D))
                                .executes(MarketCommand::addDeposit)))
                .then(Commands.literal("remove")
                        .then(Commands.argument("amount", DoubleArgumentType.doubleArg(0.0D))
                                .executes(MarketCommand::removeDeposit)));

        // 可交易列表：增 / 删 / 清空。全部以主手物品的身份键为准
        LiteralArgumentBuilder<CommandSourceStack> market = Commands.literal("market")
                .executes(MarketCommand::showMarket)
                .then(Commands.literal("add").executes(MarketCommand::addToMarket))
                .then(Commands.literal("remove").executes(MarketCommand::removeFromMarket))
                .then(Commands.literal("clear").executes(MarketCommand::clearMarket));

        return root.then(price).then(deposit).then(market);
    }

    // ------------------------------------------------------------------
    // /vm price
    // ------------------------------------------------------------------

    private static int showPrice(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        ItemStack stack = player.getMainHandItem();
        MarketKey key = tradableKey(stack);
        if (key == null) {
            return fail(source, "command.virtual_market.not_tradable");
        }
        PlayerMarketData data = PlayerMarketData.get(player.level());
        if (data == null) {
            return fail(source, "command.virtual_market.no_data");
        }

        UUID id = player.getUUID();
        source.sendSuccess(() -> Component.translatable("command.virtual_market.price.item",
                        stack.getHoverName(), String.valueOf(stack.getCount()))
                .withStyle(ChatFormatting.GOLD), false);
        source.sendSuccess(() -> Component.translatable("command.virtual_market.price.id",
                        key.toString())
                .withStyle(ChatFormatting.YELLOW), false);
        if (key.isPlain()) {
            source.sendSuccess(() -> Component.translatable("command.virtual_market.price.variant",
                            Component.translatable("command.virtual_market.price.variant.plain"))
                    .withStyle(ChatFormatting.GRAY), false);
        } else {
            source.sendSuccess(() -> Component.translatable("command.virtual_market.price.variant",
                            key.variant())
                    .withStyle(ChatFormatting.GRAY), false);
        }

        MarketState state = data.stateOrNull(id, key);
        if (state == null) {
            // 没登记过：把「若现在登记会用的初值」也报出来，测试时能直接对照
            double[] initial = data.initialValues(id);
            source.sendSuccess(() -> Component.translatable("command.virtual_market.price.unregistered",
                            fmt(initial[0]), fmt(initial[1]))
                    .withStyle(ChatFormatting.GRAY), false);
        } else {
            source.sendSuccess(() -> Component.translatable("command.virtual_market.price.state",
                            fmt(state.bought()), fmt(state.sold()), fmt(state.price()))
                    .withStyle(ChatFormatting.AQUA), false);
        }
        return 1;
    }

    private static int setPrice(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        double bought = DoubleArgumentType.getDouble(ctx, "b");
        double sold = DoubleArgumentType.getDouble(ctx, "s");

        ItemStack stack = player.getMainHandItem();
        MarketKey key = tradableKey(stack);
        if (key == null) {
            return fail(source, "command.virtual_market.not_tradable");
        }
        PlayerMarketData data = PlayerMarketData.get(player.level());
        if (data == null) {
            return fail(source, "command.virtual_market.no_data");
        }

        UUID id = player.getUUID();
        // 主手那一叠同时充当「代表栈」：药水/附魔书的变体是哈希、不可逆，没有它就发不出货
        MarketState state = data.setValues(id, key, bought, sold, stack);
        source.sendSuccess(() -> Component.translatable("command.virtual_market.price.set",
                        key.toString(), fmt(state.bought()), fmt(state.sold()), fmt(state.price()))
                .withStyle(ChatFormatting.AQUA), false);
        refresh(player, data);
        return 1;
    }

    // ------------------------------------------------------------------
    // /vm deposit
    // ------------------------------------------------------------------

    private static int showDeposit(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        PlayerMarketData data = PlayerMarketData.get(player.level());
        if (data == null) {
            return fail(source, "command.virtual_market.no_data");
        }
        double deposit = data.deposit(player.getUUID());
        source.sendSuccess(() -> Component.translatable("command.virtual_market.deposit.now", fmt(deposit))
                .withStyle(ChatFormatting.AQUA), false);
        return 1;
    }

    private static int setDeposit(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return changeDeposit(ctx, DoubleArgumentType.getDouble(ctx, "amount"), Change.SET);
    }

    private static int addDeposit(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return changeDeposit(ctx, DoubleArgumentType.getDouble(ctx, "amount"), Change.ADD);
    }

    private static int removeDeposit(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        return changeDeposit(ctx, DoubleArgumentType.getDouble(ctx, "amount"), Change.REMOVE);
    }

    /** 存款的三种改法。 */
    private enum Change {
        SET, ADD, REMOVE
    }

    private static int changeDeposit(CommandContext<CommandSourceStack> ctx, double amount, Change change)
            throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        PlayerMarketData data = PlayerMarketData.get(player.level());
        if (data == null) {
            return fail(source, "command.virtual_market.no_data");
        }

        UUID id = player.getUUID();
        double before = data.deposit(id);
        switch (change) {
            case SET -> data.setDeposit(id, amount);
            case ADD -> data.addDeposit(id, amount);
            case REMOVE -> data.addDeposit(id, -amount); // setDeposit 内部会把负余额夹到 0
        }
        double after = data.deposit(id);
        source.sendSuccess(() -> Component.translatable("command.virtual_market.deposit.change",
                        fmt(before), fmt(after))
                .withStyle(ChatFormatting.AQUA), false);
        refresh(player, data);
        return 1;
    }

    // ------------------------------------------------------------------
    // /vm market
    // ------------------------------------------------------------------

    /** 可交易列表的条目数。 */
    private static int showMarket(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        PlayerMarketData data = PlayerMarketData.get(player.level());
        if (data == null) {
            return fail(source, "command.virtual_market.no_data");
        }
        int count = data.knownKeys(player.getUUID()).size();
        source.sendSuccess(() -> Component.translatable("command.virtual_market.market.count",
                        String.valueOf(count))
                .withStyle(ChatFormatting.AQUA), false);
        return 1;
    }

    /** 把主手物品登记进可交易列表；已存在则不动。 */
    private static int addToMarket(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        ItemStack stack = player.getMainHandItem();
        MarketKey key = tradableKey(stack);
        if (key == null) {
            return fail(source, "command.virtual_market.not_tradable");
        }
        PlayerMarketData data = PlayerMarketData.get(player.level());
        if (data == null) {
            return fail(source, "command.virtual_market.no_data");
        }

        UUID id = player.getUUID();
        if (data.knows(id, key)) {
            source.sendSuccess(() -> Component.translatable("command.virtual_market.market.exists",
                            key.toString())
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }

        // 和「第一次卖出」同一条路径：初值取已有商品均值，变体商品顺手存代表栈
        MarketState state = data.stateOf(id, key, stack);
        source.sendSuccess(() -> Component.translatable("command.virtual_market.market.added",
                        key.toString(), fmt(state.bought()), fmt(state.sold()), fmt(state.price()))
                .withStyle(ChatFormatting.AQUA), false);
        refresh(player, data);
        return 1;
    }

    /** 把主手物品从可交易列表移除。 */
    private static int removeFromMarket(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        ItemStack stack = player.getMainHandItem();
        MarketKey key = tradableKey(stack);
        if (key == null) {
            return fail(source, "command.virtual_market.not_tradable");
        }
        PlayerMarketData data = PlayerMarketData.get(player.level());
        if (data == null) {
            return fail(source, "command.virtual_market.no_data");
        }

        if (!data.removeKey(player.getUUID(), key)) {
            source.sendSuccess(() -> Component.translatable("command.virtual_market.market.not_found",
                            key.toString())
                    .withStyle(ChatFormatting.GRAY), false);
            return 1;
        }
        source.sendSuccess(() -> Component.translatable("command.virtual_market.market.removed",
                        key.toString())
                .withStyle(ChatFormatting.AQUA), false);
        refresh(player, data);
        return 1;
    }

    /** 清空可交易列表（存款保留）。 */
    private static int clearMarket(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        ServerPlayer player = source.getPlayerOrException();
        PlayerMarketData data = PlayerMarketData.get(player.level());
        if (data == null) {
            return fail(source, "command.virtual_market.no_data");
        }

        int removed = data.clearKeys(player.getUUID());
        source.sendSuccess(() -> Component.translatable("command.virtual_market.market.cleared",
                        String.valueOf(removed))
                .withStyle(ChatFormatting.AQUA), false);
        refresh(player, data);
        return 1;
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    /** 主手物品的身份键；空气 / 未注册物品返回 null。 */
    @Nullable
    private static MarketKey tradableKey(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        MarketKey key = MarketKey.of(stack);
        if (key == null || !MarketMenu.isTradable(key.id())) {
            return null;
        }
        return key;
    }

    /** 数据变了之后刷新客户端：界面开着就重建货架并广播，没开就只推价目表（工具提示用）。 */
    private static void refresh(ServerPlayer player, PlayerMarketData data) {
        if (player.containerMenu instanceof MarketMenu menu) {
            menu.refreshAfterExternalChange();
        } else {
            MarketMenu.pushPrices(player, data);
        }
    }

    private static int fail(CommandSourceStack source, String key) {
        source.sendFailure(Component.translatable(key).withStyle(ChatFormatting.RED));
        return 0;
    }

    /** 统一保留 4 位小数（与界面里的数字格式一致）。 */
    private static String fmt(double value) {
        return String.format("%.4f", value);
    }
}
