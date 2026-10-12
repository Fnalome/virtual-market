package com.zhaohao.virtualmarket.client;

import com.zhaohao.virtualmarket.config.SortKey;
import com.zhaohao.virtualmarket.config.VirtualMarketClientConfig;
import com.zhaohao.virtualmarket.menu.MarketContainer;
import com.zhaohao.virtualmarket.menu.MarketMenu;
import com.zhaohao.virtualmarket.network.VirtualMarketNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 手机的交易界面（客户端）。
 *
 * <p>复用原版大箱子的贴图 {@code generic_54.png}。
 *
 * <p>布局：
 * <ul>
 *   <li><b>面板左上角外侧</b>：排序控件两个 —— 一个选<b>数据来源</b>
 *       （加入时间 / 名称 / 物品ID），一个选<b>正序还是反序</b>。
 *       放在面板外面是为了不占货架的地方。</li>
 *   <li><b>标题栏</b>：左边搜索栏（宽度自适应），右边存款</li>
 *   <li><b>「物品栏」那一行右侧</b>：翻页控件 {@code < 1/3 >}，鼠标滚轮也能翻</li>
 * </ul>
 *
 * <p>搜索与排序都在客户端做完，然后把<b>排好序的 id 列表</b>发给服务端
 * （复用 {@code SearchPacket}）；服务端负责校验（只接受该玩家市场里真有的物品）和分页。
 */
public class MarketScreen extends AbstractContainerScreen<MarketMenu> {

    private static final ResourceLocation TEXTURE =
            new ResourceLocation("textures/gui/container/generic_54.png");

    private static final int TEXT_COLOR = 0x404040;

    /** 标题栏左右各留的边距。 */
    private static final int SIDE_PADDING = 8;
    /** 搜索框与右侧存款文字之间至少留的间隔。 */
    private static final int SEARCH_GAP = 6;
    /** 搜索框宽度下限（太窄就没法输入了）。 */
    private static final int SEARCH_MIN_WIDTH = 40;
    /** 搜索框宽度上限。 */
    private static final int SEARCH_MAX_WIDTH = 120;
    /** 翻页按钮的边长。 */
    private static final int PAGE_BUTTON = 14;
    /** 排序按钮尺寸：在面板外面，所以能宽一点，放得下「加入时间」四个字。 */
    private static final int SORT_BUTTON_WIDTH = 46;
    private static final int SORT_BUTTON_HEIGHT = 18;
    /** 排序按钮与面板左缘之间的间距。 */
    private static final int SORT_GAP = 4;

    /**
     * 排序依据（「数据来源」那一项）见 {@link SortKey} —— 它同时被客户端配置用到，
     * 所以单独放在 config 包里。
     */
    private EditBox searchBox;
    private Button prevButton;
    private Button nextButton;
    private Button sortKeyButton;
    private Button sortDirButton;

    /** 上一次的搜索词，用于 resize 后恢复。 */
    private String lastQuery = "";

    /** 已发出、但服务端还没同步回来的目标页；-1 表示没有待确认的翻页。 */
    private int pendingPage = -1;

    /**
     * 上一次见到的 {@link ClientMarketCache#revision()}。
     *
     * <p>用途：玩家在这个界面里卖掉一种<b>以前没卖过</b>的物品时，服务端会把它登记进市场、
     * 并在成交后推一份新的价目表下来。价目表就是「可交易清单」的来源，清单里多了东西，
     * 就必须按当前搜索词和排序重新发一次 {@code SearchPacket} —— 否则服务端手上还是那份
     * <b>不含新物品</b>的旧清单，新物品不会出现在货架上（症状：新物品已经能交易，
     * 格子里却看不到，得关掉手机重开才出现）。
     */
    private long seenCatalogRevision = -1L;

    /**
     * 当前排序依据。初值即默认值（名称），真正的值在 {@code init()} 里从客户端配置读回。
     */
    private SortKey sortKey = SortKey.NAME;

    /** 是否反序。 */
    private boolean sortDescending;

    public MarketScreen(MarketMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable(MarketMenu.TITLE_KEY));
        this.imageHeight = 222;
        this.inventoryLabelY = this.imageHeight - 94;
    }

    /**
     * 搜索框宽度<b>自适应</b>：标题栏要同时塞下左边的搜索框和右边的存款数值，
     * 写死宽度会在存款变长时压住文字。
     */
    private int searchBoxWidth() {
        int reserve = this.font.width(
                Component.translatable("gui.virtual_market.deposit", "00000000.0000"));
        int available = this.imageWidth - SIDE_PADDING * 2 - SEARCH_GAP - reserve;
        return Mth.clamp(available, SEARCH_MIN_WIDTH, SEARCH_MAX_WIDTH);
    }

    @Override
    protected void init() {
        super.init();

        this.searchBox = new EditBox(this.font,
                this.leftPos + SIDE_PADDING, this.topPos + 4, this.searchBoxWidth(), 12,
                Component.translatable("gui.virtual_market.search"));
        this.searchBox.setMaxLength(32);
        this.searchBox.setValue(this.lastQuery);
        this.searchBox.setResponder(this::onSearchChanged);
        this.addRenderableWidget(this.searchBox);

        // 翻页控件：放在「物品栏」标签那一行的右侧
        int buttonY = this.topPos + this.inventoryLabelY - 3;
        int right = this.leftPos + this.imageWidth - SIDE_PADDING;
        this.nextButton = Button.builder(Component.literal(">"), b -> this.changePage(1))
                .bounds(right - PAGE_BUTTON, buttonY, PAGE_BUTTON, PAGE_BUTTON)
                .tooltip(Tooltip.create(Component.translatable("gui.virtual_market.page.next")))
                .build();
        this.prevButton = Button.builder(Component.literal("<"), b -> this.changePage(-1))
                .bounds(right - PAGE_BUTTON * 2 - 4, buttonY, PAGE_BUTTON, PAGE_BUTTON)
                .tooltip(Tooltip.create(Component.translatable("gui.virtual_market.page.prev")))
                .build();
        this.addRenderableWidget(this.nextButton);
        this.addRenderableWidget(this.prevButton);

        // 排序控件：贴在面板<b>左缘外面</b>的左上角，不占货架的地方。
        // 先读回上次的选择，按钮标签才显示得对。
        this.loadSortFromConfig();
        int sortX = this.leftPos - SORT_BUTTON_WIDTH - SORT_GAP;
        this.sortKeyButton = Button.builder(this.sortKeyLabel(), b -> this.cycleSortKey())
                .bounds(sortX, this.topPos + 4, SORT_BUTTON_WIDTH, SORT_BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable("gui.virtual_market.sort.key.tip")))
                .build();
        this.sortDirButton = Button.builder(this.sortDirLabel(), b -> this.toggleSortDir())
                .bounds(sortX, this.topPos + 4 + SORT_BUTTON_HEIGHT + 2,
                        SORT_BUTTON_WIDTH, SORT_BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable("gui.virtual_market.sort.dir.tip")))
                .build();
        this.addRenderableWidget(this.sortKeyButton);
        this.addRenderableWidget(this.sortDirButton);

        // 首次打开就把（空的）搜索词发一次，让服务端按当前排序重建货架
        this.seenCatalogRevision = ClientMarketCache.revision();
        this.rebuildAndSend();
    }

    // ------------------------------------------------------------------
    // 排序
    // ------------------------------------------------------------------

    private Component sortKeyLabel() {
        return Component.translatable(this.sortKey.langKey());
    }

    private Component sortDirLabel() {
        return Component.translatable(this.sortDescending
                ? "gui.virtual_market.sort.desc" : "gui.virtual_market.sort.asc");
    }

    /** 点一下换一种排序依据。 */
    private void cycleSortKey() {
        this.sortKey = this.sortKey.next();
        this.sortKeyButton.setMessage(this.sortKeyLabel());
        this.saveSortToConfig();
        this.rebuildAndSend();
    }

    /** 点一下在正序 / 反序之间切换。 */
    private void toggleSortDir() {
        this.sortDescending = !this.sortDescending;
        this.sortDirButton.setMessage(this.sortDirLabel());
        this.saveSortToConfig();
        this.rebuildAndSend();
    }

    /** 从客户端配置读回上次的排序选择。 */
    private void loadSortFromConfig() {
        this.sortKey = VirtualMarketClientConfig.SORT_KEY.get();
        this.sortDescending = VirtualMarketClientConfig.SORT_DESCENDING.get();
    }

    /** 把当前的排序选择写回客户端配置 —— 下次打开界面、甚至换个世界都还在。 */
    private void saveSortToConfig() {
        VirtualMarketClientConfig.SORT_KEY.set(this.sortKey);
        VirtualMarketClientConfig.SORT_DESCENDING.set(this.sortDescending);
        VirtualMarketClientConfig.SORT_KEY.save();
    }

    /**
     * 当前排序规则。
     *
     * <p>「加入时间」不能直接拿缓存下标去比较 —— 那样每次比较都要重建列表。
     * 这里先把 id 到下标的小表算一次，再用它排序。
     */
    private Comparator<ResourceLocation> comparator() {
        Comparator<ResourceLocation> by;
        switch (this.sortKey) {
            case NAME -> by = Comparator.comparing(this::displayName, String.CASE_INSENSITIVE_ORDER);
            case ITEM_ID -> by = Comparator.comparing(ResourceLocation::toString);
            default -> {
                List<ResourceLocation> order = ClientMarketCache.allIds();
                Map<ResourceLocation, Integer> index = new HashMap<>();
                for (int i = 0; i < order.size(); i++) {
                    index.put(order.get(i), i);
                }
                by = Comparator.comparingInt(id -> index.getOrDefault(id, Integer.MAX_VALUE));
            }
        }
        return this.sortDescending ? by.reversed() : by;
    }

    /** 物品的显示名（跟随客户端语言）。 */
    private String displayName(ResourceLocation id) {
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item == null ? id.toString() : new ItemStack(item).getHoverName().getString();
    }

    // ------------------------------------------------------------------
    // 搜索 / 重建货架
    // ------------------------------------------------------------------

    /** 搜索词变化时：按当前排序算出列表，发给服务端。 */
    private void onSearchChanged(String raw) {
        this.lastQuery = raw == null ? "" : raw;
        this.rebuildAndSend();
    }

    /** 过滤 + 排序，然后把结果发给服务端（服务端校验后再分页重建）。 */
    private void rebuildAndSend() {
        String query = this.lastQuery.trim().toLowerCase(Locale.ROOT);

        List<ResourceLocation> matching = new ArrayList<>();
        for (ResourceLocation id : ClientMarketCache.allIds()) {
            if (query.isEmpty() || matches(id, query)) {
                matching.add(id);
            }
        }
        matching.sort(this.comparator());

        VirtualMarketNetwork.sendSearch(matching);
    }

    private boolean matches(ResourceLocation id, String query) {
        if (id.toString().toLowerCase(Locale.ROOT).contains(query)) {
            return true;
        }
        return this.displayName(id).toLowerCase(Locale.ROOT).contains(query);
    }

    // ------------------------------------------------------------------
    // 翻页
    // ------------------------------------------------------------------

    /**
     * 请求翻页。
     *
     * <p>用 {@link #pendingPage} 做乐观更新：服务端同步回来之前，连续滚轮/连点会以
     * 「上一次请求的目标页」为基准累加，否则快速滚 3 下只会前进 1 页。
     */
    private void changePage(int delta) {
        int base = this.pendingPage >= 0 ? this.pendingPage : this.menu.page();
        int target = base + delta;
        if (target < 0 || target >= this.menu.pageCount()) {
            return;
        }
        this.pendingPage = target;
        VirtualMarketNetwork.sendPage(target);
    }

    /**
     * 货架格上按左键 / 右键 = <b>买入</b>（按住 Shift = 买一整叠）。光标拿着物品时不拦截 —— 那是卖出。
     *
     * <p>为什么买入要自己拦：原版点击在服务端看来只是一个 {@code ClickType}，
     * <b>任何客户端模组都能伪造</b>。MouseTweaks 的「Shift + 左键拖动」会对沿途每个新进的格子
     * 各发一次 {@code QUICK_MOVE}（见其 {@code Main.onMouseDrag}），在旧语义（空手点击 = 买入）下
     * 就是「拖一下鼠标，沿路整叠买一遍」，静默花钱。而它的伪造点击走
     * {@code AbstractContainerScreen.slotClicked}，<b>不经过 {@code mouseClicked}</b> ——
     * 所以把「买入」收进这里，伪造点击就再也买不到东西（服务端那边也只认卖出）。
     */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        Slot slot = this.hoveredSlot;
        if (slot != null && (button == 0 || button == 1)) {
            int index = this.menu.slots.indexOf(slot);
            if (index >= 0 && index < MarketMenu.MARKET_SLOTS && this.menu.getCarried().isEmpty()) {
                VirtualMarketNetwork.sendBuy(index, Screen.hasShiftDown());
                return true; // 吞掉这次点击：不再走原版路径，免得服务端又收到一个空手点击
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (super.mouseScrolled(mouseX, mouseY, delta)) {
            return true;
        }
        if (this.menu.pageCount() > 1 && delta != 0.0D) {
            this.changePage(delta > 0.0D ? -1 : 1);
            return true;
        }
        return false;
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (this.pendingPage >= 0 && this.pendingPage == this.menu.page()) {
            this.pendingPage = -1;
        }

        // 界面开着的时候卖掉了一种新物品 —— 服务端刚推下来的价目表里多了条目。
        // 立刻按当前搜索词 / 排序重发一次清单，让货架把新物品补上。
        // （只认「清单变了」：单纯的价格涨跌不会走到这里，免得每次成交都白跑一趟网络包。）
        long revision = ClientMarketCache.revision();
        if (revision != this.seenCatalogRevision) {
            this.seenCatalogRevision = revision;
            this.rebuildAndSend();
        }
    }

    // ------------------------------------------------------------------
    // 渲染
    // ------------------------------------------------------------------

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;
        int rowsHeight = MarketContainer.ROWS * 18;
        graphics.blit(TEXTURE, x, y, 0, 0, this.imageWidth, rowsHeight + 17);
        graphics.blit(TEXTURE, x, y + rowsHeight + 17, 0, 126, this.imageWidth, 96);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // 标题那一行让给搜索栏，所以这里不画标题，只画「物品栏」标签
        graphics.drawString(this.font, this.playerInventoryTitle,
                this.inventoryLabelX, this.inventoryLabelY, TEXT_COLOR, false);

        if (this.menu.pageCount() > 1) {
            String pageText = Component.translatable("gui.virtual_market.page",
                    String.valueOf(this.menu.page() + 1),
                    String.valueOf(this.menu.pageCount())).getString();
            int pageX = this.imageWidth - SIDE_PADDING - PAGE_BUTTON * 2 - 4 - 4
                    - this.font.width(pageText);
            graphics.drawString(this.font, pageText, pageX, this.inventoryLabelY, TEXT_COLOR, false);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // 只有一页时把翻页控件藏起来
        boolean multiPage = this.menu.pageCount() > 1;
        this.prevButton.visible = multiPage;
        this.nextButton.visible = multiPage;
        this.prevButton.active = multiPage && this.menu.page() > 0;
        this.nextButton.active = multiPage && this.menu.page() < this.menu.pageCount() - 1;

        super.render(graphics, mouseX, mouseY, partialTick);

        // 标题栏右侧：存款数值
        Component deposit = Component.translatable(
                "gui.virtual_market.deposit", String.format("%.4f", this.menu.deposit()));
        String text = deposit.getString();
        int textX = this.leftPos + this.imageWidth - SIDE_PADDING - this.font.width(text);
        graphics.drawString(this.font, text, textX, this.topPos + 6, TEXT_COLOR, false);

        // ⚠ 物品信息卡片必须自己画。
        // 反编译证据：AbstractContainerScreen.render 的字节码里没有调用 renderTooltip，
        // 它只负责背景、槽位、悬停高亮、标签。补这一句是每个具体界面的责任
        // （原版 ContainerScreen 与 CreativeModeInventoryScreen 都各自调了）。
        this.renderTooltip(graphics, mouseX, mouseY);
    }
}
