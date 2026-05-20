# LuckPerms 接入指南

XkBot 通过 git submodule + 本机 Maven 发布的方式嵌入 LuckPerms（LP）源码。LP 5.x
不向公开 maven 仓库发布 `luckperms-common`，因此采用：

1. submodule 把 `lucko/LuckPerms` 仓库挂在 `vendor/luckperms-upstream/`，pin 到 `v5.5` tag。
2. 一次性脚本调用 LP 自带 gradle wrapper，配合 init script 把 `:api` / `:common` /
   `:common:loader-utils` 三个子项目通过 `publishToMavenLocal` 发到本机 `~/.m2`。
3. XkBot 主仓 `settings.gradle.kts` 加 `mavenLocal { content { includeGroup("net.luckperms") / includeGroup("me.lucko.luckperms") } }`，
   按 maven 坐标消费这三个产物。

主仓中**没有** LP 源码副本，只有 submodule 引用 + 注入脚本。

## 首次 onboard

需要：JDK 21、git、PowerShell 或 cmd（Windows）/ bash（Linux/macOS）。

### Windows

```cmd
git submodule update --init
scripts\setup-luckperms.cmd
```

### Linux / macOS

```bash
git submodule update --init
bash scripts/setup-luckperms.sh
```

脚本完成时会打印：

```
[setup-luckperms] done. Published artifacts:
  net.luckperms:api:5.5
  me.lucko.luckperms:common:5.5-SNAPSHOT
  me.lucko.luckperms:common-loader-utils:5.5-SNAPSHOT
```

之后主仓的 `./gradlew build` 即可正常使用。

## build/runtime 集成（M8-A 起）

`./gradlew assembleRuntime` 会从 `~/.m2` 把 `me.lucko.luckperms:common:5.5-SNAPSHOT`、`net.luckperms:api:5.5` 与它们的 18 个 compile-scope 传递依赖（Adventure × 8 / Guava 19 / Gson 2.7 / OkHttp / Okio / byte-buddy / Caffeine 2.9 / Configurate × 4 / event-api / checker-qual）一并复制到 `build/runtime/framework/`。原因：LP `Dependency` 枚举静态初始化引用了 `ImmutableList`（Guava），不能仅靠 LP common.jar + LP api.jar 起步；那 18 个 compile-scope 必须与 LP common 同处一个 ClassLoader。

完整启动验收：

```
$ cd build/runtime
$ java -jar xkbot-bootstrap-*.jar --config config.conf
...
[INFO] DefaultPermissionManager 切换权限 provider: noop -> luckperms
[INFO] luckperms 正在解析 LuckPerms 传递依赖到 data\luckperms\libs（首次启动需要 30-60 秒）...
[INFO] luckperms LuckPerms API registered on xkbot platform
[INFO] luckperms Successfully enabled. (took 406ms)
[INFO] luckperms LuckPerms runtime attached (stage 6b-3: 36 个 jar/root 已挂入 lp-CL)
[INFO] luckperms LuckPerms 事件桥接已启动（NodeAdd/Remove/Clear → framework EventBus）
[INFO] BootstrapMain LuckPerms /lp 命令已注册到 framework dispatcher
[INFO] BootstrapMain XkBot 启动完成
```

如果 `~/.m2` 没有 LP jar（用户没跑过 `setup-luckperms`），`:permission-luckperms:compileKotlin` 会先因 `compileOnly` 解析失败而 fail；这是预期，不必走 lenient warning 路径。

`run-xkbot.cmd` / `.sh` 启动前会自检 `framework/common-*.jar` 是否存在，缺失时打提示但**不**阻断启动（用户可能就是想跑 noop 模式）。`BootstrapMain` 在 LP 激活失败 → noop 回退时会附一条引导日志，告诉用户跑 `setup-luckperms`。

### Caffeine 版本冲突

LP 期望 Caffeine 2.9.0，framework 自己用 3.2.0。两者同处 IsolatedClassLoader 时按 URL 顺序选——bootstrap 加载 `libs/` 在前、`framework/` 在后，所以 framework 的 3.2.0 优先生效。多数情况下 LP 用的 Caffeine API（CacheBuilder / LoadingCache）在 2.9 → 3.2 间稳定兼容，自用场景能跑。完整 lp-CL 隔离（让 LP 用自己的 2.9 副本）留待 1.0.0-RC（PLAN §11.4 A2 阶段）。

## 涉及文件

| 路径 | 作用 |
|---|---|
| `.gitmodules` | 声明 `vendor/luckperms-upstream` submodule |
| `vendor/luckperms-upstream/` | LP 上游仓库（pin v5.5） |
| `scripts/luckperms-publish.init.gradle` | Gradle init script，注入 publishing publication 到 LP 三个子项目；同时通过 resolutionStrategy 把 `net.luckperms:rest-api-java-client:0.1-SNAPSHOT` 替换为已发布的 `0.1`（v5.5 build.gradle 引了一个未公开发布的 SNAPSHOT） |
| `scripts/setup-luckperms.sh` / `.cmd` | onboard 包装；调用 LP wrapper + init script + `publishToMavenLocal` |
| `settings.gradle.kts` | `mavenLocal` 限定 `net.luckperms` 与 `me.lucko.luckperms` |
| `gradle/libs.versions.toml` | 三个 LP 坐标版本与 module 声明 |
| `permission-luckperms/build.gradle.kts` | `compileOnly` + `testImplementation` 三个 LP 坐标 |

## LP 升级流程

1. 进 submodule 切到新 tag：
   ```bash
   cd vendor/luckperms-upstream
   git fetch --tags
   git checkout tags/v<NEW>
   ```
2. 回主仓更新 submodule 指针：
   ```bash
   git add vendor/luckperms-upstream
   ```
3. 同步更新 `scripts/setup-luckperms.sh` / `.cmd` 中的 `PINNED_REF`，以及
   `gradle/libs.versions.toml` 的 `luckperms-api` / `luckperms-common` 版本号
   （注意 LP `:api` 子项目的 version 与 root 不一致，需分别确认）。
4. 重跑 `scripts\setup-luckperms.cmd`（Windows）或 `bash scripts/setup-luckperms.sh`（Unix）
   重新发布到 `~/.m2`。
5. 跑 `./gradlew :permission-luckperms:build` 验证 LP 接口签名变化是否影响
   `BotLuckPermsBootstrap` 等适配类，必要时跟随调整。

## 常见问题

### `:bukkit / :fabric / :forge` 配置阶段网络失败

setup 脚本已加 `--configure-on-demand`，仅配置请求的子项目（`:api` / `:common` /
`:common:loader-utils`）及它们依赖的项目，跳过 `:bukkit` / fabric-loom 等无关
plugin。如仍触发，请检查是否在脚本之外手工跑 `./gradlew build` 而忽略了
`--configure-on-demand`。

### `Could not find net.luckperms:rest-api-java-client:0.1-SNAPSHOT`

LP v5.5 的 `common/build.gradle` 在主 dependencies 中 `compileOnly` 引了一个未在
公开 maven 仓库发布的 SNAPSHOT。`scripts/luckperms-publish.init.gradle` 中通过
`resolutionStrategy.eachDependency` 把它替换为已发布的 `0.1`。此修复仅作用于
init script 注入的范围，不修改 submodule 内的 LP 源码。

### `~/.m2` 路径

Windows 下脚本依赖 Gradle 默认行为把 `mavenLocal` 写到 `%USERPROFILE%\.m2\repository`。
若已通过 `M2_HOME` 或 `~/.m2/settings.xml localRepository` 改变路径，请确认
XkBot 主仓的 Gradle 也读得到同一路径。

## 阶段进度

- **阶段 1（M6a）当前**：仅 vendor `BotLuckPermsBootstrap` 等 Bootstrap 接口骨架；
  `LuckPermsPermissionProvider.start()` 仅实例化 bootstrap，**不**触发 LP
  plugin 的 load / enable，因此权限检查（[`PermissionProvider.check`]）仍返回
  UNDEFINED。生产环境请暂时切到 `permission.provider = noop`。
- **阶段 6b（M6b）待办**：完整启用 LP plugin，桥接 `/lp` 命令、ContextCalculator、
  SenderFactory 等。届时 `BotClassPathAppender` 内部 `URLClassLoader` 需要替换为
  IsolatedClassLoader（parent-last 隔离），`Platform.Type` 是否新增 BOT 枚举
  视上游接受度而定。

## 参考

- 上游：https://github.com/lucko/LuckPerms（MIT License）
- LP-Mirai（同类思路：LP submodule + composite build）：
  https://github.com/Karlatemp/LuckPerms-Mirai
