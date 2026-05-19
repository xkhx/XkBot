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
     * B-1 占位：不真正启动 LP。
     *
     * B-2 实现：
     * ```
     * load()
     * bootstrap.markStarted()
     * enable()
     * ```
     */
    fun loadAndEnable() {
        // B-2 启用
    }

    /**
     * 关闭 LP plugin。B-2 起调 `super.disable()`。
     */
    fun shutdown() {
        // B-2 起：runCatching { disable() }
    }

    /**
     * B-1 占位：返回 UNDEFINED。
     *
     * B-3 实现：通过 [userManager] loadUser → `getCachedData().getPermissionData(QueryOptions).checkPermission(node)`。
     *
     * 入参/返回值都是可跨 CL 共享的"值类型"。
     */
    fun checkPermission(
        @Suppress("UNUSED_PARAMETER") uniqueId: java.util.UUID,
        @Suppress("UNUSED_PARAMETER") node: String,
        @Suppress("UNUSED_PARAMETER") contexts: Map<String, String>,
    ): String = "UNDEFINED"
}
