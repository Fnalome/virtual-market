package com.zhaohao.virtualmarket.market;

/**
 * 单个商品（一个 {@link MarketKey}）的市场状态。
 *
 * <p>依据 {@code 虚拟市场：核心} 的结论 <b>j2</b>：{@code P = √(d/s)}，
 * 其中 d 为需求量、s 为供给量。落到游戏里：
 *
 * <ul>
 *   <li>{@code B} —— 累积买入量（buy）</li>
 *   <li>{@code S} —— 累积卖出量（sell）</li>
 *   <li>价格 {@code P = √(B / S)}</li>
 * </ul>
 *
 * <p><b>新商品的初始 B、S 不是 1</b>：设计文档要求「让新物品的初始 B、S 设为所有 B、S 的平均
 * （分别平均）」，否则新物品恒以 1 起步，与合成材料的价格严重脱节，玩家会借此无风险套利。
 * 均值由 {@link PlayerMarketData} 在首次登记时算好传进来，所以本类不再自带「新物品初值」的语义；
 * {@link #DEFAULT} 只用于「市场里一件东西都还没有」时的回退。
 *
 * <p><b>成交价必须用交易之后的状态计算</b>。设计文档里证明过：
 * 若用交易<b>前</b>的价格成交，则「先买后卖」与「先卖后买」都能无条件套利；
 * 用交易<b>后</b>的价格，两种顺序都无法套利。因此本类只暴露
 * {@link #applyBuy(double)} / {@link #applySell(double)}，
 * 它们会先更新 B 或 S，再返回更新后的价格。
 *
 * <p>数学推导假设 {@code B, S > 0}（否则 √(B/S) 的定义域与保序定理都不成立），
 * 所以 B、S 都被夹在 {@link #MIN} 以上，永远不会变成 0。
 */
public final class MarketState {

    /** B、S 的下限。推导要求二者恒大于 0，取一个小正数兜底。 */
    public static final double MIN = 1.0E-6D;

    /** 空市场（还没有任何商品）时新商品的回退初值。 */
    public static final double DEFAULT = 1.0D;

    /** 累积买入量 B。 */
    private double bought;
    /** 累积卖出量 S。 */
    private double sold;

    /** 用回退初值新建（只在没有参考均价时使用）。 */
    public MarketState() {
        this(DEFAULT, DEFAULT);
    }

    public MarketState(double bought, double sold) {
        this.bought = clamp(bought);
        this.sold = clamp(sold);
    }

    // ------------------------------------------------------------------
    // 读取
    // ------------------------------------------------------------------

    public double bought() {
        return this.bought;
    }

    public double sold() {
        return this.sold;
    }

    /** 当前价格 {@code P = √(B/S)}。 */
    public double price() {
        return Math.sqrt(this.bought / this.sold);
    }

    /** 若买入 {@code amount} 个，成交价将会是多少（不改变状态）。 */
    public double previewBuyPrice(double amount) {
        return Math.sqrt(clamp(this.bought + amount) / this.sold);
    }

    /** 若卖出 {@code amount} 个，成交价将会是多少（不改变状态）。 */
    public double previewSellPrice(double amount) {
        return Math.sqrt(this.bought / clamp(this.sold + amount));
    }

    // ------------------------------------------------------------------
    // 成交（先更新状态，再给出成交价 —— 这是防套利的关键）
    // ------------------------------------------------------------------

    /**
     * 买入 {@code amount} 个：把 B 增加 amount，返回<b>交易后</b>的单价。
     *
     * @return 本次成交的单价（每单位）
     */
    public double applyBuy(double amount) {
        double price = previewBuyPrice(amount);
        this.bought = clamp(this.bought + amount);
        return price;
    }

    /**
     * 卖出 {@code amount} 个：把 S 增加 amount，返回<b>交易后</b>的单价。
     *
     * @return 本次成交的单价（每单位）
     */
    public double applySell(double amount) {
        double price = previewSellPrice(amount);
        this.sold = clamp(this.sold + amount);
        return price;
    }

    /**
     * 直接改写 B、S（只给作弊指令用）。
     *
     * <p>正常交易路径绝不调用它 —— 那边只能通过 {@link #applyBuy(double)} /
     * {@link #applySell(double)} 走，唯一的例外就是这个测试入口。
     */
    public void set(double bought, double sold) {
        this.bought = clamp(bought);
        this.sold = clamp(sold);
    }

    private static double clamp(double value) {
        if (Double.isNaN(value) || value < MIN) {
            return MIN;
        }
        return value;
    }

    @Override
    public String toString() {
        return String.format("MarketState{B=%.4f, S=%.4f, P=%.4f}", this.bought, this.sold, price());
    }
}
