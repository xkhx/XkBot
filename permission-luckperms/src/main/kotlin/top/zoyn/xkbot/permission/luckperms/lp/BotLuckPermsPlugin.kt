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
import net.luckperms.api.model.data.DataType
import net.luckperms.api.node.Node
import net.luckperms.api.node.NodeType
import net.luckperms.api.node.types.InheritanceNode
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
 * **类加载约束**: 本类必须由 lp-CL 加载。框架侧通过 [top.zoyn.xkbot.permission.luckperms.LuckPermsRuntime]
 * 反射创建实例并调用三个 facade（`loadAndEnable` / `shutdown` / `checkPermission`）。
 * 三个 facade 的入参/返回值都是可跨 CL 共享的"值类型"（基本类型 / String / UUID / Map），
 * 不漏 LP 内部类型到 framework-CL。
 *
 * 阶段进度: 
 * - **B-1（当前）**: abstract 方法全部填齐，但 [loadAndEnable] **不**触发 plugin.load/enable，
 *   [checkPermission] 直接返回 "UNDEFINED"。仅验证 lp-CL 上的反射创建可通过。
 * - **B-2（后续）**: [loadAndEnable] 调 `super.load(); super.enable();` 真正启动 LP。
 * - **B-3（后续）**: [checkPermission] 桥接到 LP `UserManager.loadUser` + `getCachedData`。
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
     * 与 LP Sponge / LP-Mirai 一致: 去 ADVENTURE，加 CONFIGURATE_* / HOCON_CONFIG（HOCON 配置文件需要）。
     * 这些 dep 在 M6b-2-A 已下载到 `data/luckperms/libs/`，DependencyManagerImpl 走 SHA-256
     * 缓存秒级返回。
     */
    override fun getGlobalDependencies(): MutableSet<Dependency> {
        val deps: MutableSet<Dependency> = EnumSet.copyOf(super.getGlobalDependencies())
        deps.remove(Dependency.ADVENTURE)
        deps.add(Dependency.CONFIGURATE_CORE)
        deps.add(Dependency.CONFIGURATE_HOCON)
        deps.add(Dependency.HOCON_CONFIG)
        return deps
    }

    // -- AbstractLuckPermsPlugin 12 个 protected abstract --

    override fun setupSenderFactory() {
        senderFactory = BotSenderFactory(this)
    }

    override fun provideConfigurationAdapter(): ConfigurationAdapter =
        BotConfigAdapter(this, resolveConfig("config.conf"))

    override fun registerPlatformListeners() {
        connectionListener = BotDummyConnectionListener(this)
    }

    override fun provideMessagingFactory(): MessagingFactory<*> = BotMessagingFactory(this)

    override fun registerCommands() {
        commandManager = BotCommandManager(this)
        // M6b-4: 把 commandManager 注册到框架命令系统。本阶段仅创建。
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
        // M6b-4: 把 LP API 暴露给框架插件作者。本阶段仅日志登记。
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
     * 启动 LP plugin: 依次调用父类 `load()` 与 `enable()`。
     *
     * - `load()`: 拉 globalDependencies、加载 translation manager、初始化 permissionRegistry / verboseHandler
     * - `bootstrap.markStarted()`: 标记起始时间，给 `enable` 末尾耗时统计用
     * - `enable()`: sender factory / config / storage / messaging / managers / contextManager /
     *   apiProvider / eventDispatcher / sync task。空 H2 数据库 user 表 0 行，立即返回。
     * - 与 LP standalone 的 `LPStandaloneBootstrap.onEnable` 一致，在 finally 里 countDown
     *   `loadLatch` / `enableLatch`: `AbstractLuckPermsPlugin.enable` 自身**不**触碰这两个 latch，
     *   是各 platform bootstrap onEnable 包装层负责的。如果我们不做，外部 `enableLatch.await()`
     *   会永久阻塞。
     *
     * **网络注意**: `watch-files: false` + `auto-install-translations: false` 后无对外网请求；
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
     * 关闭 LP plugin: 调父类 final `disable()`。
     *
     * `disable()` 内部按序: cancel 调度 → close web editor / verboseHandler / extensions →
     * close messagingService → storage.shutdown → close fileWatcher → unregister api →
     * shutdown executor → close okhttp dispatcher → close LP DependencyManager 内部 IsolatedClassLoader →
     * close bootstrap.classPathAppender。
     *
     * 容错: B-1 阶段 [loadAndEnable] 是 no-op，调用方 [top.zoyn.xkbot.permission.luckperms.LuckPermsRuntime.close]
     * 仍会调本方法。如果 plugin.enable 没跑过，部分字段是 null，`disable()` 会 NPE。
     * 这里 try/catch 防御。
     */
    fun shutdown() {
        runCatching { disable() }
    }

    /**
     * 框架 [top.zoyn.xkbot.permission.luckperms.LuckPermsPermissionProvider.check] 的反射 facade。
     *
     * 行为: 
     * 1. `storage.loadUser(uniqueId, null)` 异步加载（阻塞 join）；user 不存在时 LP 创建占位记录。
     * 2. 用 [contexts] 构造 LP `ImmutableContextSet` → `QueryOptions.contextual(...)`。
     * 3. `user.getCachedData().getPermissionData(query).checkPermission(node)` 拿到 LP common
     *    `TristateResult`，再 `.result()` 得到 LP API `Tristate`。
     *
     * 入参 / 返回值都是可跨 CL 共享的"值类型"（`UUID` / `String` / `Map<String,String>`）。
     * 返回 LP API `Tristate.name()`: `"TRUE"` / `"FALSE"` / `"UNDEFINED"`，由调用方按
     * framework `Tristate` 解析。
     */
    fun checkPermission(uniqueId: UUID, node: String, contexts: Map<String, String>, username: String?): String {
        val user: User = storage.loadUser(uniqueId, username).join()
        // 确保 username→UUID 映射存入 players 表，让 /lp user <qq> 能按名字查到
        if (username != null) {
            storage.savePlayerData(uniqueId, username)
        }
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
     * 写入路径: 给 user 设置一个权限节点（带可选上下文）。与 LP 自家
     * `/lp user X permission set` 命令同款实现: 
     *
     * 1. `storage.loadUser` 异步取 user（不存在则创建占位）。
     * 2. `Node.builder(node).value(true|false).withContext(ImmutableContextSet)` 构建节点。
     * 3. `target.setNode(DataType.NORMAL, builtNode, true)` —— 第三参 callEvent=true 触发
     *    LP 内部 NodeMutateEvent，由我们的 [BotEventBus] 接收（NoOp `checkPlugin` 已就位）。
     * 4. `storage.saveUser(user).join()` 同步持久化。
     * 5. `user.cachedData.invalidate()` 失效缓存让下次 check 看到新值。
     *
     * 入参 / 返回值都是可跨 CL 共享的"值类型"。
     *
     * @param value `"TRUE"` / `"FALSE"`，对应 `Node.value(true|false)`。
     * @return [net.luckperms.api.model.data.DataMutateResult] 的 `name()`: 
     *   `"SUCCESS"` / `"ALREADY_HAS"` / `"LACKING_VALUE"` / `"FAIL"`。
     */
    fun setNode(uniqueId: UUID, node: String, value: String, contexts: Map<String, String>, username: String?): String {
        val user: User = storage.loadUser(uniqueId, username).join()
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val builtNode: Node = Node.builder(node)
            .value(value == "TRUE")
            .withContext(ctxBuilder.build())
            .build()
        val result = user.setNode(DataType.NORMAL, builtNode, true)
        storage.saveUser(user).join()
        user.cachedData.invalidate()
        return result.name
    }

    /**
     * 删除路径: 从 user 移除一个权限节点（按 node key + 上下文匹配）。
     *
     * - 与 [setNode] 对称，构造一个 value=true 的占位 node 用于按 key + ctx 匹配；
     *   LP `unsetNode` 内部按节点等价性（默认 `IGNORE_VALUE_OR_IF_TEMPORARY`）匹配，
     *   value 不影响匹配结果。
     * - 节点不存在时返回 `"FAIL_LACKS_VALUE"`（DataMutateResult.FAIL_LACKS_VALUE 的 name），
     *   不抛异常。
     */
    fun unsetNode(uniqueId: UUID, node: String, contexts: Map<String, String>, username: String?): String {
        val user: User = storage.loadUser(uniqueId, username).join()
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val matcher: Node = Node.builder(node)
            .value(true)
            .withContext(ctxBuilder.build())
            .build()
        val result = user.unsetNode(DataType.NORMAL, matcher)
        storage.saveUser(user).join()
        user.cachedData.invalidate()
        return result.name
    }

    /**
     * 仅用于诊断 / 测试: 列出 user 在 NORMAL DataType 下当前持有的全部节点 key。
     * 不带 ctx 过滤；调用方按 ctx 自行过滤（Node 自带 contexts，可在 framework 端解析）。
     */
    fun listNodes(uniqueId: UUID): List<String> {
        val user: User = storage.loadUser(uniqueId, null).join()
        return user.normalData().asSet().map { it.key }
    }

    /**
     * 列出 user 在 NORMAL DataType 下持有的全部节点，每条带 (key, value, contexts)。
     *
     * 跨 CL 安全：返回 `List<Map<String, Any>>`，每个 map 含三键：
     * - `key`: String，节点 key（如 `xkbot.admin`）
     * - `value`: Boolean，节点 true/false
     * - `contexts`: `Map<String, String>`，上下文键值；空 map 表示全局节点
     *
     * **不包含继承节点**：`InheritanceNode`（即 `group.<name>` 父组节点）会被排除，
     * 由 [listUserInheritance] 单独提供。Web 控制台权限管理页用本方法做"用户节点编辑"
     * 的数据源，UI 上把"继承父组"和"权限节点"分两块展示。
     */
    fun listUserNodesDetailed(uniqueId: UUID): List<Map<String, Any>> {
        val user: User = storage.loadUser(uniqueId, null).join()
        return user.normalData().asSet()
            .asSequence()
            .filter { !NodeType.INHERITANCE.matches(it) }
            .map { node -> nodeToMap(node) }
            .toList()
    }

    /** 列出所有 LP groups 名字。 */
    fun listGroupNames(): List<String> {
        // groupManager.getAll() 是已 load 的内存视图；启动时 LP 会从 storage 把所有 group
        // 加载进来（StandardGroupManager），所以直接读 in-memory 视图即可，无须再 loadAllGroups
        return groupManager.getAll().keys.sorted()
    }

    /**
     * 列出 group 全部节点；与 [listUserNodesDetailed] 同款数据形状。
     *
     * **不包含继承节点**，由 [listGroupInheritance] 单独提供。
     */
    fun listGroupNodesDetailed(groupName: String): List<Map<String, Any>> {
        val group = groupManager.getIfLoaded(groupName.lowercase()) ?: return emptyList()
        return group.normalData().asSet()
            .asSequence()
            .filter { !NodeType.INHERITANCE.matches(it) }
            .map { node -> nodeToMap(node) }
            .toList()
    }

    /**
     * 给 group 写入节点；与 [setNode] 镜像。
     *
     * 不存在的 group 返回 `"GROUP_NOT_FOUND"`，由调用方解析。
     */
    fun setGroupNode(groupName: String, node: String, value: String, contexts: Map<String, String>): String {
        val group = groupManager.getIfLoaded(groupName.lowercase()) ?: return "GROUP_NOT_FOUND"
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val builtNode: Node = Node.builder(node)
            .value(value == "TRUE")
            .withContext(ctxBuilder.build())
            .build()
        val result = group.setNode(DataType.NORMAL, builtNode, true)
        storage.saveGroup(group).join()
        group.cachedData.invalidate()
        return result.name
    }

    /** 给 group 删节点；与 [unsetNode] 镜像。 */
    fun unsetGroupNode(groupName: String, node: String, contexts: Map<String, String>): String {
        val group = groupManager.getIfLoaded(groupName.lowercase()) ?: return "GROUP_NOT_FOUND"
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val matcher: Node = Node.builder(node)
            .value(true)
            .withContext(ctxBuilder.build())
            .build()
        val result = group.unsetNode(DataType.NORMAL, matcher)
        storage.saveGroup(group).join()
        group.cachedData.invalidate()
        return result.name
    }

    /**
     * 把 LP `Node` 序列化为跨 CL 安全的 `Map<String, Any>`。
     *
     * 临时节点（`node.hasExpiry()`）额外带 `expiry`：到期时刻的 epoch 毫秒（Long）；
     * 永久节点不放这个键。
     */
    private fun nodeToMap(node: Node): Map<String, Any> {
        val ctxMap = HashMap<String, String>()
        for (entry in node.contexts) {
            ctxMap[entry.key] = entry.value
        }
        val map = linkedMapOf<String, Any>(
            "key" to node.key,
            "value" to node.value,
            "contexts" to ctxMap,
        )
        // Node.getExpiry() 返回 @Nullable Instant，只在 hasExpiry() 为 true 时非空
        val expiry: java.time.Instant? = node.expiry
        if (node.hasExpiry() && expiry != null) {
            map["expiry"] = expiry.toEpochMilli()
        }
        return map
    }

    /**
     * 返回 user 当前生效的主组名；取不到返回 null。
     *
     * 用 `PrimaryGroupHolder.calculateValue(QueryOptions)`：`User` 构造时按
     * `primary-group-calculation` 配置选出实现（stored / parents-by-weight /
     * all-parents-by-weight），LP 自身在 `PermissionHolder` 给 meta 填主组时也是这样调用。
     * QueryOptions 取 `user.queryOptions`（本平台没有在线玩家，会落到静态上下文）。
     * 计算结果为 null 时退回 `getStoredValue()`。
     */
    fun getUserPrimaryGroup(uniqueId: UUID): String? {
        val user: User = storage.loadUser(uniqueId, null).join()
        val holder = user.primaryGroup
        return holder.calculateValue(user.queryOptions)
            ?: holder.storedValue.orElse(null)
    }

    // -- 继承（父组）专用接口 --
    //
    // LP `InheritanceNode` 是 `Node` 的子类型，持久化形式仍是 `group.<name>` 节点；
    // 但用专用 API 比手搓字符串前缀更稳健（NodeType 过滤可靠 / 语义清晰 / 不会误把
    // 名字恰好叫 `group.something` 的普通权限当成继承）。
    //
    // 数据形状: 与 [nodeToMap] 兼容的 `Map<String, Any>`，额外多一个 `groupName` 字段。

    /** 把 LP `InheritanceNode` 序列化为跨 CL 安全的 map（额外含 `groupName`）。 */
    private fun inheritanceNodeToMap(node: InheritanceNode): Map<String, Any> {
        val ctxMap = HashMap<String, String>()
        for (entry in node.contexts) {
            ctxMap[entry.key] = entry.value
        }
        return mapOf(
            "groupName" to node.groupName,
            "value" to node.value,
            "contexts" to ctxMap,
        )
    }

    /** 列出 user 的全部继承节点（即"已加入的父组"）。 */
    fun listUserInheritance(uniqueId: UUID): List<Map<String, Any>> {
        val user: User = storage.loadUser(uniqueId, null).join()
        return user.normalData().asSet()
            .asSequence()
            .filterIsInstance<InheritanceNode>()
            .map { inheritanceNodeToMap(it) }
            .toList()
    }

    /** 列出 group 的全部继承节点（父组）。group 不存在返回空。 */
    fun listGroupInheritance(groupName: String): List<Map<String, Any>> {
        val group = groupManager.getIfLoaded(groupName.lowercase()) ?: return emptyList()
        return group.normalData().asSet()
            .asSequence()
            .filterIsInstance<InheritanceNode>()
            .map { inheritanceNodeToMap(it) }
            .toList()
    }

    /**
     * 给 user 加入父组：写入一个 `InheritanceNode(parentGroup)` 节点。
     *
     * 与 [setNode] 镜像，但用 `InheritanceNode.builder` 构造，语义上等价于 LP 的
     * `/lp user X parent add <group>`。
     */
    fun setUserInheritance(
        uniqueId: UUID,
        parentGroup: String,
        contexts: Map<String, String>,
        username: String?,
    ): String {
        val user: User = storage.loadUser(uniqueId, username).join()
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val node: InheritanceNode = InheritanceNode.builder(parentGroup)
            .value(true)
            .withContext(ctxBuilder.build())
            .build()
        val result = user.setNode(DataType.NORMAL, node, true)
        storage.saveUser(user).join()
        user.cachedData.invalidate()
        return result.name
    }

    /** 给 user 解除继承：删除 `InheritanceNode(parentGroup)` 节点（按 group + ctx 匹配）。 */
    fun unsetUserInheritance(
        uniqueId: UUID,
        parentGroup: String,
        contexts: Map<String, String>,
        username: String?,
    ): String {
        val user: User = storage.loadUser(uniqueId, username).join()
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val matcher: InheritanceNode = InheritanceNode.builder(parentGroup)
            .value(true)
            .withContext(ctxBuilder.build())
            .build()
        val result = user.unsetNode(DataType.NORMAL, matcher)
        storage.saveUser(user).join()
        user.cachedData.invalidate()
        return result.name
    }

    /**
     * 给 group 加入父组（组继承）。等价于 `/lp group X parent add <group>`。
     *
     * group 不存在返回 `"GROUP_NOT_FOUND"`；自继承（child==parent）返回 `"SELF_INHERIT"`。
     */
    fun setGroupInheritance(
        childGroup: String,
        parentGroup: String,
        contexts: Map<String, String>,
    ): String {
        if (childGroup.equals(parentGroup, ignoreCase = true)) return "SELF_INHERIT"
        val group = groupManager.getIfLoaded(childGroup.lowercase()) ?: return "GROUP_NOT_FOUND"
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val node: InheritanceNode = InheritanceNode.builder(parentGroup)
            .value(true)
            .withContext(ctxBuilder.build())
            .build()
        val result = group.setNode(DataType.NORMAL, node, true)
        storage.saveGroup(group).join()
        group.cachedData.invalidate()
        return result.name
    }

    /** 给 group 解除继承。 */
    fun unsetGroupInheritance(
        childGroup: String,
        parentGroup: String,
        contexts: Map<String, String>,
    ): String {
        val group = groupManager.getIfLoaded(childGroup.lowercase()) ?: return "GROUP_NOT_FOUND"
        val ctxBuilder = ImmutableContextSet.builder()
        for ((k, v) in contexts) ctxBuilder.add(k, v)
        val matcher: InheritanceNode = InheritanceNode.builder(parentGroup)
            .value(true)
            .withContext(ctxBuilder.build())
            .build()
        val result = group.unsetNode(DataType.NORMAL, matcher)
        storage.saveGroup(group).join()
        group.cachedData.invalidate()
        return result.name
    }

    /**
     * 把 framework 命令源包装成 LP 内部 `Sender`，供 M6b-4 `/lp` 命令路径使用。
     *
     * 跨 CL 安全的"值类型边界": 
     * - 入参全部跨 CL 共享: `UUID` / `String` / `Boolean` / `kotlin.Function1`
     * - 返回值是 lp-CL 加载的 LP `Sender`；framework-CL 必须以 [Any] 持有，禁止 cast
     *
     * sendMessage / hasPermission 通过两个 lambda 反向调用 framework: 
     * - [replySink]: LP 想给用户发消息时，渲染纯文本后调用本回调（framework 端转发到
     *   `CommandSource.reply(text)`）
     * - [permissionCheckSink]: LP 内部需要查权限时（如 `/lp` 命令的子命令权限检查）调用本回调，
     *   framework 端转发到 `PermissionService.hasPermission` 并返回 `"TRUE"/"FALSE"/"UNDEFINED"`
     *
     * @return lp-CL 加载的 LP `me.lucko.luckperms.common.sender.Sender` 实例（`Any` 类型给
     *   framework-CL 持有；M6b-4 反射调用其 `getName` / `sendMessage` / 命令分派接口）
     */
    fun wrapAsSender(
        uniqueId: UUID,
        name: String,
        isConsole: Boolean,
        replySink: (String) -> Unit,
        permissionCheckSink: (String) -> String,
    ): Any {
        val raw = BotConsoleSender.wrap(
            uniqueId = uniqueId,
            name = name,
            isConsole = isConsole,
            replySink = replySink,
            permissionCheckSink = permissionCheckSink,
        )
        return senderFactory.wrap(raw)
    }

    /**
     * 把 framework `/lp` 命令转发给 LP 内部 `CommandManager`。
     *
     * 调用方需先用 [wrapAsSender] 构造 [senderAny]（lp-CL 加载的 LP `Sender`），
     * 再传入剥前缀后的参数列表（`/lp user X permission set foo true` → `["user", "X", ...]`）。
     *
     * `commandManager.executeCommand` 返回 `CompletableFuture<Void>`，本方法 `.join()`
     * 阻塞等到执行完成；命令体内对 `sender.sendMessage(Component)` 的调用都会同步触发，
     * 因此 join 返回后 framework 端 replySink 累积的输出已完整。
     *
     * **类加载约束**: 本方法由 lp-CL 加载执行；lp-CL 内对 `senderAny` 的 cast 安全。
     */
    fun routeCommand(senderAny: Any, label: String, args: List<String>) {
        val sender = senderAny as me.lucko.luckperms.common.sender.Sender
        commandManager.executeCommand(sender, label, args).join()
    }

    /**
     * 启动 LP `EventBus` → framework `EventBus` 桥接。返回 `AutoCloseable`，
     * framework `LuckPermsPermissionProvider.stop` 调 close 来 unsubscribe LP 内部事件。
     *
     * 入参 `publishSink` 必须由 framework-CL 注入（跨 CL 安全的值类型签名）。
     * 见 [LuckPermsEventBridge] 的 KDoc 了解参数语义。
     */
    fun startEventBridge(
        publishSink: (String, String, String, List<String>) -> Unit,
    ): AutoCloseable {
        val bridge = LuckPermsEventBridge(this, publishSink)
        bridge.start()
        return bridge
    }
}
