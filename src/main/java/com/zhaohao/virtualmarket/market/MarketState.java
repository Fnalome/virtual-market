package com.zhaohao.virtualmarket.market;

/**
 * 单个物品的市场状态。
 *
 * <p>依据 {@code 虚拟市场.md} 的结论 <b>j2</b>：{@code P = √(d/s)}，
 * 其中 d 为需求量、s 为供给量。落到游戏里（见 {@code 市场设计纲要.md}）：
 *
 * <ul>
 *   <li>{@code B} —— 累积买入量（buy）</li>
 *   <li>{@code S} —— 累积卖出量（sell）</li>
 *   <li>初始 {@code B = S = 1}</li>
 *   <li>价格 {@code P = √(B / S)}</li>
 * </ul>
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

    /** 新物品的初始 B、S。 */
    public static final double INITIAL = 1.0D;

    /** 累积买入量 B。 */
    private double bought;
    /** 累积卖出量 S。 */
    private double sold;

    /** 新建一个初始状态（B = S = 1）。 */
    public MarketState() {
        this(INITIAL, INITIAL);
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

    // ------------------------------------------------------------------
    // 回归（预留，v1 尚未接线）
    // ------------------------------------------------------------------

    /**
     * 把 B、S 朝初始值拉回一点。
     *
     * <p>{@code 市场设计纲要.md} 第七节要求「玩家停止交易后价格会缓慢回归」，
     * 但 {@code 市场设计纲要.md} 里把 B、S 定义为<b>累积</b>量且未提及回归速度，
     * 这属于尚未定案的问题，所以 v1 <b>不调用</b>这个方法。
     *
     * @param factor 0~1，0 表示不动，1 表示直接回到初始值
     */
    public void revert(double factor) {
        double f = Math.max(0.0D, Math.min(1.0D, factor));
        this.bought = clamp(this.bought + (INITIAL - this.bought) * f);
        this.sold = clamp(this.sold + (INITIAL - this.sold) * f);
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
