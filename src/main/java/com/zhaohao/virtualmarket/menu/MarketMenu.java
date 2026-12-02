package com.zhaohao.virtualmarket.menu;

import com.zhaohao.virtualmarket.VirtualMarketMod;
import com.zhaohao.virtualmarket.market.MarketKey;
import com.zhaohao.virtualmarket.market.MarketState;
import com.zhaohao.virtualmarket.market.PhoneInUse;
import com.zhaohao.virtualmarket.market.PlayerMarketData;
import com.zhaohao.virtualmarket.market.PriceAdjust;
import com.zhaohao.virtualmarket.network.MarketSyncPacket;
import com.zhaohao.virtualmarket.network.VirtualMarketNetwork;
import com.mojang.logging.LogUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 手机的交易界面。
 *
 * <p>按设计文档，界面<b>复用原版容器菜单/屏幕架构</b>（{@link AbstractContainerMenu} 配
 * {@code MarketScreen}），并<b>覆写其交互事件</b>（见下面的 {@link #clicked}）来实现自定义交互：
 * 货架上每一格是一种可交易物品，<b>取出 = 买入</b>、<b>放入 = 卖出</b>。
 *
 * <p>为什么点击要完全接管：货架是「无限货源」，格子永远显示 1 个。若交给原版物品搬运逻辑，
 * 会出现客户端预测与服务端状态不一致的麻烦。接管之后只有两条简单规则：
 *
 * <ul>
 *   <li><b>鼠标空着</b>点货架 → 买入 1 个（Shift 点击买入一组，数量按该物品的堆叠上限）</li>
 *   <li><b>鼠标拿着物品</b>点货架 → 把手上那叠全部卖出</li>
 * </ul>
 *
 * <p><b>本界面的一切都只属于当前玩家</b>：价格、存款、可交易清单全部读自该玩家自己的
 * {@link PlayerMarketData}，与别人互不影响（设计文档：「所有数据仅局限于单个玩家」）。
 *
 * <p>成交价一律用<b>交易之后</b>的 B/S 计算，见 {@link MarketState}。
 */
public class MarketMenu extends AbstractContainerMenu {

    /** 货架格子在 slots 列表里的范围：[0, MARKET_SLOTS)。 */
    public static final int MARKET_SLOTS = MarketContainer.SIZE;

    /** 界面标题的翻译键。 */
    public static final String TITLE_KEY = "gui.virtual_market.market";

    /** 运行期日志：用户报「没效果」时，日志是唯一能证明走了哪条分支的证据。 */
    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * <b>正在使用的那一叠</b>手机（打开当前界面的那一叠）—— 它不可交易。
     *
     * <p>锁的是<b>具体这一叠</b>，不是「手机」这个物品类型：手里拿着的那个不能卖进
     * 自己打开的市场，背包里其它同样的是可以正常卖的。
     *
     * <p><b>判定靠 NBT 上的会话令牌，不靠对象身份。</b>早期版本写的是
     * {@code stack == this.inUseStack}，那依赖"原版全程传递同一个对象引用"这个
     * 没说出口的假设 —— {@code doClick} 里的 {@code setItem(copy)}、QUICK_CRAFT 拖拽、
     * 槽位同步回包都可能换成副本，锁就会漏。详见 {@link PhoneInUse}。
     */
    private final ItemStack inUseStack;

    /**
     * 本次会话的令牌。
     *
     * <p>打开界面时生成、写进 {@link #inUseStack} 的 NBT；判定时只认它。
     * 客户端恒为 0（交易结算全在服务端）。
     */
    private final int session;

    /** 这一叠是不是「正在使用的那一个」—— 看它 NBT 里的令牌是不是本次会话的。 */
    private boolean isInUse(ItemStack stack) {
        return PhoneInUse.isBusy(stack, this.session);
    }

    /**
     * 该物品能不能进市场。
     *
     * <p><b>空气必须排除</b>：{@code Items.AIR} 在物品注册表里是有正式 id 的
     * （{@code minecraft:air}）。任何一条路径只要拿空栈去查 id，它就会被当成一种
     * 正常商品登记下来 —— 之后货架上就多出一个「能买、但买了什么都没有」的条目。
     * 未知物品（被删掉的模组留下的 id）同理。
     */
    public static boolean isTradable(@Nullable ResourceLocation id) {
        if (id == null) {
            return false;
        }
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item != null && item != Items.AIR;
    }

    private final MarketContainer market = new MarketContainer();
    private final Player player;
    private final boolean serverSide;
    private final DepositData depositData;

    /** 服务端专有，客户端为 null。 */
    @Nullable
    private final PlayerMarketData data;

    /** 搜索过滤结果；null 表示不过滤（显示全部卖过的商品）。 */
    @Nullable
    private List<MarketKey> searchFilter;

    /** 原版拖拽（QUICK_CRAFT）本次是否已经结算过，防止一次拖动重复卖出。 */
    private boolean dragHandled;

    /**
     * 最近一次给玩家发「余额不足」提示所在的游戏刻。
     *
     * <p>原版拖拽与 MouseTweaks 都是「划进一格点一次」，穷的时候一次拖动会连着触发一串
     * 买不起，所以同一段连击（相邻游戏刻）里只提示一次，避免刷屏。
     */
    private long lastNoFundsTick = Long.MIN_VALUE;

    /**
     * 同一批交易容忍的刻数：0 = 只认同一刻；1 = 同刻及其后一刻（吞掉网络包被拆到相邻刻的那一拍）。
     * 放宽的代价是"同一物品在 1 刻内的两次独立操作"会被吃掉，而人类做不到 50 毫秒内点两次，
     * 所以 1 是安全的。再放宽就会开始误伤真实操作。
     */
    private static final long TRADE_BATCH_TICKS = 1L;

    /**
     * 本批已经交易过的物品（**只记物品，不记方向**：规则是"本批同一物品只放行第一笔，不分方向"）。
     *
     * <p>用户拍板的不变量：<b>卖出的前提是光标里拿着物品、买入的前提是光标是空的</b>，
     * 所以"卖掉又买回 / 买进又卖出"这种在同一刻发生的方向翻转，一定是伪造或过时的点击。
     * 来源就是 MouseTweaks 的"合并再取回"（Main.onMouseDrag L280 + L283）：它在同一格连发两次
     * PICKUP，而客户端的 carried 滞后一个网络往返，第二下在服务端看来方向就反了。
     *
     * <p>清空是<b>懒惰</b>的：没有 tick 事件、也不需要定时器 —— 只在下一笔交易进来时比较刻号，
     * 对不上就清空，然后才查表（顺序不可颠倒，否则跨批那一下会被上一批的残留误伤）。
     */
    private final Set<MarketKey> tradedBatch = new HashSet<>();
    private long tradedBatchTick = -1L;

    /** 当前货架是第几页（从 0 起）。服务端权威，客户端靠数据槽同步。 */
    private int page;

    /** 一共几页（至少 1）。服务端算，客户端靠数据槽同步。 */
    private int pageCount = 1;

    /**
     * 服务端构造（打开界面时用）。
     *
     * @param inUse   打开界面时手上那一叠手机；它会被打上「正在使用」标记，不可交易。
     *                传 {@link ItemStack#EMPTY} 表示没有需要锁的东西。
     * @param session 本次会话令牌（由 {@link PhoneInUse#newSession()} 生成）。
     *                客户端传 0。
     */
    public MarketMenu(int windowId, Inventory inventory, Player player, ItemStack inUse, int session) {
        super(com.zhaohao.virtualmarket.VirtualMarketMod.MARKET_MENU.get(), windowId);
        this.player = player;
        this.serverSide = !player.level().isClientSide;
        this.inUseStack = inUse == null ? ItemStack.EMPTY : inUse;
        this.session = session;

        if (this.serverSide) {
            this.data = PlayerMarketData.get(player.level());
            this.depositData = new DepositData(this.data, player.getUUID());
        } else {
            this.data = null;
            this.depositData = new DepositData();
        }

        this.addSlots(inventory);
        this.addDataSlots(this.depositData);

        // 把「第几页 / 共几页」同步给客户端。两个都是小整数，直接用数据槽即可。
        this.addDataSlot(new DataSlot() {
            @Override
            public int get() {
                return MarketMenu.this.page;
            }

            @Override
            public void set(int value) {
                MarketMenu.this.page = value;
            }
        });
        this.addDataSlot(new DataSlot() {
            @Override
            public int get() {
                return MarketMenu.this.pageCount;
            }

            @Override
            public void set(int value) {
                MarketMenu.this.pageCount = value;
            }
        });

        if (this.serverSide) {
            this.refreshCatalog();
            this.syncPrices();
            // 打上「正在使用」标记：写进手机自己的 NBT（见 PhoneInUse 的类注释）。
            // 放在构造器里 = 「界面建立」与「标记生效」严格同步，不会出现"标记了但界面没开成"。
            PhoneInUse.mark(this.inUseStack, this.session);
        }
    }

    /**
     * 客户端构造（由 IForgeMenuType 的工厂调用，此时 player 是 LocalPlayer）。
     *
     * <p>客户端不需要「正在使用的那一个」—— 交易结算全在服务端做，
     * 客户端的 {@code data} 为 null，{@link #handleMarketClick} 直接返回。
     * 令牌传 0（0 = 不占用）。
     */
    public MarketMenu(int windowId, Inventory inventory) {
        this(windowId, inventory, inventory.player, ItemStack.EMPTY, 0);
    }

    /**
     * 界面关闭时擦掉「正在使用」标记。
     *
     * <p>这是"正常关闭"这一条路径上的打扫；<b>正确性并不依赖它</b> ——
     * 令牌设计保证了即使这里的代码没跑到（服务器被强杀、物品被丢出背包等），
     * 残留的旧令牌也不会匹配任何未来的会话，手机不会因此被永久锁死。
     * 详见 {@link PhoneInUse}。
     */
    @Override
    public void removed(Player player) {
        super.removed(player);
        if (!this.serverSide) {
            return;
        }
        PhoneInUse.clear(this.inUseStack, this.session);
        // 把 NBT 的变化同步给客户端，免得两边看到的状态不一致
        if (player instanceof ServerPlayer serverPlayer) {
            serverPlayer.inventoryMenu.broadcastChanges();
        }
    }

    // ------------------------------------------------------------------
    // 布局
    // ------------------------------------------------------------------

    private void addSlots(Inventory inventory) {
        // 货架：6 行 × 9 列
        for (int row = 0; row < MarketContainer.ROWS; row++) {
            for (int col = 0; col < 9; col++) {
                int index = row * 9 + col;
                this.addSlot(new MarketSlot(this.market, index, 8 + col * 18, 18 + row * 18));
            }
        }

        // 玩家背包：3 行
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(inventory, col + row * 9 + 9, 8 + col * 18, 140 + row * 18));
            }
        }

        // 快捷栏
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(inventory, col, 8 + col * 18, 198));
        }
    }

    // ------------------------------------------------------------------
    // 覆写原版交互事件
    // ------------------------------------------------------------------

    @Override
    public void clicked(int slotId, int button, ClickType type, Player clicker) {
        // ===================== 探针（4.2.7）：记录每一次点击 =====================
        // 只读、只打日志，绝不改变行为。目的：查清「双击背包格为什么会成批卖出」——
        // 到底进来的是 PICKUP_ALL 还是 QUICK_MOVE、几次、哪一侧在执行。
        ItemStack probeCarried = getCarried();
        LOGGER.info("[virtual_market] CLICK side={} slot={} button={} type={} carried={} shift={} player={} tick={}",
                clicker.level().isClientSide ? "CLIENT" : "SERVER",
                slotId, button, type,
                probeCarried.isEmpty()
                        ? "EMPTY"
                        : (ForgeRegistries.ITEMS.getKey(probeCarried.getItem()) + " x" + probeCarried.getCount()),
                clicker.isShiftKeyDown(),
                clicker.getName().getString(),
                clicker.level().getGameTime());

        // 探针（4.2.8）：把调用栈打出来 —— 谁在调 clicked()（原版还是某个模组）一眼可辨。
        if (clicker.level().isClientSide) {
            StackTraceElement[] trace = new Throwable().getStackTrace();
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < Math.min(trace.length, 12); i++) {
                sb.append(" <- ").append(trace[i].getClassName())
                        .append('#').append(trace[i].getMethodName());
            }
            LOGGER.info("[virtual_market] CLICK-CALLER{}", sb);
        }

        // 原版拖拽（不装 MouseTweaks 时按住左键划过）用的是 QUICK_CRAFT，
        // 它的 START / END 阶段 slotId 是 -999，所以这个重置要放在分支之前。
        if (type == ClickType.QUICK_CRAFT && getQuickcraftHeader(button) == QUICKCRAFT_HEADER_START) {
            this.dragHandled = false;
        }

        // 货架格子：自己处理，绝不交给原版
        if (slotId >= 0 && slotId < MARKET_SLOTS) {
            // 只在服务端结算；客户端等同步结果，避免两遍扣款
            if (!clicker.level().isClientSide) {
                this.handleMarketClick(slotId, button, type, clicker);
            }
            return;
        }

        super.clicked(slotId, button, type, clicker);
    }

    private void handleMarketClick(int slot, int button, ClickType type, Player clicker) {
        if (this.data == null) {
            return;
        }
        UUID id = clicker.getUUID();

        switch (type) {
            // 完全按原版语义走：PICKUP = 拿起 / 放入；QUICK_MOVE = 把整叠搬到另一边。
            // 光标空 → 从货架「拿起」= 买入（QUICK_MOVE 买整叠）；光标拿着物品 → 放进货架 = 卖出。
            case PICKUP, QUICK_MOVE -> this.pickupOrQuickMove(slot, type, clicker, id);
            case QUICK_CRAFT -> {
                // 原版拖拽划过：把手上的整叠卖进这一格，每次拖拽只结算一次
                ItemStack carried = getCarried();
                if (!carried.isEmpty() && !this.dragHandled) {
                    // 卖的是光标上那一叠，位置就明说是 CURSOR
                    this.sell(carried, TradeOrigin.CURSOR, clicker, id);
                    this.dragHandled = true;
                }
            }
            default -> {
                // SWAP / THROW / CLONE / PICKUP_ALL 暂不处理，避免误卖、误丢、误复制
                return;
            }
        }

        this.broadcastChanges();
        // 价格变了，同步给客户端刷新 tooltip
        this.syncPrices();
    }

    /**
     * 货架格上的 PICKUP / QUICK_MOVE —— <b>完全按原版语义走</b>：
     * <ul>
     *   <li>光标<b>空</b> → 从格子里「拿起」= <b>买入</b>；{@code QUICK_MOVE}（Shift）买该物品的整叠。</li>
     *   <li>光标<b>拿着物品</b> → 放进格子 = <b>卖出</b>（放到空货架格也算，等于把新物品登记进市场）。</li>
     * </ul>
     *
     * <p>所以 MouseTweaks 的「Shift + 左键拖动」划过货架 = 对每格各做一次该操作 = 沿路各买一整叠，
     * 这是它把玩家动作如实翻译成原版点击的正常结果（用户明确要求保留这套快速转移语义）。
     *
     * <p>唯一要挡的是"同一批里同一物品方向翻转"（见 {@link #tradeGate}）——那不是语义问题，
     * 而是同一刻的多次点击之间，服务端光标已经被前一下改掉了。
     */
    private void pickupOrQuickMove(int slot, ClickType type, Player clicker, UUID id) {
        ItemStack carried = getCarried();
        boolean buying = carried.isEmpty();

        // 交易主体：买入看货架那一格绑定的身份键，卖出看光标上拿着的那一叠
        MarketKey key = buying ? this.market.boundKey(slot) : MarketKey.of(carried);
        if (key == null) {
            // 买入：空格子；卖出：未知物品 —— 都不反应
            return;
        }
        if (!this.tradeGate(key, buying, clicker)) {
            return;
        }

        if (buying) {
            // 「Shift 点击 = 买一整叠」这条策略由这里决定，然后换算成数量交给 buy。
            // 数量取该商品<b>自己的</b>堆叠上限（药水/附魔书是 1、雪球/鸡蛋是 16、大多数是 64），不是写死 64。
            Item item = ForgeRegistries.ITEMS.getValue(key.id());
            int amount = (type == ClickType.QUICK_MOVE && item != null)
                    ? new ItemStack(item).getMaxStackSize()
                    : 1;
            this.buy(key, amount, clicker, id);
        } else {
            // 卖的是光标上那一叠，位置就明说是 CURSOR
            this.sell(carried, TradeOrigin.CURSOR, clicker, id);
        }
    }

    /**
     * 同一批交易里，同一个物品只放行第一笔（不区分方向），并记下它的方向。
     *
     * @return 放行则 true 并登记；本批已经交易过这个物品则 false（丢掉这一下）
     */
    private boolean tradeGate(MarketKey key, boolean buying, Player clicker) {
        long now = clicker.level().getGameTime();
        if (now - this.tradedBatchTick > TRADE_BATCH_TICKS) {
            this.tradedBatch.clear();
            this.tradedBatchTick = now;
        }
        // Set.add 返回 false = 本批已经成交过这个商品 → 丢掉这一下。
        // 正常玩家不可能在 1~2 刻内对同一商品做两次独立操作，能走到这里的基本都是
        // MouseTweaks 那类"同一格连点两下"的伪造/过时点击。留日志便于事后对账。
        if (!this.tradedBatch.add(key)) {
            LOGGER.info("[virtual_market] trade DROPPED (same item already traded in this batch): item={} dropped={} player={}",
                    key, buying ? "BUY" : "SELL", clicker.getName().getString());
            return false;
        }
        return true;
    }

    /**
     * 买入。<b>只认参数，不看外部</b>：买什么由 {@code itemId} 给定，买多少由 {@code amount} 给定。
     *
     * <p>它不读货架、也不看光标 —— 「Shift 点击 = 买一整叠」这类<b>策略</b>是调用方的事，
     * 换算成具体数量后传进来（见 {@link #pickupOrQuickMove}）。
     *
     * @param amount 数量。普通点击 1；Shift 点击 = 该物品自己的堆叠上限
     *               （工具是 1、雪球/鸡蛋是 16、大多数是 64），不是写死 64
     */
    private void buy(MarketKey key, int amount, Player clicker, UUID id) {
        if (key == null || !isTradable(key.id())) {
            // 空气 / 未知物品：不进市场，静默拒绝（防御性兜底）
            return;
        }

        MarketState state = this.data.stateOrNull(id, key);
        if (state == null) {
            // 货架上的东西必然卖过；防御性兜底，静默返回
            return;
        }

        if (amount <= 0) {
            return;
        }

        // 白名单商品必须发「代表栈」：变体是哈希、不可逆，光凭 item id 造不出正确的药水/附魔书
        ItemStack payout = this.data.displayStack(id, key);
        if (payout.isEmpty()) {
            return;
        }
        payout.setCount(amount);

        // ⚠ 背包检查必须在<b>扣款之前</b>做，而且不能靠 Inventory.add 的返回值判断。
        //
        // 为什么不能"放不下就扔地上"（这条路试过了，创造模式下必然失败）：
        //   ① Inventory.add(int, ItemStack) 在创造模式下遇到塞不下时，会把剩下的部分
        //      setCount(0) 抹掉、然后返回 true（字节码实测）；
        //   ② 就算我们自己调 drop() 把物品丢在脚下，原版 ItemEntity.playerTouch 也会
        //      立刻把它"拾取"掉 —— 它内部调 Inventory.add，创造模式下同样返回 true，
        //      于是掉落物被判定成"已拾取"并 discard() 删除（字节码实测）。
        //   也就是说：**创造模式踩到地上的掉落物会被原版吃掉**，这是原版规则，
        //   模组侧改不掉。想让两种模式行为完全一致，只能选"放不下就不成交"。
        //
        // 于是这里的规则：背包放不下 → 整笔交易不成立。不扣钱、不动 B/S、不发货。
        // （注意执行顺序：**先判余额、后判背包**，理由见下面余额那一段的注释。）

        // 成交价用交易「之后」的价格（设计文档证明的必要条件）
        double unit = state.previewBuyPrice(amount);
        double total = unit * amount;

        // ⚠ **顺序很关键：余额检查必须排在「背包放不下」之前。**
        // 背包放不下的拒绝是静默的（玩家能自证：存款没变、价格没变、背包没多东西），
        // 但两个条件同时成立时，先判背包就会把「买不起」这条真正需要明说的信息吞掉 ——
        // 4.1.0 第一版就是这个顺序，用户报「钱不够却什么都不显示」。
        //
        // 这里刻意用**纯查询**（判据与 PlayerMarketData.spend 完全一致，含同一个 epsilon）：
        // 查不买得起不能有副作用，真正的扣款仍由下面的 spend() 做。
        double balance = this.deposit();
        if (total - balance > 1.0E-9D) {
            LOGGER.info("[virtual_market] buy REFUSED (insufficient funds): item={} x{} cost={} balance={} player={}",
                    key, amount, fmt(total), fmt(balance), clicker.getName().getString());

            // 【设计准则「能自证的不要提示」在这里的例外，理由由用户拍板】
            // 别的情形（空格子、背包放不下）玩家看一眼就知道没生效；
            // 但成交价用的是交易**之后**的价格（见上面的 previewBuyPrice），
            // 玩家没法拿界面上看到的价格去算「我到底买不买得起」，差多少也算不出来 ——
            // 属于「事件确实没发生、可玩家自己推不出来」，所以必须明说。
            // 这里用 warn 而不是 info：失败反馈要走聊天栏留痕，动作栏一闪就没了。
            // （容器界面开着时聊天栏照样绘制：GameRenderer.render 里 `!hideGui | screen != null`
            //   就调 Gui.render，而 Gui.render 内部调 ChatComponent.render —— 字节码确认过。）
            //
            // ⚠ 哨兵值**绝不能用 Long.MIN_VALUE**：`now - Long.MIN_VALUE` 会溢出成负数，
            // 条件恒为 false，而赋值又在 if 里面 → 提示永远发不出去（4.1.0 第一版就是这个 bug，
            // 现象是「代码明明在分支里，游戏里却毫无反应」）。
            long now = clicker.level().getGameTime();
            if (this.lastNoFundsTick == Long.MIN_VALUE || now - this.lastNoFundsTick > 1L) {
                this.lastNoFundsTick = now;
                this.warn(clicker, Component.translatable("message.virtual_market.no_funds",
                        fmt(total), fmt(balance), fmt(total - balance)).withStyle(ChatFormatting.RED));
            }
            return;
        }

        if (!hasRoomFor(clicker, payout)) {
            // 日志是给"事后对账"用的：用户报「没效果」时，先翻游戏日志看这段有没有打印，
            // 就能区分"代码没跑"和"跑了但判断错了"（这只 bug 就是靠日志才定位到容量算错）。
            LOGGER.info("[virtual_market] buy REFUSED (inventory full): item={} x{} player={}",
                    key, amount, clicker.getName().getString());
            // 【设计准则·能自证的不要提示】成交被拒时存款没变、价格没变、背包没多东西，
            // 玩家一眼就能推出"没生效"，所以对玩家零提示；日志留作事后对账。
            return;
        }

        if (!this.data.spend(id, total)) {
            // 理论上到不了这里：上面已经用同一判据（同一个 epsilon）拦过买不起的情况。
            // 真走到了说明两处判据漂移了，留日志便于事后对账，不重复给玩家提示。
            LOGGER.warn("[virtual_market] buy REFUSED (spend failed after the funds check passed): item={} x{} cost={} balance={} player={}",
                    key, amount, fmt(total), fmt(this.deposit()), clicker.getName().getString());
            return;
        }

        this.data.buy(id, key, amount);

        int dropped = this.give(clicker, payout);

        this.info(clicker, Component.translatable("message.virtual_market.buy",
                String.valueOf(amount), fmt(unit), fmt(total)).withStyle(ChatFormatting.AQUA));

        if (dropped > 0) {
            // 不可达分支：hasRoomFor 已经在扣款之前拦住"放不下"，所以正常永远到不了这里。
            // 只留日志，不给玩家提示 —— 不可达的提示就是死文案。
            LOGGER.warn("[virtual_market] buy DROPPED {} x{} on the ground (hasRoomFor said yes but add failed)",
                    dropped, key);
        } else {
            LOGGER.info("[virtual_market] buy OK: item={} x{} player={}",
                    key, amount, clicker.getName().getString());
        }
    }

    /**
     * 交易标的<b>住在哪里</b> —— 由调用方<b>显式指定</b>，{@link #sell} 内部不再去猜。
     *
     * <p><b>为什么必须显式</b>：{@link ItemStack} 只是一个「物品 + 数量」的值对象，
     * 光看它<b>根本分不出</b>这一叠是在光标上还是在某个格子里；而这两者的收尾动作完全不同
     * （光标要 {@code setCarried}，格子要 {@code slot.set}）。早期版本靠"传进来的大概都是光标"
     * 这个没说出口的假设，卖格子里的物品时也顺手去清光标 —— 于是「Shift 点背包格」会把
     * 光标上那叠无关的物品凭空清掉。现在位置由参数给出，越界不可能发生。
     */
    private record TradeOrigin(@Nullable Slot slot) {

        /** 光标（{@code AbstractContainerMenu.carried}）上那一叠。 */
        static final TradeOrigin CURSOR = new TradeOrigin(null);

        /** 某一个格子里的那一叠。 */
        static TradeOrigin of(Slot slot) {
            return new TradeOrigin(Objects.requireNonNull(slot, "TradeOrigin.of(null)：格子位置不能为空，光标请用 CURSOR"));
        }

        boolean onCursor() {
            return this.slot == null;
        }
    }

    /**
     * 卖出一叠。<b>只认参数，不认外部</b>：卖哪一叠、它在哪儿，全部由参数给定。
     *
     * <p>它<b>绝不读 {@code getCarried()}</b>；收尾时也只动参数指定的那个位置：
     * <ul>
     *   <li>{@link TradeOrigin#CURSOR} —— 这一叠在光标上，成交后 {@code setCarried(EMPTY)}；</li>
     *   <li>{@link TradeOrigin#of} —— 这一叠在某个格子里，成交后写回<b>那一格</b>（{@code slot.set}）。</li>
     * </ul>
     *
     * @return <b>是否真的成交了</b>。调用 {@link #quickMoveStack} 时这个返回值是必须看的：
     *         原版 {@code doClick} 的 QUICK_MOVE 分支是
     *         {@code while (!回值.isEmpty() && isSameItem(slot.getItem(), 回值)) { 再调一次 } }，
     *         一旦「没成交却返回了非空」，那个 while 就永远出不来 —— 游戏直接卡死。
     */
    private boolean sell(ItemStack stack, TradeOrigin origin, Player clicker, UUID id) {
        MarketKey key = MarketKey.of(stack);
        if (key == null || !isTradable(key.id())) {
            // 空气 / 未知物品：不进市场，静默拒绝
            return false;
        }

        if (isInUse(stack)) {
            // 你正拿着它开着这个界面。静默拒绝 —— 卖不出去本身就说明了，不必再弹提示。
            return false;
        }

        int amount = stack.getCount();
        if (amount <= 0) {
            return false;
        }
        // 首次卖出会自动登记进该玩家的市场
        MarketState state = this.data.stateOf(id, key, stack);

        // 成交价按交易「之后」的价格算
        double unit = state.previewSellPrice(amount);
        // 带耐久的物品：按剩余耐久占比折算（设计文档规定）
        double factor = PriceAdjust.durabilityFactor(stack);
        double total = unit * amount * factor;

        this.data.sell(id, key, amount, stack);
        this.data.addDeposit(id, total);

        // 探针（4.2.7）：每一笔成交都留痕 —— 一笔一笔还是一整批，看这里最直接。
        LOGGER.info("[virtual_market] SELL origin={} item={} x{} unit={} total={} depositNow={} player={} tick={}",
                origin.onCursor() ? "CURSOR" : "SLOT",
                key, amount, fmt(unit), fmt(total), fmt(this.deposit()),
                clicker.getName().getString(), clicker.level().getGameTime());

        // 成交后把这一叠就地清空（amount 就是它的全部数量，所以必然归零），
        // 并且<b>只</b>按参数指定的位置归位 —— 别处的物品一律不碰。
        stack.shrink(amount);
        if (origin.onCursor()) {
            setCarried(stack.isEmpty() ? ItemStack.EMPTY : stack);
        } else {
            // Slot.set 内部会写回容器并 setChanged()，不需要我们再做第二遍
            origin.slot().set(stack.isEmpty() ? ItemStack.EMPTY : stack);
        }

        // 新物品要出现在货架上
        this.refreshCatalog();

        MutableComponent message = Component.translatable("message.virtual_market.sell",
                String.valueOf(amount), fmt(unit), fmt(total)).withStyle(ChatFormatting.AQUA);
        if (factor < 1.0D) {
            message.append(Component.translatable("message.virtual_market.durability",
                    fmt(factor * 100)).withStyle(ChatFormatting.DARK_GRAY));
        }
        this.info(clicker, message);
        return true;
    }

    /** 统一保留 4 位小数；数值在 Java 侧格式化好，语言文件里只放模板。 */
    private static String fmt(double value) {
        return String.format("%.4f", value);
    }

    /** 把货架内容按「该玩家卖过的商品」重建（受搜索过滤影响，并按页截取）。 */
    private void refreshCatalog() {
        if (this.data == null) {
            return;
        }
        UUID owner = this.player.getUUID();
        Set<MarketKey> known = this.data.knownKeys(owner);
        List<MarketKey> all = new ArrayList<>();

        if (this.searchFilter == null) {
            for (MarketKey key : known) {
                // 老存档里可能已经登记过空气 / 被删模组的物品，这里一并过滤掉
                if (isTradable(key.id())) {
                    all.add(key);
                }
            }
        } else {
            // 只接受确实在该玩家市场里的键 —— 客户端传来的东西不能全信
            for (MarketKey key : this.searchFilter) {
                if (known.contains(key) && isTradable(key.id()) && !all.contains(key)) {
                    all.add(key);
                }
            }
        }

        // 分页：算总页数，并把当前页夹到合法范围
        this.pageCount = Math.max(1, (all.size() + MARKET_SLOTS - 1) / MARKET_SLOTS);
        this.page = Mth.clamp(this.page, 0, this.pageCount - 1);

        int from = this.page * MARKET_SLOTS;
        List<MarketContainer.Cell> cells = new ArrayList<>();
        for (int i = from; i < Math.min(from + MARKET_SLOTS, all.size()); i++) {
            MarketKey key = all.get(i);
            cells.add(new MarketContainer.Cell(key, this.data.displayStack(owner, key)));
        }

        this.market.rebuild(cells);
        this.slotsChanged(this.market);
    }

    /**
     * 翻到第 {@code target} 页（从 0 起）。
     *
     * <p>由客户端的翻页按钮 / 鼠标滚轮发 {@code PagePacket} 触发；
     * 服务端负责夹到合法范围，客户端传来的页号不能全信。
     */
    public void gotoPage(int target) {
        if (!this.serverSide || this.data == null) {
            return;
        }
        int clamped = Mth.clamp(target, 0, Math.max(0, this.pageCount - 1));
        if (clamped == this.page) {
            return;
        }
        this.page = clamped;
        this.refreshCatalog();
        this.broadcastChanges();
        this.syncPrices();
    }

    /** 当前页（从 0 起）。客户端读同步值。 */
    public int page() {
        return this.page;
    }

    /** 总页数（至少 1）。客户端读同步值。 */
    public int pageCount() {
        return this.pageCount;
    }

    /**
     * 应用搜索栏的匹配结果（由客户端按本地语言算好后发来）。
     *
     * <p>这里只做校验与重建，不信任客户端传来的内容本身。
     */
    public void applySearch(List<MarketKey> matching) {
        if (!this.serverSide || this.data == null) {
            return;
        }
        this.searchFilter = new ArrayList<>(matching);
        this.refreshCatalog();
        this.broadcastChanges();
    }

    /**
     * 把「该玩家可交易物品」的当前价格推给客户端，供物品信息卡片显示。
     *
     * <p>价格是服务端的存档数据，tooltip 却由客户端渲染，所以必须同步。
     */
    private void syncPrices() {
        if (!this.serverSide || this.data == null) {
            return;
        }
        if (this.player instanceof ServerPlayer serverPlayer) {
            pushPrices(serverPlayer, this.data);
        }
    }

    /**
     * 把该玩家整个市场的价目表推给客户端（工具提示与界面都要用）。
     *
     * <p>抽成静态方法是为了给作弊指令用：指令可能在没有打开界面的情况下改数据，
     * 那时仍要把价格推过去，否则工具提示还挂着旧值。
     */
    public static void pushPrices(ServerPlayer player, PlayerMarketData data) {
        if (data == null) {
            return;
        }
        UUID id = player.getUUID();
        // 先把「哪些物品按 NBT 区分、看哪些键」推过去：客户端要用它现算身份键，
        // 规则晚到一步，价目表里的变体商品就会挂错格子。
        VirtualMarketNetwork.sendRules(player);
        // 有序 List：保持「首次卖出的先后」，客户端才能按「加入时间」排序
        List<MarketSyncPacket.Entry> entries = new ArrayList<>();
        for (MarketKey key : data.knownKeys(id)) {
            MarketState state = data.stateOrNull(id, key);
            if (state != null) {
                entries.add(new MarketSyncPacket.Entry(data.displayStack(id, key), state.price()));
            }
        }
        VirtualMarketNetwork.syncPrices(player, entries);
    }

    /**
     * 外部（作弊指令等）改了市场数据后，让界面与客户端缓存跟上。
     *
     * <p>会重建货架 —— 指令可能刚刚<b>新登记</b>了一个商品，那它得出现在货架上。
     */
    public void refreshAfterExternalChange() {
        if (!this.serverSide || this.data == null) {
            return;
        }
        this.refreshCatalog();
        this.broadcastChanges();
        this.syncPrices();
    }

    // ------------------------------------------------------------------
    // 辅助
    // ------------------------------------------------------------------

    /**
     * 把物品交给玩家。
     *
     * <p>调用方必须先用 {@link #hasRoomFor} 确认放得下 —— 这不是"多此一举"，而是因为
     * 下面两条<b>创造模式专属的坑</b>（都用 javap 读过字节码）：
     *
     * <ol>
     *   <li>{@code Inventory.add(int, ItemStack)} 在创造模式下塞不下时，会把剩余部分
     *       {@code setCount(0)} 抹掉、然后返回 {@code true}
     *       （{@code if (getCount() == i && instabuild) { setCount(0); return true; }}）。
     *       拿它的返回值判断"放不下就丢地上"，物品会被凭空吞掉。</li>
     *   <li>就算自己调 {@code drop()} 把物品丢在脚下也没用：原版
     *       {@code ItemEntity.playerTouch} 内部同样调 {@code Inventory.add}，
     *       创造模式下返回 true → 掉落物被判成"已拾取" → {@code discard()} 删掉。
     *       即<b>创造模式踩到地上的东西会被原版吃掉</b>。</li>
     * </ol>
     *
     * <p>所以唯一能保证"生存/创造行为一致且不丢东西"的做法，是放不下就别成交
     * （见 {@link #buy}）。这里的 drop 只是最后一道兜底：宁可扔地上，也绝不凭空销毁。
     *
     * @return 掉在地上的数量（正常路径恒为 0）
     */
    private int give(Player clicker, ItemStack stack) {
        clicker.getInventory().add(stack);
        if (!stack.isEmpty()) {
            int left = stack.getCount();
            clicker.drop(stack, false);
            return left;
        }
        return 0;
    }

    /**
     * 背包放得下这一叠吗？<b>纯查询，不改动背包里的任何东西。</b>
     *
     * <p>为什么不直接调 {@code Inventory.add} 试一下：创造模式下它放不下时会把物品
     * 删掉再返回 {@code true}（见 {@link #give}），"试探"这个动作本身就会造成损失。
     *
     * <p><b>⚠ 只数主背包那 36 格，绝对不能用 {@code getContainerSize()}。</b>
     * 实测字节码：{@code Inventory.getContainerSize()} 返回的是
     * {@code items.size() + armor.size() + offhand.size()} = 36 + 4 + 1 = <b>41</b>，
     * 而 {@code Inventory.add} 内部的 {@code getFreeSlot()} / {@code getSlotWithRemainingSpace()}
     * 只认 {@code items}（36 格主背包）。
     * 用 41 去算的后果：把空的护甲槽、副手槽当成能放物品的空间 → 明明放不下却判定"放得下"
     * → 这层保护形同虚设，物品照样在创造模式被销毁。
     * <b>这个 bug 真真实实踩过一次（3.7.0 因此"无效"）。</b>
     *
     * <p>算法就是原版 {@code addResource} 的两条去向：先往<b>已有的同类堆叠</b>里补空位，
     * 再占<b>空格子</b>。宁可算得保守一点（比如副手其实也能放，这里故意不算），
     * 也不能乐观 —— 乐观的代价是销毁物品。
     */
    private static boolean hasRoomFor(Player player, ItemStack stack) {
        int need = stack.getCount();
        if (need <= 0) {
            return true;
        }
        Inventory inventory = player.getInventory();
        int max = stack.getMaxStackSize();
        // 只看主背包：items 是 public 字段，Inventory.INVENTORY_SIZE = 36
        for (int i = 0; i < Inventory.INVENTORY_SIZE && need > 0; i++) {
            ItemStack slot = inventory.items.get(i);
            if (slot.isEmpty()) {
                need -= max;
            } else if (ItemStack.isSameItemSameTags(slot, stack)) {
                // 同类堆叠还能补几个（补满是 max - 当前数量）
                need -= Math.max(0, max - slot.getCount());
            }
        }
        return need <= 0;
    }

    /** 成功提示：走动作栏（不刷聊天）。文案与颜色由调用方给好。 */
    private void info(Player clicker, Component text) {
        clicker.displayClientMessage(text, true);
    }

    /** 失败/提示：走聊天栏，保证看得见。 */
    private void warn(Player clicker, Component text) {
        clicker.displayClientMessage(text, false);
    }

    /** 当前玩家存款（客户端读同步值，服务端读真值）。 */
    public double deposit() {
        return this.depositData.value();
    }

    // ------------------------------------------------------------------
    // AbstractContainerMenu
    // ------------------------------------------------------------------

    /**
     * Shift 搬运 —— <b>这就是之前漏掉的那个原版钩子。</b>
     *
     * <p>原版把「Shift 点击把物品搬去哪」<b>完全交给菜单自己实现</b>：
     * 这个方法在 {@link AbstractContainerMenu} 里是 <b>abstract</b> 的，
     * {@code doClick} 在 {@code QUICK_MOVE} 分支里反复调它，并且靠它的<b>返回值</b>
     * 驱动 {@code while} 循环（返回值非空就再搬一次）。
     *
     * <p>原版箱子在这里写的是「搬进箱子」；手机里「搬进容器」就等于 <b>卖出</b> ——
     * 正是设计文档说的「将对应的物品放入便可以卖出」。
     *
     * <p>修这一处会同时打通三件事，因为它们本来就是同一条路径：
     * <ul>
     *   <li>原版 <b>Shift + 单击</b> 背包里的物品</li>
     *   <li>原版 <b>Shift + 拖动</b></li>
     *   <li><b>MouseTweaks 的 Shift 手势</b> —— 它按下 Shift 时伪造的正是
     *       {@code ClickType.QUICK_MOVE}（见其 {@code GuiContainerHandler.clickSlot} 的字节码）</li>
     * </ul>
     *
     * @return 被卖出的物品副本；原版靠这个返回值驱动循环
     */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = this.slots.get(index);
        if (slot == null || !slot.hasItem()) {
            return ItemStack.EMPTY;
        }

        // 货架格子不该走到这里（clicked 已把它们拦下）；万一走到了也不搬
        if (index < MARKET_SLOTS) {
            return ItemStack.EMPTY;
        }

        // 只在服务端结算；客户端等同步结果
        if (!this.serverSide || this.data == null) {
            return ItemStack.EMPTY;
        }

        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();

        // 探针（4.2.7）：原版 QUICK_MOVE 分支会循环调用本方法。这里是 QMS 的入口，
        // 每一笔卖出一行。连着的 QMS enter 越多，就说明那一串点击越密。
        LOGGER.info("[virtual_market] QMS enter index={} item={} x{} carried={} player={} tick={}",
                index, ForgeRegistries.ITEMS.getKey(stack.getItem()), stack.getCount(),
                getCarried().isEmpty() ? "EMPTY"
                        : (ForgeRegistries.ITEMS.getKey(getCarried().getItem()) + " x" + getCarried().getCount()),
                player.getName().getString(), player.level().getGameTime());

        // 「搬进容器」= 卖出。这里把「这一叠在哪」显式告诉 sell：它就在 index 这一格里，
        // 所以 sell 收尾时只会写回这一格（slot.set），<b>绝不会去动光标</b> ——
        // 光标上那叠是玩家另外拿着的，跟本次交易毫无关系。
        // （早期版本没这个位置参数，sell 一律顺手 setCarried(EMPTY)，
        //   于是「Shift 点背包格」会把光标物品凭空清掉，本次修掉的就是它。）
        if (!this.sell(stack, TradeOrigin.of(slot), player, player.getUUID())) {
            // ⚠ 没成交（例如被锁定的手机）就必须返回空。
            // 原版 doClick 的 QUICK_MOVE 分支是：
            //   while (!回值.isEmpty() && ItemStack.isSameItem(slot.getItem(), 回值)) { 再调一次 }
            // 返回非空 + 格子没被搬空 = 死循环，游戏直接卡死。
            return ItemStack.EMPTY;
        }

        // 归位（slot.set + setChanged）已经在 sell 里按位置做完了，这里不再重复写回。
        this.broadcastChanges();
        this.syncPrices();
        return copy;
    }

    @Override
    public boolean stillValid(Player player) {
        return true;
    }

    /** 货架格子：只作展示，禁止原版放入/取出。 */
    private static class MarketSlot extends Slot {
        MarketSlot(net.minecraft.world.Container container, int index, int x, int y) {
            super(container, index, x, y);
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return false;
        }

        @Override
        public boolean mayPickup(Player player) {
            return false;
        }
    }
}
