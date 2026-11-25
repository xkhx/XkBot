# 图片渲染（image-render）

> 基于 [Tavolo](https://github.com/4o4E/Tavolo)（Apache-2.0，当前 **2.10.0**）+ Skiko（0.9.30）的 headless 图片渲染。
> 模块：`core:image-render` | 包：`top.zoyn.xkbot.image`

XkBot 通过 `core:image-render` 模块为插件提供把"任意 Compose DSL 布局 + 内置模板"渲染成图片消息的能力。运行时在 framework/ 目录中以 `xkbot-image-render-1.3.1.jar` 形式提供，插件按 `compileOnly` 引入即可。

> **运行时依赖（Tavolo 2.10.0 起）**：除 `tavolo-common` / `tavolo-graphics` 与 Skiko 外，还会用到
> `icu4j`、`commonmark`（+7 个扩展）、`jsoup`、`highlights` 等传递依赖，由 bootstrap 按 `libs.json` 下载到 `libs/`。
> **离线部署**需要预置这些 jar（`libs.json` 合计 90 项），否则用到 Markdown/代码高亮等能力时会缺类。

## 适用场景

- 命令帮助菜单 / 状态卡片 / 用户信息卡 等**结构化图文**
- 排版固定但数据动态的展示（`/userinfo` `/serverstats`）
- 任何"用文字说不清楚、列表又不好看"的 bot 输出

**不适合**做：
- AI 绘图、用户素材合成 → 用绘图插件 / 图床
- 实时动画、视频 → Skia 是 raster 渲染，单帧静态图

## 1. 引入

### 1.1 插件依赖

`xkbot-image-render-*.jar` 在运行时由 framework/ 目录提供，插件用 `compileOnly` 引入即可，**不要打进插件 jar**。

#### 场景一：插件项目用 composite build（最常见）

如果你的 `settings.gradle.kts` 已经 `includeBuild("D:/1NF/XkBot")`（如官方示例 `draw-image-plugin`），直接按 maven 坐标声明依赖，composite build 会自动重定向到本地 XkBot 项目的 image-render 模块：

```kotlin
dependencies {
    compileOnly("top.zoyn.xkbot:plugin-api:1.3.1")
    // 图片渲染（运行时由 framework/xkbot-image-render-*.jar 提供）
    compileOnly("top.zoyn.xkbot:image-render:1.3.1")
}
```

注意三点：

1. 版本号建议与 XkBot 当前 `version`（`build.gradle.kts` 顶层 `version = "1.3.1"`）保持一致。composite build 不强校验版本号，但视觉一致便于排错。
2. 一定是 `compileOnly` 而非 `implementation` —— framework 在运行时已加载 image-render，重复引入会触发类冲突。
3. plugin-api 透传了 `core-api`（含 `MessageSegment`）和 `command-api`（含 `MenuRenderer` 接口），无需单独声明。

#### 场景二：纯 Gradle 项目，无 composite build

`core:image-render` 已配置 `maven-publish`，在 XkBot 项目里执行一次：

```bash
cd D:/1NF/XkBot
./gradlew :core:image-render:publishToMavenLocal
```

随后在插件 `settings.gradle.kts` 的 `dependencyResolutionManagement.repositories` 加 `mavenLocal()`，依赖按场景一写。框架升级换版本号时需要重跑该命令。

`core-api` / `command-api` / `plugin-api` 已经在走 `maven-publish`，正常情况下走场景一更省事；本路径只在你不想用 composite build 时使用。

#### 场景三：本仓库内置插件（在 XkBot 项目里写新插件）

直接 `project(...)` 引用：

```kotlin
dependencies {
    compileOnly(project(":api:plugin-api"))
    compileOnly(project(":core:image-render"))
}
```

参考 `samples/echo-plugin` 的 build 风格。

### 1.2 服务器字体（重要）

Tavolo 不内置字体二进制，**Linux 服务器若没有中文字体会渲染成方块**。`FontProvider` 自动按下面顺序找：

1. `data/font/` 下的 `.ttf` / `.otf` / `.ttc`（推荐，最稳）
2. 系统字体：`Microsoft YaHei` / `Noto Sans CJK SC` / `WenQuanYi Micro Hei` / `PingFang SC` / `SimHei` 等
3. Skiko 默认 fallback（中文可能方块）

**最简单的部署方式**：下载 [霞鹜文楷 LXGWWenKai](https://github.com/lxgw/LxgwWenKai/releases) 的 `LXGWWenKai-Regular.ttf`，丢到 bot 工作目录的 `data/font/` 即可。

Linux 服务器还需 `fontconfig` + `libfreetype6`：
```bash
sudo apt-get install fontconfig libfreetype6
```

## 2. 创建渲染器

`ImageRenderer` 持有 Skia 渲染线程（单线程串行），是**重量级对象**——整个插件共享一个实例：

```kotlin
import top.zoyn.xkbot.image.ImageRenderer
import top.zoyn.xkbot.api.plugin.XkBotPlugin

public class MyPlugin : XkBotPlugin() {
    private lateinit var renderer: ImageRenderer

    override suspend fun onLoad() {
        // 输出目录建议放插件 dataDir 下，避免和别的插件混
        renderer = ImageRenderer(dataDir.resolve("rendered"))
    }

    override suspend fun onDisable() {
        renderer.close()  // 释放渲染线程
    }
}
```

构造时副作用：
- 创建输出目录（如不存在）
- 设置 `-Djava.awt.headless=true`（Skiko 走 AWT，必须 headless）
- 触发 `FontProvider.ensureRegistered()`（幂等，进程内只执行一次）

## 3. 两种渲染方法

### 3.1 `renderToImageSegment`：每次新文件

```kotlin
suspend fun renderToImageSegment(
    namePrefix: String = "img",                  // 文件名前缀
    backgroundColor: Int = Color.TRANSPARENT,    // Skia ARGB int
    content: Composable,                         // Tavolo Compose DSL
): MessageSegment.Image
```

**适合**：每次结果都不同的场景（动态截图、外部图片合成）。

文件名带时间戳和递增序号：`<prefix>-<timestamp>-<seq>.png`。**不自动清理**，调用方需要自己管理生命周期。

```kotlin
val seg = renderer.renderToImageSegment(
    namePrefix = "snapshot",
    content = { /* Tavolo DSL */ }
)
ctx.source.reply(Message(listOf(seg)))
```

### 3.2 `renderToImageSegmentCached`：按内容缓存复用

```kotlin
suspend fun renderToImageSegmentCached(
    namePrefix: String = "img",
    cacheKey: String,                            // 必填：代表渲染输入的稳定字符串
    backgroundColor: Int = Color.TRANSPARENT,
    keepOnlyLatest: Boolean = false,             // 生成新图后清同 prefix 旧图
    content: Composable,
): MessageSegment.Image
```

**适合**：内容稳定的场景（命令菜单、状态卡片、用户信息）。

文件名 = `<prefix>-<sha256(cacheKey)>.png`：

- 同 cacheKey → 文件已存在 → **直接复用，不重新渲染、不动文件**
- cacheKey 变化 → 落到新文件名
- `keepOnlyLatest = true` → 生成新图后清同 prefix 下其它 .png（"每个逻辑菜单只保留最新一张"）

```kotlin
val seg = renderer.renderToImageSegmentCached(
    namePrefix = "userinfo",
    cacheKey = "$qq|$nickname|$level|v1",  // 输入变化才会重新渲染
    keepOnlyLatest = true,                  // 用户信息变了，旧图自动删
    content = MenuCard.keyValue(
        title = "用户信息",
        rows = listOf("QQ" to "$qq", "等级" to "$level"),
    ),
)
```

#### cacheKey 怎么写

把所有影响图片的输入拼成字符串，**字段间用 `\u0000` 分隔避免歧义**（"a|b" 和 "a", "|b" 哈希一致）：

```kotlin
val cacheKey = buildString {
    append("userinfo").append('\u0000')
    append(qq).append('\u0000')
    append(nickname).append('\u0000')
    append(level).append('\u0000')
    append("v1")  // 改这个版本号能强制刷新所有缓存
}
```

#### `keepOnlyLatest` 注意事项

清理是按 `namePrefix` 维度的——**同一 prefix 下永远只保留最新一张**。所以：

- 想"每个用户/每个命令各保留一张"：`namePrefix` 必须包含区分维度（如 `userinfo-${qq}`）
- 不同 prefix 互不影响

**反例**：所有用户都用 `namePrefix = "userinfo"` + `keepOnlyLatest = true` → 后渲染的会清掉前面用户的图，每次只剩一张。

**正例**：`namePrefix = "userinfo-${qq}"` + `keepOnlyLatest = true` → 每个用户一张，自己更新会自动覆盖。

## 4. 内置模板：MenuCard

`MenuCard` 提供三个开箱可用的模板，深色主题。返回 `Composable`，传给 `renderer.renderToImageSegment*` 即可。

### 4.1 `MenuCard.menu` 命令菜单

```kotlin
MenuCard.menu(
    title: String,                  // 主标题
    items: List<MenuItem>,          // 命令项列表
    subtitle: String? = null,       // 副标题（如"前缀 / 或 #"）
    width: Float = 560f,
    theme: Theme = Theme.DARK,
)

data class MenuItem(
    val command: String,            // 命令字符串（含 / 前缀和别名）
    val description: String,        // 描述
)
```

```kotlin
val seg = renderer.renderToImageSegmentCached(
    namePrefix = "menu",
    cacheKey = "menu-v1",
    keepOnlyLatest = true,
    content = MenuCard.menu(
        title = "命令菜单",
        subtitle = "前缀 / 或 #",
        items = listOf(
            MenuCard.MenuItem("/help (帮助)", "查看可用命令"),
            MenuCard.MenuItem("/draw (画图)", "AI 绘图"),
        ),
    ),
)
```

### 4.2 `MenuCard.keyValue` 状态卡片

```kotlin
MenuCard.keyValue(
    title: String,
    rows: List<Pair<String, String>>,  // (字段名, 值)
    width: Float = 520f,
    theme: Theme = Theme.DARK,
)
```

```kotlin
content = MenuCard.keyValue(
    title = "运行状态",
    rows = listOf(
        "版本" to "1.2.0",
        "运行时长" to "3 天 12 小时",
        "已连接群" to "8",
    ),
)
```

### 4.3 `MenuCard.codeBlock` 代码块

```kotlin
MenuCard.codeBlock(
    title: String,
    body: String,                   // 多行预格式化文本
    width: Float = 560f,
    theme: Theme = Theme.DARK,
)
```

适合命令子树、ASCII 树形结构、SQL 输出等"保持原样换行"的内容。

### 4.4 `MenuCard.markdown` Markdown 卡片（Tavolo 2.10.0+）

```kotlin
MenuCard.markdown(
    text: String,                   // CommonMark / GFM 源文本
    width: Float = 640f,
    theme: Theme = Theme.DARK,
)
```

会**解析结构再排版**，不是把文字原样画：

- 标题 / 有序无序列表 / 引用 / 脚注；
- **GFM 表格**（自动列宽）、任务列表（`- [x]` / `- [ ]`）；
- 代码块（JVM 语法高亮，依赖 Tavolo 的 `MarkdownCodeHighlighter`）；
- 静态 HTML 子集（由 CommonMark 解析，不要指望完整 HTML 语义）。

与 [4.3 `codeBlock`](image-rendering.md#43-menucardcodeblock-代码块) 的选择：要"格式好看"用本模板（日报、公告、文档摘要），
要"一字不差保留空格与换行"用 `codeBlock`。

> 复杂页面、Mermaid、LaTeX 官方不支持——外部渲染成图片后再用 `MenuSegment`/`Image` 段插入。

### 4.5 `MenuCard.commandTree` 命令树菜单（结构化）

为命令子菜单设计，比 [codeBlock] 提供更清晰的视觉层级：标题 + 全局选项区 +
每个子命令独立的 surface 卡片。框架 `/help` 在「直接发 `/<命令名>` 触发的子菜单」
路径下用的就是它。

```kotlin
MenuCard.commandTree(
    title: String,                  // 命令路径，如 "/xi"
    items: List<CommandTreeItem>,   // 子命令列表
    subtitle: String? = null,       // 路径描述
    flags: List<FlagOption> = emptyList(),  // 当前节点声明的 flag
    width: Float = 600f,
    theme: Theme = Theme.DARK,
)

data class CommandTreeItem(
    val label: String,                          // 显示名，如 "allow <target>"
    val aliases: List<String> = emptyList(),
    val description: String? = null,
    val flags: List<FlagOption> = emptyList(),  // 子命令专属 flag
)

data class FlagOption(
    val name: String,                           // "g" / "f"，不含 - 前缀
    val valueLabel: String?,                    // "<群号>"；boolean flag 为 null
    val description: String,
)
```

flag 的 name / valueLabel / description 三段分开传，渲染器用 `Modifier.padding`
精确控制间距——避免拼字符串时被字体 trim 或挤压。`flags = emptyList()` 时
「全局选项」整个分区不渲染（自适应留白）。

### 4.6 自定义配色

```kotlin
val theme = MenuCard.Theme(
    background = Color.makeRGB(30, 35, 45),
    surface = Color.makeRGB(40, 50, 65),
    title = Color.WHITE,
    subtitle = Color.makeRGB(160, 170, 190),
    itemKey = Color.makeRGB(120, 200, 255),
    itemValue = Color.makeRGB(220, 226, 235),
    divider = Color.makeRGB(60, 70, 85),
    accent = Color.makeRGB(48, 200, 130),
)
MenuCard.menu(title = "...", items = ..., theme = theme)
```

`MenuCard.Theme.DARK` 是默认值。

## 5. 自定义布局：Tavolo Compose DSL
需要超出模板的灵活布局时，直接用 Tavolo 的 Compose DSL：

```kotlin
import top.e404.tavolo.draw.compose.*
import org.jetbrains.skia.Color
import top.zoyn.xkbot.image.FontProvider

val seg = renderer.renderToImageSegment(
    namePrefix = "welcome",
    content = {
        column(
            modifier = Modifier
                .sizeIn(minWidth = 600f, maxWidth = 600f)
                .clip(Shape.RoundedRect(20f))
                .background(Color.makeRGB(40, 50, 80))
                .padding(40f),
        ) {
            text(
                "欢迎",
                fontSize = 48f,
                textColor = Color.WHITE,
                fontFamily = FontProvider.defaultFamily,
            )
            row(modifier = Modifier.padding(top = 20f)) {
                text("感谢使用 ", fontSize = 22f, textColor = Color.makeRGB(180, 200, 220))
                text("XkBot", fontSize = 22f, textColor = Color.makeRGB(120, 200, 255))
            }
        }
    },
)
```

常用组件：
- `column / row / box`：布局容器
- `text(...)`：文字（可指定 fontSize / textColor / fontFamily）
- `image(image: Image, ...)`：嵌入位图
- `svg(svgString, ...)`：SVG
- `table / tableRow / cell`：表格

常用 Modifier：
- `.padding(all=)` / `.padding(horizontal=, vertical=)` / `.padding(top=, ...)`
- `.background(color)` / `.clip(Shape.RoundedRect(radius))`
- `.size(w, h)` / `.size(all)` / `.sizeIn(minWidth=, maxWidth=, ...)`
- `.border(...)`、`.shadow(...)`

完整 API 见 [Tavolo 仓库](https://github.com/4o4E/Tavolo)。

`fontFamily = FontProvider.defaultFamily` 让文字走插件配置的中文字体，省去手动传字体名。

## 6. 发图（与文字混合）

```kotlin
import top.zoyn.xkbot.api.message.message
import top.zoyn.xkbot.api.message.Message

// 纯图片
ctx.source.reply(Message(listOf(seg)))

// 图文混排
ctx.source.reply(message {
    text("这是你的卡片：\n")
    segment(seg)
    text("\n用 /help 查看更多")
})

// 引用 + 图
ctx.source.reply(message {
    reply(messageId)        // 引用原消息
    text("生成结果：\n")
    segment(seg)
})
```

## 7. 字节直接拿（不写文件）

少数场景需要 PNG 字节而非 Image 段（如发给 Web 控制台、写到自定义路径）：

```kotlin
val pngBytes: ByteArray = renderer.renderToPng(
    backgroundColor = Color.TRANSPARENT,
    content = MenuCard.menu(...),
)
```

## 8. 性能与并发

- **渲染调度**：`ImageRenderer` 内部用单线程 dispatcher（命名 `xkbot-image-render`）。Skia Surface/Canvas 非线程安全，单线程串行最稳。
- **渲染开销**：典型菜单（~10 项）单张约 30-100ms，含字体加载首次稍慢（~200ms）。
- **缓存命中**：`renderToImageSegmentCached` 命中缓存时只做一次 `Files.exists`，毫秒级返回。
- **多个插件共享渲染线程？** 不共享。每个 `ImageRenderer` 实例自带渲染线程，多插件实例化各自一份（开销可接受）。要全局复用得通过 service 注册 + 注入，正常用例不需要。

## 9. 同机部署优化（base64 vs 文件路径）

`MessageSegment.Image.file` 字段在 OneBot v11 协议下有两种载体：

- `base64://<base64编码>`：网络传输方便，bot 和 OneBot 实现可不同机
- `/abs/path/to/image.png` / `file:///abs/path/...`：**本机绝对路径**，OneBot 实现直接读文件，**省去 base64 编解码开销**

`renderToImageSegment*` 默认返回**本地绝对路径**形式（`MessageSegment.Image(file = "/abs/path/...png")`），适合 bot 与 OneBot 同机部署（NapCat / LLOneBot / go-cqhttp 都支持）。

如果你的 bot 和 OneBot 不在同一机器，框架不会自动转 base64，你需要：
1. 自己读文件 + 编码：`"base64://" + Base64.encode(Files.readAllBytes(file))`
2. 或部署一个 HTTP 文件服务，把 file 改成 url

## 10. 故障排查

### 渲染中文方块

服务器没字体。按 §1.2 部署字体。验证：
```bash
ls /home/<user>/xkbot/data/font/  # 看有没有 ttf/otf
```

### 渲染抛 HeadlessException

`-Djava.awt.headless=true` 没生效（早期某个 AWT 类已加载）。确认 ImageRenderer 在插件 `onLoad`/`onEnable` 早期创建，不在 init 块或 static 初始化里被触发。

### `data/rendered/` 文件越来越多

调用方用了 `renderToImageSegment`（不缓存）或没设 `keepOnlyLatest`。改用 `renderToImageSegmentCached(..., keepOnlyLatest = true)`，并保证 `namePrefix` 含区分维度（详见 §3.2）。

### 同 cacheKey 但每次都重新渲染

确认 `cacheKey` 真的稳定——常见错误：
- 拼接了 `System.currentTimeMillis()`
- 拼接了未排序的 `Map`（迭代顺序可能变）
- 字段间没用分隔符（"a"+"b" 和 "ab" 哈希一致）

正确做法：所有字段间用 `\u0000` 分隔，集合先 `sortedBy`。

### 想强制刷新所有缓存

最简单：在 cacheKey 末尾拼一个手动维护的版本号字符串：
```kotlin
val cacheKey = "...\u0000v2"  // 上线新版本时改成 v3
```

或者删除整个输出目录（重启不必要，下次渲染会重新生成）。

## 11. 完整插件示例

```kotlin
package com.example.demo

import org.jetbrains.skia.Color
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.message
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import top.zoyn.xkbot.image.ImageRenderer
import top.zoyn.xkbot.image.MenuCard

public class DemoImagePlugin : XkBotPlugin() {
    private lateinit var renderer: ImageRenderer

    override suspend fun onLoad() {
        renderer = ImageRenderer(dataDir.resolve("rendered"))
    }

    override suspend fun onEnable() {
        // 状态卡片：每次渲染输入相同 → 命中缓存复用
        commands("status") {
            description("查看 bot 状态")
            executes { ctx ->
                val seg = renderer.renderToImageSegmentCached(
                    namePrefix = "status",
                    cacheKey = "status\u0000v1",
                    keepOnlyLatest = true,
                    content = MenuCard.keyValue(
                        title = "运行状态",
                        rows = listOf(
                            "版本" to "1.2.0",
                            "Java" to System.getProperty("java.version"),
                        ),
                    ),
                )
                ctx.source.reply(message {
                    text("当前状态：\n")
                    segment(seg)
                })
                SINGLE_SUCCESS
            }
        }

        // 用户卡片：cacheKey 含用户维度 + namePrefix 含 QQ → 每个用户一张
        commands("mycard") {
            description("查看自己的卡片")
            executes { ctx ->
                val source = ctx.source as? top.zoyn.xkbot.api.command.MessageCommandSource
                    ?: return@executes 0
                val qq = source.sender.qq
                val nick = source.sender.nickname
                val seg = renderer.renderToImageSegmentCached(
                    namePrefix = "mycard-$qq",
                    cacheKey = "mycard\u0000$qq\u0000$nick\u0000v1",
                    keepOnlyLatest = true,
                    content = MenuCard.keyValue(
                        title = "我的名片",
                        rows = listOf(
                            "QQ" to "$qq",
                            "昵称" to nick.orEmpty(),
                        ),
                    ),
                )
                ctx.source.reply(Message(listOf(seg)))
                SINGLE_SUCCESS
            }
        }
    }

    override suspend fun onDisable() {
        renderer.close()
    }
}
```

## 12. API 索引

```
top.zoyn.xkbot.image
├─ ImageRenderer(outputDir: Path) : AutoCloseable
│   ├─ suspend fun renderToPng(backgroundColor, content): ByteArray
│   ├─ suspend fun renderToImageSegment(namePrefix, backgroundColor, content): MessageSegment.Image
│   ├─ suspend fun renderToImageSegmentCached(namePrefix, cacheKey, backgroundColor, keepOnlyLatest, content): MessageSegment.Image
│   └─ override fun close()
│
├─ FontProvider (object)
│   ├─ var fontDir: File         // 字体扫描目录，默认 data/font
│   ├─ var defaultFamily: String?
│   ├─ fun configure(dir: File)  // 必须在 ensureRegistered 之前
│   └─ fun ensureRegistered()    // 幂等
│
└─ MenuCard (object)
    ├─ data class Theme(background, surface, title, subtitle, itemKey, itemValue, divider, accent)
    │   └─ companion object { val DARK }
    ├─ data class MenuItem(command, description)
    ├─ data class CommandTreeItem(label, aliases, description, flags)
    ├─ data class FlagOption(name, valueLabel, description)
    ├─ fun menu(title, items, subtitle, width, theme): Composable
    ├─ fun keyValue(title, rows, width, theme): Composable
    ├─ fun codeBlock(title, body, width, theme): Composable
    ├─ fun markdown(text, width, theme): Composable          // Tavolo 2.10.0+：CommonMark/GFM
    └─ fun commandTree(title, items, subtitle, flags, width, theme): Composable

top.zoyn.xkbot.api.command (image-render 实现接口)
├─ interface MenuRenderer
│   ├─ suspend fun renderOverview(title, entries): MessageSegment.Image?
│   ├─ suspend fun renderTree(title, treeText): MessageSegment.Image?       // 旧接口，保留兼容
│   └─ suspend fun renderCommandTree(title, items, subtitle, flags): MessageSegment.Image?  // 新接口，结构化
├─ data class MenuEntry(command, aliases, description, flags)
├─ data class CommandTreeEntry(label, aliases, description, flags)
└─ data class MenuFlag(name, valueLabel, description)
```

## 13. 框架自带：/help 图片菜单

XkBot 内置的 `/help` 命令支持图/文切换，无需插件参与。

`application.conf`：
```hocon
help {
  render = "image"   # 默认 "text"，改成 "image" 后 /help 总览发图；用户直接发 /<命令名> 触发的子菜单也发图
}
```

技术细节：app 层装配 `TavoloMenuRenderer`，注入 `BrigadierCommandRegistry` 的 `menuRenderer` 参数。渲染失败（缺字体异常等）自动回退文字。

如果你想自己实现 `MenuRenderer`（不同视觉风格），实现 `top.zoyn.xkbot.api.command.MenuRenderer` 接口、在 app 层替换默认实现即可。

---

**版本**：1.2.0
**模块**：`core:image-render`
**依赖**：`top.e404.tavolo:tavolo-graphics:2.6.0` + Skiko 0.9.30（Apache-2.0）
