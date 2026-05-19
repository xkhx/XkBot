package top.zoyn.xkbot.permission.luckperms.lp

import me.lucko.luckperms.common.api.LuckPermsApiProvider
import me.lucko.luckperms.common.calculator.CalculatorFactory
import me.lucko.luckperms.common.config.generic.adapter.ConfigurationAdapter
import me.lucko.luckperms.common.dependencies.Dependency
import me.lucko.luckperms.common.event.AbstractEventBus
import me.lucko.luckperms.common.messaging.MessagingFactory
import me.lucko.luckperms.common.model.User
import me.lucko.luckperms.common.model.manager.group.StandardGroupManager
import me.lucko.luckperms.common.model.manager.track.StandardTrackManager
import me.lucko.luckperms.common.model.manager.user.StandardUserManager
import me.lucko.luckperms.common.plugin.AbstractLuckPermsPlugin
import me.lucko.luckperms.common.plugin.util.AbstractConnectionListener
import me.lucko.luckperms.common.sender.Sender
import net.luckperms.api.LuckPerms
import net.luckperms.api.context.ImmutableContextSet
import net.luckperms.api.query.QueryOptions
import top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotCalculatorFactory
import top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotCommandManager
import top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotConfigAdapter
import top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotContextManager
import top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotDummyConnectionListener
import top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotEventBus
import top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotMessagingFactory
import top.zoyn.xkbot.permission.luckperms.lp.lpstub.BotSenderFactory
import java.util.EnumSet
import java.util.Optional
import java.util.UUID
import java.util.stream.Stream

/**
 * XkBot 的 [AbstractLuckPermsPlugin] 实现。
 *
 * **类加载约束**：本类必须由 lp-CL 加载。框架侧通过 [top.zoyn.xkbot.permission.luckperms.LuckPermsRuntime]
 * 反射创建实例并调用三个 facade（`loadAndEnable` / `shutdown` / `checkPermission`）。
 * 三个 facade 的入参/返回值都是可跨 CL 共享的"值类型"（基本类型 / String / UUID / Map），
 * 不漏 LP 内部类型到 framework-CL。
 *
 * 阶段进度：
 * - **B-1（当前）**：abstract 方法全部填齐，但 [loadAndEnable] **不**触发 plugin.load/enable，
 *   [checkPermission] 直接返回 "UNDEFINED"。仅验证 lp-CL 上的反射创建可通过。
 * - **B-2（后续）**：[loadAndEnable] 调 `super.load(); super.enable();` 真正启动 LP。
 * - **B-3（后续）**：[checkPermission] 桥接到 LP `UserManager.loadUser` + `getCachedData`。
 */
internal class BotLuckPermsPlugin(private val bootstrap: BotLuckPermsBootstrap) : AbstractLuckPermsPlugin() {

    private lateinit var senderFactory: BotSenderFactory
    private lateinit var connectionListener: BotDummyConnectionListener
    private lateinit var commandManager: BotCommandManager
    private lateinit var userManager: StandardUserManager
    private lateinit var groupManager: StandardGroupManager
    private lateinit var trackManager: StandardTrackManager
    private lateinit var contextManager: BotContextManager

    override fun getBootstrap(): BotLuckPermsBootstrap = bootstrap

    /**
     * 与 LP standalone 一致：去 ADVENTURE，加 CONFIGURATE_* / SNAKEYAML（YAML 配置文件需要）。
     * 这些 dep 在 M6b-2-A 已下载到 `data/luckperms/libs/`，DependencyManagerImpl 走 SHA-256
     * 缓存秒级返回。
     */
    override fun getGlobalDependencies(): MutableSet<Dependency> {
        val deps: MutableSet<Dependency> = EnumSet.copyOf(super.getGlobalDependencies())
        deps.remove(Dependency.ADVENTURE)
        deps.add(Dependency.CONFIGURATE_CORE)
        deps.add(Dependency.CONFIGURATE_YAML)
        deps.add(Dependency.SNAKEYAML)
        return deps
    }

    // -- AbstractLuckPermsPlugin 12 个 protected abstract --

    override fun setupSenderFactory() {
        senderFactory = BotSenderFactory(this)
    }

    override fun provideConfigurationAdapter(): ConfigurationAdapter =
        BotConfigAdapter(this, resolveConfig("config.yml"))

    override fun registerPlatformListeners() {
        connectionListener = BotDummyConnectionListener(this)
    }

    override fun provideMessagingFactory(): MessagingFactory<*> = BotMessagingFactory(this)

    override fun registerCommands() {
        commandManager = BotCommandManager(this)
        // M6b-4：把 commandManager 注册到框架命令系统。本阶段仅创建。
    }

    override fun setupManagers() {
        userManager = StandardUserManager(this)
        groupManager = StandardGroupManager(this)
        trackManager = StandardTrackManager(this)
    }

    override fun provideCalculatorFactory(): CalculatorFactory = BotCalculatorFactory(this)

    override fun setupContextManager() {
        contextManager = BotContextManager(this)
    }

    override fun setupPlatformHooks() {
        // 无平台特定钩子；QQ Bot 没有"玩家上下线"事件需要桥到 LP。
    }

    override fun provideEventBus(apiProvider: LuckPermsApiProvider): AbstractEventBus<*> =
        BotEventBus(this, apiProvider)

    override fun registerApiOnPlatform(api: LuckPerms) {
        // M6b-4：把 LP API 暴露给框架插件作者。本阶段仅日志登记。
        logger.info("LuckPerms API registered on xkbot platform")
    }

    override fun performFinalSetup() {
        // 无；LP standalone 同此。
    }

    // -- LuckPermsPlugin 9 个 public abstract --

    override fun getQueryOptionsForUser(user: User): Optional<QueryOptions> = Optional.empty()

    override fun getOnlineSenders(): Stream<Sender> = Stream.of(getConsoleSender())

    override fun getConsoleSender(): Sender = senderFactory.wrap(BotConsoleSender.INSTANCE)

    override fun getCommandManager(): BotCommandManager = commandManager

    override fun getConnectionListener(): AbstractConnectionListener = connectionListener

    override fun getUserManager(): StandardUserManager = userManager

    override fun getGroupManager(): StandardGroupManager = groupManager

    override fun getTrackManager(): StandardTrackManager = trackManager

    override fun getContextManager(): BotContextManager = contextManager

    // -- 跨 CL facade（framework-CL 反射调用） --

    /**
     * 启动 LP plugin：依次调用父类 `load()` 与 `enable()`。
     *
     * - `load()`：拉 globalDependencies、加载 translation manager、初始化 permissionRegistry / verboseHandler
     * - `bootstrap.markStarted()`：标记起始时间，给 `enable` 末尾耗时统计用
     * - `enable()`：sender factory / config / storage / messaging / managers / contextManager /
     *   apiProvider / eventDispatcher / sync task。空 H2 数据库 user 表 0 行，立即返回。
     * - 与 LP standalone 的 `LPStandaloneBootstrap.onEnable` 一致，在 finally 里 countDown
     *   `loadLatch` / `enableLatch`：`AbstractLuckPermsPlugin.enable` 自身**不**触碰这两个 latch，
     *   是各 platform bootstrap onEnable 包装层负责的。如果我们不做，外部 `enableLatch.await()`
     *   会永久阻塞。
     *
     * **网络注意**：`watch-files: false` + `auto-install-translations: false` 后无对外网请求；
     * `BytebinClient` 仅持 OkHttpClient + url 字符串、不在 enable 阶段发请求。
     */
    fun loadAndEnable() {
        try {
            load()
        } finally {
            bootstrap.getLoadLatch().countDown()
        }
        bootstrap.markStarted()
        try {
            enable()
        } finally {
            bootstrap.getEnableLatch().countDown()
        }
    }

    /**
     * 关闭 LP plugin：调父类 final `disable()`。
     *
     * `disable()` 内部按序：cancel 调度 → close web editor / verboseHandler / extensions →
     * close messagingService → storage.shutdown → close fileWatcher → unregister api →
     * shutdown executor → close okhttp dispatcher → close LP DependencyManager 内部 IsolatedClassLoader →
     * close bootstrap.classPathAppender。
     *
     * 容错：B-1 阶段 [loadAndEnable] 是 no-op，调用方 [top.zoyn.xkbot.permission.luckperms.LuckPermsRuntime.close]
     * 仍会调本方法。如果 plugin.enable 没跑过，部分字段是 null，`disable()` 会 NPE。
     * 这里 try/catch 防御。
     */
    fun shutdown() {
        runCatching { disable() }
    }

    /**
     * 框架 [top.zoyn.xkbot.permission.luckperms.LuckPermsPermissionProvider.check] 的反射 facade。
     *
     * 行为：
     * 1. `storage.loadUser(uniqueId, null)` 异步加载（阻塞 join）；user 不存在时 LP 创建占位记录。
     * 2. 用 [contexts] 构造 LP `ImmutableContextSet` → `QueryOptions.contextual(...)`。
     * 3. `user.getCachedData().getPermissionData(query).checkPermission(node)` 拿到 LP common
     *    `TristateResult`，再 `.result()` 得到 LP API `Tristate`。
     *
     * 入参 / 返回值都是可跨 CL 共享的"值类型"（`UUID` / `String` / `Map<String,String>`）。
     * 返回 LP API `Tristate.name()`：`"TRUE"` / `"FALSE"` / `"UNDEFINED"`，由调用方按
     * framework `Tristate` 解析。
     */
    fun checkPermission(uniqueId: UUID, node: String, contexts: Map<String, String>): String {
        val user: User = storage.loadUser(uniqueId, null).join()
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val query: QueryOptions = QueryOptions.contextual(ctxBuilder.build())
        // CachedDataManager.getPermissionData(QueryOptions) → CachedPermissionData
        // CachedPermissionData.checkPermission(String) → net.luckperms.api.util.Tristate（无 .result()）
        val tristate = user.cachedData
            .getPermissionData(query)
            .checkPermission(node)
        return tristate.name
    }

    /**
     * 仅用于测试：给 user 写入一个 permission 节点并保存到 storage。M6b-3 真正实现 `setNode`
     * 时这个方法可以删除（或改造为生产 setNode 的内部实现）。
     *
     * @param value `"TRUE"` / `"FALSE"`，对应 LP `Node.builder(...).value(true|false)`。
     */
    fun setPermissionForTest(uniqueId: UUID, node: String, value: String) {
        val user: User = storage.loadUser(uniqueId, null).join()
        val builder = net.luckperms.api.node.Node.builder(node).value(value == "TRUE").build()
        user.normalData().add(builder)
        // 同步写入存储
        storage.saveUser(user).join()
        // 失效缓存让下次 check 看到新值
        user.cachedData.invalidate()
    }
}
