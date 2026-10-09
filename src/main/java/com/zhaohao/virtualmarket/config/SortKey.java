package com.zhaohao.virtualmarket.config;

/**
 * 货架排序依据（界面上「数据来源」那一项）。
 *
 * <p>声明顺序有意为之：{@link #NAME} 排第一，所以枚举默认序号 0 就是「名称」，
 * 与配置默认值一致。
 */
public enum SortKey {

    /** 按物品显示名排（跟随客户端语言）。 */
    NAME("name"),

    /** 按注册名排，例如 {@code minecraft:stone}。 */
    ITEM_ID("item_id"),

    /**
     * 按「加入时间」排。
     *
     * <p>不需要记录时间戳：服务端本来就是按首次卖出的先后发送物品列表的，
     * 客户端用 LinkedHashMap 保住了这个顺序，缓存里的下标就是加入时间。
     */
    ADDED("added");

    private final String id;

    SortKey(String id) {
        this.id = id;
    }

    /** 语言文件里的名字，例如 {@code sort.virtual_market.name}。 */
    public String langKey() {
        return "sort.virtual_market." + this.id;
    }

    /** 循环切到下一种。 */
    public SortKey next() {
        SortKey[] all = values();
        return all[(this.ordinal() + 1) % all.length];
    }
}
