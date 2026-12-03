package com.zhaohao.virtualmarket;

import com.zhaohao.virtualmarket.command.MarketCommand;
import com.zhaohao.virtualmarket.config.VirtualMarketClientConfig;
import com.zhaohao.virtualmarket.config.VirtualMarketVariantConfig;
import com.zhaohao.virtualmarket.menu.MarketMenu;
import com.zhaohao.virtualmarket.network.VirtualMarketNetwork;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * 模组主类。
 *
 * <p>这个模组把「定价权」从配方交给市场：物品价格由玩家的买卖行为动态决定，
 * 见工作区里的 {@code 市场设计纲要.md}。
 *
 * <p>玩家侧只有一个入口：
 * <ul>
 *   <li><b>手机</b>（{@code virtual_market:phone}）—— 手持物品，右键打开交易界面</li>
 * </ul>
 *
 * <p>曾经有个「电脑」方块（可放置、自动交易 + 红石阈值），因为 bug 与副作用太多，
 * 已于 3.3.0 整体移除；自动交易与红石那条线不再存在。
 */
@Mod(VirtualMarketMod.MOD_ID)
public class VirtualMarketMod {

    /** 模组 ID，必须与 gradle.properties 的 mod_id 及 mods.toml 的 modId 一致。 */
    public static final String MOD_ID = "virtual_market";

    /** 物品注册器。 */
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, MOD_ID);

    /** 菜单注册器。 */
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, MOD_ID);

    /** 手机：拿在手上右键打开交易界面。堆叠上限 1，因为它是个「设备」。 */
    public static final RegistryObject<Item> PHONE =
            ITEMS.register("phone",
                    () -> new PhoneItem(new Item.Properties().stacksTo(1)));

    /**
     * 交易界面的菜单类型。
     *
     * <p>服务端的菜单由 {@code openMenu} 的 provider 构造（能拿到真实玩家），
     * 客户端则由这个工厂构造 —— 所以工厂里只能用 {@code inventory.player}。
     */
    public static final RegistryObject<MenuType<MarketMenu>> MARKET_MENU =
            MENUS.register("market", () -> IForgeMenuType.create(
                    (windowId, inventory, data) -> new MarketMenu(windowId, inventory)));

    public VirtualMarketMod() {
        IEventBus modEventBus = FMLJavaModLoadingContext.get().getModEventBus();
        ITEMS.register(modEventBus);
        MENUS.register(modEventBus);
        modEventBus.addListener(this::addCreative);
        // 网络通道双端都要注册
        com.zhaohao.virtualmarket.network.VirtualMarketNetwork.register();
        // 客户端配置：排序设置落在 config/virtual_market-client.toml，换世界也记得住
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, VirtualMarketClientConfig.SPEC);
        // 通用配置：NBT 变体规则（哪些物品按 NBT 区分身份），落在 config/virtual_market-common.toml
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, VirtualMarketVariantConfig.SPEC);
        // 配置就绪后把规则灌进 VariantRules；之后文件被改也会继续生效
        modEventBus.addListener(this::commonSetup);
        modEventBus.addListener(this::onConfigLoading);
        modEventBus.addListener(this::onConfigReloading);
        // 作弊/调试指令：/virtualmarket（别名 /vm），权限等级 >= 2
        MinecraftForge.EVENT_BUS.addListener(MarketCommand::register);
        // 玩家登录时先把变体规则推给客户端：tooltip 在没开界面时也要能查到价
        MinecraftForge.EVENT_BUS.addListener(this::onPlayerLogin);
    }

    /** 配置阶段（FMLCommonSetup）读一次规则；配置加载事件可能早于这里的监听器注册。 */
    private void commonSetup(FMLCommonSetupEvent event) {
        VirtualMarketVariantConfig.reload();
    }

    private void onConfigLoading(ModConfigEvent.Loading event) {
        if (event.getConfig().getSpec() == VirtualMarketVariantConfig.SPEC) {
            // 带上 ModConfig：升级时会把新增默认值合并进配置文件并保存
            VirtualMarketVariantConfig.reload(event.getConfig());
        }
    }

    private void onConfigReloading(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == VirtualMarketVariantConfig.SPEC) {
            VirtualMarketVariantConfig.reload(event.getConfig());
        }
    }

    private void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            VirtualMarketNetwork.sendRules(player);
        }
    }

    /** 把手机放进「工具与实用物品」创造标签页，方便测试。 */
    private void addCreative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(PHONE.get());
        }
    }

    /** 便捷方法：拼一个本模组的 ResourceLocation。 */
    public static ResourceLocation id(String path) {
        return new ResourceLocation(MOD_ID, path);
    }
}
