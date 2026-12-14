# Applied Energistics 2 GTO Edition

[简体中文](#简体中文) | [English](#english)

---

<a id="简体中文"></a>

## 简体中文

**Applied Energistics 2 GTO Edition** 是面向 [GregTech Odyssey (GTO)](https://github.com/GregTech-Odyssey) 整合包维护的 [Applied Energistics 2](https://github.com/AppliedEnergistics/Applied-Energistics-2) 非官方修改分支（fork），在保留 AE2 核心机制的同时，对整合包所需的功能上限、界面交互、性能表现与附属模组进行了整合与增强。

> [!IMPORTANT]
> 本项目是 GregTech Odyssey 团队维护的**非官方修改版本**，并非由 Applied Energistics 2、AE2WTLib 或 AE2 Insert Export Card 原团队制作、背书或提供支持。  
> 使用过程中遇到问题或有功能建议，请反馈至 [GregTech Odyssey Issue Tracker](https://github.com/GregTech-Odyssey/GregTech-Odyssey/issues)，**请勿**向上述上游仓库提交 Issue。

### 核心改动与特色

- **内置 ME Requester**：保留请求器与请求终端的注册 ID，库存充足时休眠，终端按槽位同步变更。同步协议已升级至 2，客户端与服务端需同时更新并移除独立版 ME Requester。
- **内置合并 AE2WTLib**：直接整合 `AE2WTLib 15.3.3`（无线终端、无线通用终端 WUT、跨维度量子桥支持等，模组 ID 保持 `ae2wtlib`），移除冲突 Mixin 并优化热路径与内存占用。
- **内置合并 AE2 Insert Export Card**：以零 Mixin 方式整合 `AE2 Insert Export Card 1.3.0`（为无线终端提供输入卡与输出卡升级，模组 ID 保持 `ae2insertexportcard`），移植 1.21.1 界面与材质，并修复库存/流体过滤、合成状态隔离与缓存生命周期等问题。
- **移植 AE2 1.21.1 新版 UI**：引入 1.21.1 风格的界面控件、配色与大号滚动条、石板风通知（Toast）以及整合升级卡/奇点/视图元件的可滚动侧边面板，并优化界面渲染开销。
- **设施管理（Facility Management）**：统一监控 ME 网络中各类设施的工作状态（空闲 / 工作中 / 繁忙）、近期吞吐量统计与 CPU 任务数，支持多条件筛选、冻结视图、世界坐标高亮及远程打开设施界面。
- **ME 2 合 1 终端与深度 EMI 联动**：
  - 将样板编码与样板管理整合于同一界面，支持直接编码至样板管理终端、材料槽批量替换、催化剂/虚拟催化剂填充、自动编码重命名样板、快速移除合成树样板与自定义配方目录自动搜索映射。
  - 支持悬停 EMI 物品/流体按 `T` 快速搜索、将缺失材料一键加入 EMI 书签，以及右键编码并发送样板至指定样板供应器。
- **自动合成与终端体验增强**：
  - 自动合成循环依赖检测与环路详情提示（支持点击复制物品 ID）。
  - 支持缺失合成、暂停/继续合成任务、开始并跟踪完成通知，以及中键创建临时原材料订单。
  - 合成计划与状态界面支持材料搜索与窗口高度切换（紧凑 / 加高 / 撑满）。
  - 终端支持手动置顶行（`Alt + 左键`）与冻结更新模式。
- **GTO 玩法与性能适配**：
  - 禁用原版 AE2 陨石自然生成，改为在远古世界的赛特斯石英矿脉中通过「可疑的陨石（Suspicious Sky Stone）」考古获取压印模板与福鲁伊克斯升级锻造模板。
  - 提供面向 GregTech 内部容器的 AE 键直通接口，并基于 `FastCollection` 优化关键容器与热路径性能。
  - 移除 GuideME 依赖及游戏内指南以精简运行环境。

### 模组信息与依赖

- **适用版本**：Minecraft `1.20.1` · Forge `47.1.3+` · **Java 21**
- **模组 ID**：`ae2`（同时内置提供 `ae2wtlib`、`ae2insertexportcard` 与 `merequester`），上游 Java 包名与资源命名空间保持兼容；GTO 团队新增扩展位于 `com.gto.ae.*`。
- **必需前置**：
  - [EMI GTO Edition](https://github.com/GregTech-Odyssey/EMI-gto)（`emi >= 1.1.26`）
  - **Curios API**（内置 `ae2wtlib` 必需）
  - **FastCollection**（运行时依赖，整合包中由 LeanObject 提供）
- **可选联动**：Jade、The One Probe。

### 构建与开发

本仓库使用 **JDK 21** 与 Gradle 构建：

```bash
# 编译
./gradlew compileJava

# 构建 jar
./gradlew build

# 运行数据生成（修改语言、模型、标签等生成源后）
./gradlew runData

# 代码格式化与检查
./gradlew spotlessApply
./gradlew spotlessCheck
```

Windows 环境下使用 `.\gradlew.bat` 并将 `JAVA_HOME` 指向 JDK 21。代码风格与协作规范见 [AGENTS.md](AGENTS.md)。

### 相关链接

- **本仓库**：[GregTech-Odyssey/Applied-Energistics-2-gto](https://github.com/GregTech-Odyssey/Applied-Energistics-2-gto)
- **问题反馈**：[GregTech Odyssey Issue Tracker](https://github.com/GregTech-Odyssey/GregTech-Odyssey/issues)
- **上游 AE2 官网与玩家指南**（基础机制参考）：[Website](https://appliedenergistics.org/) · [Players Guide](https://guide.appliedenergistics.org/)

### 署名与致谢

- **Applied Energistics 2**：AlgorithmX2、TeamAppliedEnergistics 及全体上游贡献者。
- **AE2WTLib**：mari_023、Ridanisaurus、DomamaN202 及原项目贡献者（基于 `15.3.3`，依据 MIT 许可证合并）。
- **AE2 Insert Export Card**：Ultramega、Starforcraft 及原项目贡献者（基于 `1.3.0`，依据 MIT 许可证合并）。
- **贴图与模型**：[Ridanisaurus Rid](https://github.com/Ridanisaurus/)、AlgorithmX2 等。
- **GTO 分支维护与扩展**：GregTech Odyssey 团队及全体[仓库贡献者](https://github.com/GregTech-Odyssey/Applied-Energistics-2-gto/graphs/contributors)。

### 许可证

本项目沿用上游各部分原有许可证，汇总署名说明见 [NOTICE](NOTICE)（随模组 jar 一同发布）：

- **Applied Energistics 2 API**：MIT
- **Applied Energistics 2（及本修改版主体）**：GNU LGPL v3.0 — 见 [LICENSE](LICENSE)
- **ME Requester（已合并）**：Almost Reliable 及贡献者，基于 1.2.1，见 [LGPL-3.0](licenses/LICENSE-merequester)。
- **AE2WTLib（已合并）**：MIT — 见 [licenses/LICENSE-ae2wtlib](licenses/LICENSE-ae2wtlib)
- **AE2 Insert Export Card（已合并）**：MIT — 见 [licenses/LICENSE-ae2insertexportcard](licenses/LICENSE-ae2insertexportcard)
- **贴图与模型**：CC BY-NC-SA 3.0
- **文本与翻译**：CC0 1.0 (Public Domain)
- **附加音效（Guidebook Click Sound，EminYILDIRIM）**：CC BY 4.0

---

<a id="english"></a>

## English

**Applied Energistics 2 GTO Edition** is an **unofficial, modified fork** of [Applied Energistics 2](https://github.com/AppliedEnergistics/Applied-Energistics-2) maintained for the [GregTech Odyssey (GTO)](https://github.com/GregTech-Odyssey) modpack. Built on AE2's core mechanics of matter and energy, it unlimits, consolidates, and upgrades features, UI, performance, and companion mods required by the modpack.

> [!IMPORTANT]
> This fork is maintained by the GregTech Odyssey team and is **not** made, endorsed, or supported by the official Applied Energistics 2, AE2WTLib, or AE2 Insert Export Card teams.  
> Please report bugs and suggestions to the [GregTech Odyssey Issue Tracker](https://github.com/GregTech-Odyssey/GregTech-Odyssey/issues), **not** to the upstream repositories.

### Key Changes & Features

- **ME Requester** keeps the original IDs, sleeps when stocked and syncs changed slots. Protocol 2 requires updating both sides and removing the standalone ME Requester jar.
- **Merged AE2WTLib**: Directly integrates `AE2WTLib 15.3.3` (wireless terminals, Wireless Universal Terminal / WUT, cross-dimensional quantum bridge support, etc., keeping mod ID `ae2wtlib`), replacing conflicting mixins with direct hooks and optimizing hot paths and memory usage.
- **Merged AE2 Insert Export Card**: Directly integrates `AE2 Insert Export Card 1.3.0` with zero mixins (adding Insert and Export Upgrade Cards for wireless terminals, keeping mod ID `ae2insertexportcard`), porting 1.21.1 UI/assets and fixing inventory/fluid filtering, crafting state isolation, and cache lifecycle issues.
- **AE2 1.21.1 UI Backport**: Ports 1.21.1 UI widgets, styling, large scrollbars, slate-style toasts, and a unified scrollable side panel combining upgrades, singularity, and view cell slots, along with render hot-path optimizations.
- **Facility Management**: Monitor ME network facilities in one place — working status (Idle / Working / Busy), recent throughput statistics, and CPU task counts — with multi-criteria filtering, frozen view mode, in-world position highlighting, and remote GUI access.
- **ME 2-in-1 Terminal & Deep EMI Integration**:
  - Combines pattern encoding and pattern access in a single interface, supporting direct encoding into the Pattern Access Terminal, material-slot batch replacement, catalyst / virtual catalyst filling, auto-encoding renaming patterns, quick crafting-tree pattern removal, and customizable recipe-category search mappings.
  - Press `T` over a hovered EMI item/fluid to search, bookmark missing crafting ingredients into EMI, and right-click to encode and send patterns directly to a target Pattern Provider.
- **Autocrafting & Terminal QoL Enhancements**:
  - Cyclic dependency detection with detailed cycle reports and click-to-copy item IDs.
  - Missing-ingredient crafting start, pause/resume ongoing jobs, start-with-follow completion notifications, and middle-click temporary raw-material orders.
  - Material search and resizable height modes (Short / Tall / Full Height) for Crafting Plan and Crafting Status screens.
  - Manual pinned rows (`Alt + Left Click`) and freeze-updates toggle in terminals.
- **GTO Gameplay & Performance Adaptations**:
  - Disables natural AE2 meteorite generation; inscriber presses and the Fluix Upgrade Smithing Template are obtained via archaeology on **Suspicious Sky Stone** found in Certus Quartz veins in the Ancient World.
  - Provides direct AEKey passthrough interfaces for GregTech internal inventories and uses `FastCollection` for performance-critical data structures.
  - Removes the GuideME dependency and in-game guidebook.

### Mod Info & Dependencies

- **Target Environment**: Minecraft `1.20.1` · Forge `47.1.3+` · **Java 21**
- **Mod ID**: `ae2` (also provides `ae2wtlib`, `ae2insertexportcard` and `merequester`). Upstream Java packages and resource namespaces remain compatible; GTO extensions live under `com.gto.ae.*`.
- **Required Dependencies**:
  - [EMI GTO Edition](https://github.com/GregTech-Odyssey/EMI-gto) (`emi >= 1.1.26`)
  - **Curios API** (required by the merged `ae2wtlib`)
  - **FastCollection** (provided by LeanObject in the modpack)
- **Optional Integrations**: Jade, The One Probe.

### Building & Development

Requires **JDK 21**:

```bash
# Compile
./gradlew compileJava

# Build jar
./gradlew build

# Run data generation (after modifying lang/model/tag sources)
./gradlew runData

# Format & check code style
./gradlew spotlessApply
./gradlew spotlessCheck
```

On Windows, use `.\gradlew.bat` with `JAVA_HOME` set to JDK 21. See [AGENTS.md](AGENTS.md) for coding and contribution guidelines.

### Links

- **Repository**: [GregTech-Odyssey/Applied-Energistics-2-gto](https://github.com/GregTech-Odyssey/Applied-Energistics-2-gto)
- **Issue Tracker**: [GregTech Odyssey Issues](https://github.com/GregTech-Odyssey/GregTech-Odyssey/issues)
- **Upstream AE2 Resources** (for base mechanics reference): [Website](https://appliedenergistics.org/) · [Players Guide](https://guide.appliedenergistics.org/)

### Credits

- **Applied Energistics 2**: AlgorithmX2, TeamAppliedEnergistics, and all upstream contributors.
- **AE2WTLib**: mari_023, Ridanisaurus, DomamaN202, and contributors (based on `15.3.3`, merged under the MIT license).
- **AE2 Insert Export Card**: Ultramega, Starforcraft, and contributors (based on `1.3.0`, merged under the MIT license).
- **Textures and Models**: [Ridanisaurus Rid](https://github.com/Ridanisaurus/), AlgorithmX2, et al.
- **GTO Fork Maintenance & Extensions**: The GregTech Odyssey team and all [contributors](https://github.com/GregTech-Odyssey/Applied-Energistics-2-gto/graphs/contributors).

### License

See [NOTICE](NOTICE) for consolidated attributions bundled with the mod jar.

* Applied Energistics 2 API
  - (c) 2013 - 2020 AlgorithmX2 et al
  - [![License](https://img.shields.io/badge/License-MIT-red.svg?style=flat-square)](http://opensource.org/licenses/MIT)
* Applied Energistics 2 (and GTO modifications)
  - (c) 2013 - 2020 AlgorithmX2 et al, GregTech Odyssey Team
  - [![License](https://img.shields.io/badge/License-LGPLv3-blue.svg?style=flat-square)](LICENSE)
* AE2WTLib (Merged)
  - (c) 2021 mari_023 et al
  - [![License](https://img.shields.io/badge/License-MIT-red.svg?style=flat-square)](licenses/LICENSE-ae2wtlib)
* [ME Requester 1.2.1](https://github.com/AlmostReliable/merequester/tree/411e55d25c434352eae45468097db940517d00a8) by Almost Reliable and contributors, modified by GregTech Odyssey on 2026-12-13 under [LGPL-3.0](licenses/LICENSE-merequester).
* AE2 Insert Export Card (Merged)
  - (c) 2024 Starforcraft
  - [![License](https://img.shields.io/badge/License-MIT-red.svg?style=flat-square)](licenses/LICENSE-ae2insertexportcard)
* Textures and Models
  - (c) 2020, [Ridanisaurus Rid](https://github.com/Ridanisaurus/), (c) 2013 - 2020 AlgorithmX2 et al
  - [![License](https://img.shields.io/badge/License-CC%20BY--NC--SA%203.0-yellow.svg?style=flat-square)](https://creativecommons.org/licenses/by-nc-sa/3.0/)
* Text and Translations
  - [![License](https://img.shields.io/badge/License-No%20Restriction-green.svg?style=flat-square)](https://creativecommons.org/publicdomain/zero/1.0/)
* Additional Sound Licenses
  - Guidebook Click Sound
    - [EminYILDIRIM](https://freesound.org/people/EminYILDIRIM/sounds/536108/)
    - [![License](https://img.shields.io/badge/License-CC%20BY%204.0-yellow.svg?style=flat-square)](https://creativecommons.org/licenses/by/4.0/)
