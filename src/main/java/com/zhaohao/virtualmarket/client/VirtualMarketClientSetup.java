package com.zhaohao.virtualmarket.client;

import com.zhaohao.virtualmarket.VirtualMarketMod;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** 客户端初始化：把 MenuType 和它的界面绑起来。 */
@Mod.EventBusSubscriber(modid = VirtualMarketMod.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public class VirtualMarketClientSetup {

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        // enqueueWork：注册类操作要放到主线程做
        event.enqueueWork(() -> MenuScreens.register(VirtualMarketMod.MARKET_MENU.get(), MarketScreen::new));
    }
}
