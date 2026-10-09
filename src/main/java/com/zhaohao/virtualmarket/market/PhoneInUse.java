package com.zhaohao.virtualmarket.market;

import com.zhaohao.virtualmarket.VirtualMarketMod;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 手机的「正在使用」标记 —— 用 <b>NBT</b> 而不是对象身份来判断「这一叠手机正被拿来开着界面」。
 *
 * <h2>为什么不用对象身份（{@code stack == inUseStack}）</h2>
 * 那个写法依赖一个<b>没说出口的假设</b>：原版全程传递同一个 {@code ItemStack} 对象引用。
 * 但 {@code doClick} 里有 {@code setItem(copy)}、拖拽走 QUICK_CRAFT、槽位同步回包也是复制 ——
 * 只要有一条路径把引用换成了副本，判定就会漏，锁形同虚设。
 *
 * <h2>为什么也不是「一个纯布尔值」</h2>
 * 纯布尔值有反向的死穴：<b>只要有一条"关闭界面"的路径没被覆盖，标记就永久卡在「开」</b>，
 * 那台手机从此再也卖不进市场。而这些路径既多又不可控：
 * <ul>
 *   <li>服务器被强杀 / 存档被直接拷走 → {@code removed()} 根本不会执行；</li>
 *   <li>玩家开着界面把手机丢地上、塞进箱子、交易给别人 → 标记跟着 NBT 一起跑掉；</li>
 *   <li>玩家掉线、死亡、换维度、切换容器……每一种都要单独记得处理。</li>
 * </ul>
 * 靠"把每条路径都写对"来保证正确性是很脆的 —— 少写一条，就永久损坏一件物品。
 *
 * <h2>这里用的办法：布尔语义 + <b>会话令牌</b></h2>
 * 每次打开界面生成一个<b>随机起点、单调递增</b>的令牌，写进手机自己的 NBT：
 * <pre>
 *   0 / 缺省  = 没在用
 *   非 0      = 正被「该令牌对应的那一次会话」占用
 * </pre>
 * 判定时只认「<b>等于本菜单自己那个令牌</b>」：
 * <ul>
 *   <li>过期的旧令牌 <b>永远不等于任何未来会话的令牌</b> → 残留值天然失效，
 *       <b>不可能把手机永久锁死</b>（这是相对纯布尔值最关键的一点）；</li>
 *   <li>令牌跟着 NBT 走，所以手机被挪到别的槽位、甚至被别人拿去，锁定依然有效；</li>
 *   <li>令牌计数器用随机数起步，避免服务器重启后与存档里的旧值撞号。</li>
 * </ul>
 * 另外再加两道"打扫"（不是正确性的依靠，只是让 NBT 干净、行为更可预期）：
 * {@link #clear} 在界面正常关闭时擦标记、{@link #sweep} 在玩家登录时清掉背包里的残留标记。
 */
@Mod.EventBusSubscriber(modid = VirtualMarketMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class PhoneInUse {

    /**
     * NBT 键名。
     *
     * <p>语义上是布尔（在用 / 没在用），值上是会话令牌 —— 见类注释。
     */
    public static final String KEY = "VirtualMarketInUse";

    private PhoneInUse() {
    }

    /**
     * 会话令牌计数器。
     *
     * <p>起点随机：服务器重启后计数器会归零重来，若从固定值起步，
     * 就可能和存档里残留的旧令牌撞号，导致"过期的标记又生效了"。
     */
    private static final AtomicInteger SESSION = new AtomicInteger(new Random().nextInt());

    /** 开一次新会话，返回一个<b>非 0</b> 令牌。 */
    public static int newSession() {
        int value = SESSION.incrementAndGet();
        if (value == 0) {
            // 0 是"没在用"的哨兵值，绕回来了就再取一个
            value = SESSION.incrementAndGet();
        }
        return value;
    }

    /** 这一叠是不是正被 {@code session} 这一次会话占用。 */
    public static boolean isBusy(ItemStack stack, int session) {
        if (session == 0 || stack.isEmpty() || !stack.hasTag()) {
            return false;
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.getInt(KEY) == session;
    }

    /** 打上「正在使用」标记。 */
    public static void mark(ItemStack stack, int session) {
        if (session == 0 || stack.isEmpty()) {
            return;
        }
        stack.getOrCreateTag().putInt(KEY, session);
    }

    /**
     * 擦掉标记 —— <b>只有标记确实属于这一次会话时才擦</b>。
     *
     * <p>别人（或别的会话）留下的值不去动它，免得两个界面来回抢同一个物品的 NBT。
     */
    public static void clear(ItemStack stack, int session) {
        if (session == 0 || stack.isEmpty() || !stack.hasTag()) {
            return;
        }
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.getInt(KEY) == session) {
            tag.remove(KEY);
            if (tag.isEmpty()) {
                // 别留一个空 CompoundTag：那会让这一叠和同物品的干净堆叠"NBT 不同"而无法合并
                stack.setTag(null);
            }
        }
    }

    /**
     * 把玩家背包里所有残留的「正在使用」标记清掉。
     *
     * <p>用于玩家登录 / 世界加载：上一次运行若被强杀，存档里可能留着没来得及擦的标记。
     * 这里覆盖 {@code getContainerSize()} 的全部格子（主背包 + 护甲 + 副手）——
     * 注意这正是那个"41 格"的 API，平时算容量要避开它，这里恰恰需要它。
     */
    public static void sweep(Player player) {
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (stack.isEmpty() || !stack.hasTag()) {
                continue;
            }
            CompoundTag tag = stack.getTag();
            if (tag != null && tag.contains(KEY)) {
                tag.remove(KEY);
                if (tag.isEmpty()) {
                    stack.setTag(null);
                }
            }
        }
    }

    /** 登录时清一次残留标记。 */
    @SubscribeEvent
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        sweep(event.getEntity());
    }
}
