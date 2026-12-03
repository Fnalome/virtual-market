# Virtual Market

Minecraft 1.20.1 Forge 的动态定价市场模组：**价格不是写死的，而是由你自己的买卖行为算出来的。**

## 玩法

- 手持「手机」右键打开市场界面（箱子式布局，6×9 格，可翻页）
- **取出 = 买入**，**放入 = 卖出**；支持 Shift 点击、Shift 拖拽等原版快速转移操作
- 界面顶部搜索栏、右上角显示存款、鼠标悬停物品显示当前价值
- 可交易清单 = 你卖出过的物品

## 定价

单个商品的价格为

$$P=\sqrt{\dfrac{B}{S}}$$

其中 $B$ 为累积买入量、$S$ 为累积卖出量。**成交价用交易之后的状态计算**，这样「先买后卖」与「先卖后买」都无法无条件套利（证明见 [文档](docs/虚拟市场：模组设计.md)）。

- 商品身份默认只认**物品 ID**；药水、附魔书、旗帜以及枪械 / 弹药 / 配件等，可通过配置文件按 NBT 区分变体
- 带耐久的物品按剩余耐久占比折算成交价
- 新商品的初始 $B$、$S$ 取该玩家已有商品的均值，避免新物品恒以 1 起步造成的套利
- 每个玩家的市场数据完全独立


## 交易身份配置

配置文件：`config/virtual_market-common.toml`（首次启动生成，改完重启生效；联机以服务端为准）。

- `full_nbt_items`：整包 NBT 都参与区分。物品 ID 支持 `*` 通配，如 `minecraft:*_banner`；可用 `|排除键` 排除状态字段
- `key_filter_items`：只让指定 NBT 参与区分，写法 `"物品ID=身份键1,身份键2|清空键"`
- `ignored_nbt_keys`：算身份时全局忽略的键（默认 `Damage` / `RepairCost` / `display`）
- `blueprint_reset_keys`：做货架样品时全局清空的键

`*` 是通配符（任意位置、匹配任意字符串）；`|` 只用于 `full_nbt_items` / `key_filter_items` 的条目内部，分隔两段列表。升级模组时新增的默认规则会自动合并，不覆盖自定义内容。详细教程写在配置文件注释里。

默认已带 TACZ 规则；药水、附魔书、16 色旗帜写在 `full_nbt_items` 默认值中。

## 作弊指令

权限等级 ≥ 2 可用，`/virtualmarket` 或别名 `/vm`：

- `/vm price`：查看主手物品的交易 ID、B、S 与价格
- `/vm price set <b> <s>`：设置主手物品的 B、S（未登记则当场登记）
- `/vm deposit` / `set <a>` / `add <a>` / `remove <a>`：存款操作
- `/vm market`：查看可交易列表项数；`add` / `remove` / `clear` 增删清空

## 环境

| 项目 | 版本 |
|---|---|
| Minecraft | 1.20.1 |
| Forge | 47.x |
| Java | 17 |

## 构建

```bash
./gradlew build
# Windows：gradlew.bat build
```

产物：`build/libs/virtual-market-forge-1.20.1-v<版本>.jar`，丢进 `mods/` 即可。

## 设计文档

- [设计文档目录](docs/README.md)
- [价格公式推导](docs/虚拟市场：核心.md)
- [机制与 GUI 设计](docs/虚拟市场：模组设计.md)

## 许可

MIT，见 [LICENSE](LICENSE)。
