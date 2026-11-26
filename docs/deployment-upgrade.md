# 部署与升级

适用：把 XkBot 从旧版本更新到 **1.4.0**，或在服务器上首次部署。

一句话原则：**框架 jar 必须整目录替换，不能按需挑单个 jar。**
所有模块同版本号（`xkbot-*-1.4.0.jar`），挑错一个就会启动失败，而且报错点往往不是根因。

---

## 1. 目录结构

```
xkbot/
├── xkbot-bootstrap-1.4.0.jar      # 启动器：下载外部依赖 + 扫描 framework/ 组类加载器
├── framework/                     # 框架自身全部模块 jar（当前 25 个：框架模块）
├── libs/                          # 外部依赖（bootstrap 按 libs.json 自动下载，勿手动改）
├── plugins/                       # 你的插件 jar
├── data/                          # ★ 运行期数据：bot-profiles.json、H2 数据库文件
├── logs/                          # 日志（chat.log 等）
└── run-xkbot.cmd / .sh            # 启动脚本
```

`framework/` 里的 jar 不需要注册——`Main.java` 的 `collectFrameworkJars` 会扫描该目录并把所有 jar 加入
parent-last 的隔离类加载器。

---

## 2. 升级步骤（1.3.x → 1.4.0）

```bash
# ① 停服
# ② 备份（framework 与 bootstrap 都要）
cd /path/to/xkbot
mv framework framework.bak.$(date +%F_%H%M)
mv xkbot-bootstrap-1.2.0.jar xkbot-bootstrap-1.2.0.jar.bak

# ③ 覆盖
cp -r /本地/build/runtime/framework .
cp /本地/build/runtime/xkbot-bootstrap-1.4.0.jar .

# ④ 清理历史残留（关键，见 §3）
ls framework | grep -E 'okhttp|okio'      # 若有输出，把它们移出 framework/
ls framework | grep '1\.2\.0'             # 若有输出，说明旧 jar 没清干净，移出

# ⑤ 启动并核对（见 §5）
```

**绝对不要覆盖**：`data/`（含 `bot-profiles.json` 与 H2 数据库）、`libs/`、`plugins/`、`logs/`。

### 也要更新的地方

| 项 | 说明 |
|---|---|
| `application.conf` | **可以不改**：`history {}` 等新块在代码里有默认值。想改保留期等再加 |
| 插件 pom/gradle | 只有想用 `context.history` / `webUi` 的插件才需要把 `plugin-api` 升到 `1.4.0` 并重编；老插件 jar 不用动 |
| mavenLocal | 框架侧：`./gradlew :api:plugin-api:publishToMavenLocal` 等（9 个 api 模块 + image-render） |

---

## 3. 三个必踩的坑

### 3.1 jar 版本混搭（skew）

**症状**（真实案例）：

```
java.lang.NoSuchMethodError: 'top.zoyn.xkbot.config.HistoryConfig
    top.zoyn.xkbot.config.XkBotConfig.getHistory()'
    at top.zoyn.xkbot.app.BootstrapMain$Runtime.start(BootstrapMain.kt:310)
```

新的 `xkbot-app` 调用了新方法，服务器上的 `xkbot-config-impl` 还是旧 jar。
**这不是代码 bug**，是只替换了部分 jar。同类症状还有：

| 报错 | 缺的是哪个 jar |
|---|---|
| `NoSuchMethodError: XkBotConfig.getHistory()` | `xkbot-config-impl` |
| `NoSuchMethodError: PluginContext.getHistory()` | `xkbot-plugin-api` |
| `NoClassDefFoundError: MessageSendObserver` / `SentMessage` | `xkbot-core-api` |
| `NoClassDefFoundError: HistoryRuntime` / `CoverageKind` | `xkbot-history-impl` / `xkbot-history-api` |
| `NoSuchMethodError` 在适配器构造器（参数不匹配） | `xkbot-protocol-onebot11` / `xkbot-protocol-qqbot` |
| `NoClassDefFoundError: top/zoyn/xkbot/api/web/WebUi` | `xkbot-web-api` |
| `NoClassDefFoundError: okhttp3/internal/http2/StreamResetException` | `framework/` 里残留旧 `okhttp/okio` jar |

**为什么 1.3.1 之后好一些**：版本号变了，`ls framework | grep 1.2.0` 能一眼看出漏换。

### 3.2 非 H2 数据库会直接启动失败

聊天历史首版只支持 H2。`history.enabled` 默认 `true`，若 `database.driver` 不是 `h2`：

```
IllegalStateException: 聊天记录功能当前仅支持 H2 数据库，检测到 driver=mysql。
请改用 H2，或在 history.enabled=false 时关闭该功能。
```

MySQL / PostgreSQL 部署请先在 `application.conf` 里设：

```hocon
history { enabled = false }
```

这是**明确报错、不静默降级**的设计选择。

### 3.3 `framework/` 里残留旧文件

Gradle 的 `Copy` 不会删除目标目录里多余的文件。所以：
- 旧版本删掉的依赖（如被排除的 `okhttp-*.jar` / `okio-*.jar`）会残留并造成包名撕裂；
- 旧版本号的 jar（`xkbot-*-1.2.0.jar`）会和新 jar 同时存在，父加载器抓哪个算哪个。

`framework/` 里应只有 `xkbot-*-1.4.0.jar`，共 25 个文件。

> 从 1.3.x 或更早版本升级时注意：LuckPerms 已在 1.4.0 移除，`framework/` 里旧的
> `luckperms-*.jar` 与 `xkbot-permission-luckperms-*.jar` 必须手动删掉，否则会被父加载器
> 扫到并留在 classpath 上。旧版 `data/` 里的 LuckPerms 存储目录（`data/luckperms/`）也可以一并删除；
> 旧版 `logs/luckperms.log` 同理。

> **`config.conf` 里残留的 `luckperms { storage-method = ... }` 段**不影响启动：`XkBotConfig` 已无该字段，
> Hoplite 未开 strict 模式，未声明的段被静默忽略；1.3.1+ 的「自动补齐缺失键」也不会把它加回来。
> 可以整段删掉（推荐，少一处误导），留着不报错。真正必须改的是 `permission.provider`——
> 写 `luckperms` 仍能启动，但会 WARN 并强制按 `xkperm` 处理。

---

## 4. 首次启动会做什么

1. 读 `META-INF/xkbot/libs.json`，按清单把外部依赖下载到 `libs/`（已存在则校验 SHA-256）；
2. 扫描 `framework/`，把所有 jar 加入隔离类加载器；
3. 初始化数据库：**历史模块用自己独立的 Flyway location**（`db/migration/history/h2`，迁移历史表
   `xkbot_history_schema_history`），自动建三张表：
   `xkbot_history_messages`、`xkbot_history_scopes`、`xkbot_history_gaps`；
   与 QQ 官方 Bot 的 `qqbot_id_map`（Exposed 建表 + `DatabaseMetaData` 补列）互不干扰。

---

## 5. 启动后核对清单

```
从 …/framework 加载 25 个框架 jar
XkBot bootstrap 启动 frameworkVersion=1.4.0 javaTarget=21
聊天记录服务已启动：保留 30 天（墓碑 90 天）、总量上限 2000000、队列 10000
已开启采集的会话数：0
```

- 第二行版本必须是 `1.4.0`；
- `已开启采集的会话数：0` 会附一条 WARN，属正常（默认不采集任何会话）；
- 控制台 `/history status` → `collecting=false`、`coverage.kind=FULL`（开启后才采集）；
- `/history enable all` 后再 `/history status` → `collecting=true`；
- 数据库里应出现三张 `xkbot_history_*` 表。

---

## 6. 回滚

```bash
mv framework framework.failed && mv framework.bak.<时间戳> framework
mv xkbot-bootstrap-1.4.0.jar xkbot-bootstrap-1.4.0.jar.bak
mv xkbot-bootstrap-1.3.1.jar.bak xkbot-bootstrap-1.3.1.jar
```

注意：1.3.1 建的三张历史表在回滚后**留着无害**（旧版本不认识它们，也不会读写）；
如果确实要清掉，先备份 `data/` 再手工删表。

---

## 7. 只想最小替换？（不推荐）

1.3.1 相对 1.2.0 的运行时变化至少涉及这些 jar：

`xkbot-app`、`xkbot-plugin-api`、`xkbot-core-api`、`xkbot-config-impl`、
`xkbot-history-api`（新增）、`xkbot-history-impl`（新增）、
`xkbot-protocol-onebot11`、`xkbot-protocol-qqbot`

只要漏一个就可能启动失败，而且报错行不一定是根因（见 §3.1）。所以：**整目录替换**。
