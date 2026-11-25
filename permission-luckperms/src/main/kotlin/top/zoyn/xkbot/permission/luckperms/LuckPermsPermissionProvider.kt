package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.LuckPermsNodeMutateEvent
import top.zoyn.xkbot.api.permission.PermissionCapability
import top.zoyn.xkbot.api.permission.PermissionGroup
import top.zoyn.xkbot.api.permission.PermissionProvider
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import java.util.UUID

/**
 * LuckPerms PermissionProvider。
 *
 * 阶段进度: 
 * - **M6a**: 仅实例化 bootstrap 骨架，验证 LP common 接口契约。
 * - **M6b-1**: lp-CL parent-last + 白名单，加载 LP `LuckPermsBootstrap` 接口。
 * - **M6b-2-A**: 30+ 传递依赖落到 `data/luckperms/libs/`，全部挂入 lp-CL。
 * - **M6b-2-B-1**: 自家适配器骨架 root 挂入 lp-CL；反射创建 bootstrap / plugin。
 * - **M6b-2-B-2**: 触发 LP `plugin.load() / enable()`（H2 / 配置 / API 注册全跑过）。
 * - **M6b-2-B-3（当前）**: [check] 桥接到 LP `UserManager.loadUser` + `getCachedData`；
 *   `setNode` 仍 Unsupported（M6b-3）。
 */
public class LuckPermsPermissionProvider : PermissionProvider {

    private val logger = LoggerFactory.getLogger(LuckPermsPermissionProvider::class.java)
    private val runtimeLogger = LoggerFactory.getLogger("LuckPerms.Runtime")
    private val mapper = LuckPermsSubjectMapper()

    private var runtime: LuckPermsRuntime? = null

    /** 反射缓存，避免每次 check 都 getMethod。 */
    @Volatile
    private var checkPermissionMethod: java.lang.reflect.Method? = null

    @Volatile
    private var setNodeMethod: java.lang.reflect.Method? = null

    @Volatile
    private var unsetNodeMethod: java.lang.reflect.Method? = null

    /** Web 控制台用：列 user / group 节点；group 写入。 */
    @Volatile
    private var listUserNodesDetailedMethod: java.lang.reflect.Method? = null

    @Volatile
    private var listGroupNamesMethod: java.lang.reflect.Method? = null

    @Volatile
    private var listGroupNodesDetailedMethod: java.lang.reflect.Method? = null

    @Volatile
    private var setGroupNodeMethod: java.lang.reflect.Method? = null

    @Volatile
    private var unsetGroupNodeMethod: java.lang.reflect.Method? = null

    /** 继承（父组）专用 facade。与节点编辑分离，前端 UI 双数据源更稳健。 */
    @Volatile
    private var listUserInheritanceMethod: java.lang.reflect.Method? = null

    @Volatile
    private var listGroupInheritanceMethod: java.lang.reflect.Method? = null

    @Volatile
    private var setUserInheritanceMethod: java.lang.reflect.Method? = null

    @Volatile
    private var unsetUserInheritanceMethod: java.lang.reflect.Method? = null

    @Volatile
    private var setGroupInheritanceMethod: java.lang.reflect.Method? = null

    @Volatile
    private var unsetGroupInheritanceMethod: java.lang.reflect.Method? = null

    /** 用户主组查询；单独查找，缺失时只让 [getUserPrimaryGroup] 返回 null，不影响其他能力。 */
    @Volatile
    private var getUserPrimaryGroupMethod: java.lang.reflect.Method? = null

    /** D-2: LP → framework EventBus 桥接句柄；attach 成功且 env.eventBus 非空时设置。 */
    @Volatile
    private var eventBridgeHandle: AutoCloseable? = null

    override val id: String = "luckperms"
    override val logTag: String = "LuckPerms"
    override val displayName: String = "LuckPerms"

    override suspend fun start(env: ProviderEnv) {
        try {
            val attached = LuckPermsRuntime.attach(env)
            runtime = attached
            checkPermissionMethod = attached.pluginAny.javaClass.getMethod(
                "checkPermission",
                UUID::class.java,
                String::class.java,
                Map::class.java,
                String::class.java,
            )
            setNodeMethod = attached.pluginAny.javaClass.getMethod(
                "setNode",
                UUID::class.java,
                String::class.java,
                String::class.java,
                Map::class.java,
                String::class.java,
            )
            unsetNodeMethod = attached.pluginAny.javaClass.getMethod(
                "unsetNode",
                UUID::class.java,
                String::class.java,
                Map::class.java,
                String::class.java,
            )
            listUserNodesDetailedMethod = attached.pluginAny.javaClass.getMethod(
                "listUserNodesDetailed",
                UUID::class.java,
            )
            listGroupNamesMethod = attached.pluginAny.javaClass.getMethod("listGroupNames")
            listGroupNodesDetailedMethod = attached.pluginAny.javaClass.getMethod(
                "listGroupNodesDetailed",
                String::class.java,
            )
            setGroupNodeMethod = attached.pluginAny.javaClass.getMethod(
                "setGroupNode",
                String::class.java,
                String::class.java,
                String::class.java,
                Map::class.java,
            )
            unsetGroupNodeMethod = attached.pluginAny.javaClass.getMethod(
                "unsetGroupNode",
                String::class.java,
                String::class.java,
                Map::class.java,
            )
            // 继承（父组）专用 facade
            listUserInheritanceMethod = attached.pluginAny.javaClass.getMethod(
                "listUserInheritance",
                UUID::class.java,
            )
            listGroupInheritanceMethod = attached.pluginAny.javaClass.getMethod(
                "listGroupInheritance",
                String::class.java,
            )
            setUserInheritanceMethod = attached.pluginAny.javaClass.getMethod(
                "setUserInheritance",
                UUID::class.java,
                String::class.java,
                Map::class.java,
                String::class.java,
            )
            unsetUserInheritanceMethod = attached.pluginAny.javaClass.getMethod(
                "unsetUserInheritance",
                UUID::class.java,
                String::class.java,
                Map::class.java,
                String::class.java,
            )
            setGroupInheritanceMethod = attached.pluginAny.javaClass.getMethod(
                "setGroupInheritance",
                String::class.java,
                String::class.java,
                Map::class.java,
            )
            unsetGroupInheritanceMethod = attached.pluginAny.javaClass.getMethod(
                "unsetGroupInheritance",
                String::class.java,
                String::class.java,
                Map::class.java,
            )
            getUserPrimaryGroupMethod = runCatching {
                attached.pluginAny.javaClass.getMethod("getUserPrimaryGroup", UUID::class.java)
            }.getOrElse { e ->
                logger.warn("lp 侧缺少 getUserPrimaryGroup(UUID)，主组查询将返回 null: {}", e.toString())
                null
            }
            env.logger.info(
                "LuckPerms runtime attached (stage 6b-3: {} 个 jar/root 已挂入 lp-CL；" +
                    "plugin.enable 完成；check / setNode / unsetNode 全部桥接). data-dir={} bootstrap-cl={} plugin-cl={}",
                attached.urls.size,
                env.dataDirectory.resolve("luckperms"),
                attached.bootstrapAny.javaClass.classLoader,
                attached.pluginAny.javaClass.classLoader,
            )

            // D-2: env.eventBus 非空时启动 LP → framework 事件桥接
            val frameworkBus = env.eventBus
            if (frameworkBus != null) {
                eventBridgeHandle = startEventBridge(attached, frameworkBus, env)
                runtimeLogger.info("LuckPerms 事件桥接已启动（NodeAdd/Remove/Clear → framework EventBus）")
            } else {
                runtimeLogger.debug("ProviderEnv.eventBus 为 null，跳过 LP 事件桥接（noop / 测试场景预期）")
            }
        } catch (t: Throwable) {
            runtime = null
            checkPermissionMethod = null
            setNodeMethod = null
            unsetNodeMethod = null
            listUserNodesDetailedMethod = null
            listGroupNamesMethod = null
            listGroupNodesDetailedMethod = null
            setGroupNodeMethod = null
            unsetGroupNodeMethod = null
            listUserInheritanceMethod = null
            listGroupInheritanceMethod = null
            setUserInheritanceMethod = null
            unsetUserInheritanceMethod = null
            setGroupInheritanceMethod = null
            unsetGroupInheritanceMethod = null
            getUserPrimaryGroupMethod = null
            runCatching { eventBridgeHandle?.close() }
            eventBridgeHandle = null
            env.logger.error(
                "LuckPerms runtime attach 失败: {}；退化到 noop 行为，请检查 :permission-luckperms 模块依赖与网络连通（首次启动需要从 maven 下载 LP 传递依赖）",
                t.message,
                t,
            )
        }
    }

    override suspend fun stop() {
        runCatching { eventBridgeHandle?.close() }
            .onFailure { logger.warn("LP 事件桥接 close 失败: {}", it.message, it) }
        eventBridgeHandle = null
        runCatching { runtime?.close() }
            .onFailure { logger.warn("LuckPerms runtime close 失败: {}", it.message, it) }
        runtime = null
        checkPermissionMethod = null
        setNodeMethod = null
        unsetNodeMethod = null
        listUserNodesDetailedMethod = null
        listGroupNamesMethod = null
        listGroupNodesDetailedMethod = null
        setGroupNodeMethod = null
        unsetGroupNodeMethod = null
        listUserInheritanceMethod = null
        listGroupInheritanceMethod = null
        setUserInheritanceMethod = null
        unsetUserInheritanceMethod = null
        setGroupInheritanceMethod = null
        unsetGroupInheritanceMethod = null
        getUserPrimaryGroupMethod = null
        logger.debug("LuckPerms provider stop（M6b 完成: disable + 关闭隔离 CL + 解除事件订阅）")
    }

    /**
     * 反射调 lp-CL `BotLuckPermsPlugin.startEventBridge`，把 LP 事件转发到 framework EventBus。
     *
     * publishSink 在 lp-CL 内被 LP 事件回调线程触发；用 [runBlocking] 把异步 publish 包成同步
     * 调用，因为 LP 事件分发是 sync。framework EventBus.publish 自身是 suspend，但 publish 的
     * 实际转发（SharedFlow.emit）极快，short blocking 可接受。
     *
     * 跨 CL 边界: publishSink 是 framework-CL 加载的 lambda；其内部读 [eventBus] / 构造
     * [LuckPermsNodeMutateEvent] 都是 framework-CL 类型。Lambda + String + List<String> 都跨 CL 共享。
     */
    private fun startEventBridge(
        attached: LuckPermsRuntime,
        eventBus: EventBus,
        env: ProviderEnv,
    ): AutoCloseable {
        val publishSink: (String, String, String, List<String>) -> Unit = { kind, targetType, targetId, nodes ->
            val event = LuckPermsNodeMutateEvent(
                targetType = LuckPermsNodeMutateEvent.TargetType.valueOf(targetType),
                targetIdentifier = targetId,
                changeKind = LuckPermsNodeMutateEvent.ChangeKind.valueOf(kind),
                nodesAfter = nodes,
            )
            // 在 LP 事件回调线程上同步发布到框架 EventBus；publish 是 suspend，runBlocking 包装
            runCatching {
                runBlocking { eventBus.publish(event) }
            }.onFailure { e ->
                env.logger.warn(
                    "LP 事件转发到 framework EventBus 失败 kind={} target={}: {}",
                    kind, targetId, e.message, e,
                )
            }
        }

        val startEventBridgeMethod = attached.pluginAny.javaClass.getMethod(
            "startEventBridge",
            // 4 元 lambda 编译为 kotlin.jvm.functions.Function4，但 Kotlin 编译器
            // 推荐使用别名 `kotlin.Function4`（指向同一 Class 对象）
            Function4::class.java,
        )
        @Suppress("UNCHECKED_CAST")
        return attached.runOnIsolatedClassLoader {
            startEventBridgeMethod.invoke(attached.pluginAny, publishSink) as AutoCloseable
        }
    }

    override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate {
        val rt = runtime ?: return Tristate.UNDEFINED
        val method = checkPermissionMethod ?: return Tristate.UNDEFINED

        val uuid = mapper.uuidOf(subject)
        val ctxs: Map<String, String> = mapper.contextsOf(subject, ctx).toMap()
        val username = subject.userId.toString()

        return runCatching {
            val ret = rt.runOnIsolatedClassLoader { method.invoke(rt.pluginAny, uuid, node, ctxs, username) as String }
            // LP `Tristate.name()` 与 framework `Tristate.name` 同枚举命名（TRUE / FALSE / UNDEFINED）
            Tristate.valueOf(ret)
        }.getOrElse { e ->
            // 反射 InvocationTargetException 的 cause 才是真正异常
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            logger.warn("LP check 失败 node={} subject={} err={}", node, subject, cause.message, cause)
            Tristate.UNDEFINED
        }
    }

    /**
     * 把 framework `Tristate` 写入 LP 存储: 
     * - [Tristate.TRUE]  → 反射 `setNode(uuid, node, "TRUE",  ctxs)`
     * - [Tristate.FALSE] → 反射 `setNode(uuid, node, "FALSE", ctxs)`
     * - [Tristate.UNDEFINED] → 反射 `unsetNode(uuid, node, ctxs)` —— LP 没有"undefined 值"概念，
     *   "取消设置"等价于"删除节点"。
     *
     * 失败时记 warn 并抛 [IllegalStateException]，让上层（如命令实现）能感知；
     * runtime 未 attach 时同样抛，避免静默吞掉用户写入诉求。
     */
    override suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet) {
        val rt = runtime
            ?: throw IllegalStateException("LuckPerms runtime 未 attach；setPermission 不可用，建议检查启动日志")
        val uuid = mapper.uuidOf(subject)
        val ctxs: Map<String, String> = mapper.contextsOf(subject, ctx).toMap()
        val username = subject.userId.toString()

        val resultName: String = runCatching {
            rt.runOnIsolatedClassLoader {
                when (value) {
                    Tristate.TRUE -> setNodeMethod!!.invoke(rt.pluginAny, uuid, node, "TRUE", ctxs, username) as String
                    Tristate.FALSE -> setNodeMethod!!.invoke(rt.pluginAny, uuid, node, "FALSE", ctxs, username) as String
                    Tristate.UNDEFINED -> unsetNodeMethod!!.invoke(rt.pluginAny, uuid, node, ctxs, username) as String
                }
            }
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            throw IllegalStateException("LP setNode 失败 node=$node value=$value subject=$subject", cause)
        }

        // LP `DataMutateResult` 的成功状态: SUCCESS。其它（ALREADY_HAS / FAIL_LACKS_VALUE）为非致命，
        // 与 LP 命令行同步: 仅 log info（不抛），让用户能从日志感知"已是该状态、无变化"。
        when (resultName) {
            "SUCCESS" -> logger.debug("LP setNode 成功 subject={} node={} value={} ctx={}", subject, node, value, ctxs)
            else -> logger.debug(
                "LP setNode 无变化（result={}） subject={} node={} value={} ctx={}",
                resultName, subject, node, value, ctxs,
            )
        }
    }

    // -----------------------------------------------------------------------
    // Web 控制台权限管理面板：列出 / 编辑用户节点、组列表、组节点
    //
    // 这些是 LP 专属能力（noop 给不出来），不进 PermissionProvider SPI。
    // Web 层按 `is LuckPermsPermissionProvider` 类型检查后调用。
    // -----------------------------------------------------------------------

    /**
     * 列出 user 在 NORMAL DataType 下的全部节点。
     *
     * runtime=null 时返回空列表（适配 LP attach 失败的退化场景）。
     */
    public suspend fun listUserNodes(subject: PermissionSubject): List<NodeRow> {
        val rt = runtime ?: return emptyList()
        val method = listUserNodesDetailedMethod ?: return emptyList()
        val uuid = mapper.uuidOf(subject)
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            val raw = rt.runOnIsolatedClassLoader {
                method.invoke(rt.pluginAny, uuid) as List<Map<String, Any>>
            }
            raw.map(::nodeRowFromMap)
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            logger.warn("LP listUserNodes 失败 subject={} err={}", subject, cause.message, cause)
            emptyList()
        }
    }

    /** 列出所有 group。LP `groupManager` 内部已 load。 */
    override suspend fun groups(): List<PermissionGroup> {
        val rt = runtime ?: return emptyList()
        val method = listGroupNamesMethod ?: return emptyList()
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            val names = rt.runOnIsolatedClassLoader { method.invoke(rt.pluginAny) as List<String> }
            // LP 的 group 没有 displayName / weight 的统一直接读法（要走每个 group 的 meta），
            // 这里仅返回 name；前端按需展示，需要 weight 时再扩
            names.map { PermissionGroup(name = it) }
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            logger.warn("LP groups 失败 err={}", cause.message, cause)
            emptyList()
        }
    }

    /** 列出 group 全部节点。group 不存在时返回空列表。 */
    public suspend fun listGroupNodes(groupName: String): List<NodeRow> {
        val rt = runtime ?: return emptyList()
        val method = listGroupNodesDetailedMethod ?: return emptyList()
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            val raw = rt.runOnIsolatedClassLoader {
                method.invoke(rt.pluginAny, groupName) as List<Map<String, Any>>
            }
            raw.map(::nodeRowFromMap)
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            logger.warn("LP listGroupNodes 失败 group={} err={}", groupName, cause.message, cause)
            emptyList()
        }
    }

    /**
     * 给 group 写入 / 取消节点。语义对齐 [setNode]：
     * - [Tristate.TRUE] / [Tristate.FALSE] → setGroupNode
     * - [Tristate.UNDEFINED] → unsetGroupNode（"取消设置"）
     *
     * group 不存在时抛 [IllegalArgumentException]，让 Web 层能区分"找不到组"。
     */
    public suspend fun setGroupNode(
        groupName: String,
        node: String,
        value: Tristate,
        ctx: ContextSet,
    ) {
        val rt = runtime
            ?: throw IllegalStateException("LuckPerms runtime 未 attach；setGroupNode 不可用")
        val ctxs: Map<String, String> = ctx.toMap()
        val resultName: String = runCatching {
            rt.runOnIsolatedClassLoader {
                when (value) {
                    Tristate.TRUE -> setGroupNodeMethod!!.invoke(
                        rt.pluginAny, groupName, node, "TRUE", ctxs,
                    ) as String
                    Tristate.FALSE -> setGroupNodeMethod!!.invoke(
                        rt.pluginAny, groupName, node, "FALSE", ctxs,
                    ) as String
                    Tristate.UNDEFINED -> unsetGroupNodeMethod!!.invoke(
                        rt.pluginAny, groupName, node, ctxs,
                    ) as String
                }
            }
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            throw IllegalStateException("LP setGroupNode 失败 group=$groupName node=$node value=$value", cause)
        }

        if (resultName == "GROUP_NOT_FOUND") {
            throw IllegalArgumentException("找不到 LuckPerms 组 \"$groupName\"")
        }

        when (resultName) {
            "SUCCESS" -> logger.debug("LP setGroupNode 成功 group={} node={} value={} ctx={}", groupName, node, value, ctxs)
            else -> logger.debug(
                "LP setGroupNode 无变化（result={}） group={} node={} value={} ctx={}",
                resultName, groupName, node, value, ctxs,
            )
        }
    }

    /**
     * 返回用户当前生效的主组名（LP 按 primary-group-calculation 配置计算）。
     *
     * 未 attach、lp 侧缺少该方法或调用失败时返回 null 并记 warn，不向 Web 层抛异常。
     */
    public suspend fun getUserPrimaryGroup(subject: PermissionSubject): String? {
        val rt = runtime ?: return null
        val method = getUserPrimaryGroupMethod
        if (method == null) {
            logger.warn("LP getUserPrimaryGroup 不可用（lp 侧缺少该方法） subject={}", subject)
            return null
        }
        val uuid = mapper.uuidOf(subject)
        return runCatching {
            rt.runOnIsolatedClassLoader { method.invoke(rt.pluginAny, uuid) as String? }
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            logger.warn("LP getUserPrimaryGroup 失败 subject={} err={}", subject, cause.message, cause)
            null
        }
    }

    /** 把 lp-CL 返回的 `Map<String, Any>` 解析为 framework 端的 [NodeRow]。 */
    internal fun nodeRowFromMap(m: Map<String, Any>): NodeRow {
        val key = m["key"] as String
        val value = m["value"] as Boolean
        @Suppress("UNCHECKED_CAST")
        val contexts = (m["contexts"] as? Map<String, String>).orEmpty()
        // 临时节点才有 expiry（epoch 毫秒）；按 Number 读，兼容 lp 侧装箱类型差异
        val expiry = (m["expiry"] as? Number)?.toLong()
        return NodeRow(key = key, value = value, contexts = contexts, expiry = expiry)
    }

    /** 把 lp-CL 返回的 inheritance map 解析为 framework 端 [InheritanceRow]。 */
    private fun inheritanceRowFromMap(m: Map<String, Any>): InheritanceRow {
        val groupName = m["groupName"] as String
        val value = m["value"] as Boolean
        @Suppress("UNCHECKED_CAST")
        val contexts = (m["contexts"] as? Map<String, String>).orEmpty()
        return InheritanceRow(groupName = groupName, value = value, contexts = contexts)
    }

    // -----------------------------------------------------------------------
    // 继承（父组）—— 用 LP 专用 InheritanceNode API 实现，与节点编辑分离。
    // -----------------------------------------------------------------------

    /** 列出 user 已加入的全部父组。 */
    public suspend fun listUserInheritance(subject: PermissionSubject): List<InheritanceRow> {
        val rt = runtime ?: return emptyList()
        val method = listUserInheritanceMethod ?: return emptyList()
        val uuid = mapper.uuidOf(subject)
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            val raw = rt.runOnIsolatedClassLoader {
                method.invoke(rt.pluginAny, uuid) as List<Map<String, Any>>
            }
            raw.map(::inheritanceRowFromMap)
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            logger.warn("LP listUserInheritance 失败 subject={} err={}", subject, cause.message, cause)
            emptyList()
        }
    }

    /** 列出 group 已加入的全部父组。 */
    public suspend fun listGroupInheritance(groupName: String): List<InheritanceRow> {
        val rt = runtime ?: return emptyList()
        val method = listGroupInheritanceMethod ?: return emptyList()
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            val raw = rt.runOnIsolatedClassLoader {
                method.invoke(rt.pluginAny, groupName) as List<Map<String, Any>>
            }
            raw.map(::inheritanceRowFromMap)
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            logger.warn("LP listGroupInheritance 失败 group={} err={}", groupName, cause.message, cause)
            emptyList()
        }
    }

    /**
     * 给 user 加入 / 解除继承父组。
     *
     * - [add] = true → 加入（写 InheritanceNode）
     * - [add] = false → 解除（删除 InheritanceNode）
     */
    public suspend fun setUserInheritance(
        subject: PermissionSubject,
        parentGroup: String,
        add: Boolean,
        ctx: ContextSet,
    ) {
        val rt = runtime
            ?: throw IllegalStateException("LuckPerms runtime 未 attach；setUserInheritance 不可用")
        val uuid = mapper.uuidOf(subject)
        val ctxs: Map<String, String> = mapper.contextsOf(subject, ctx).toMap()
        val username = subject.userId.toString()

        val resultName: String = runCatching {
            rt.runOnIsolatedClassLoader {
                if (add) {
                    setUserInheritanceMethod!!.invoke(rt.pluginAny, uuid, parentGroup, ctxs, username) as String
                } else {
                    unsetUserInheritanceMethod!!.invoke(rt.pluginAny, uuid, parentGroup, ctxs, username) as String
                }
            }
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            throw IllegalStateException(
                "LP setUserInheritance 失败 subject=$subject parent=$parentGroup add=$add", cause,
            )
        }

        when (resultName) {
            "SUCCESS" -> logger.debug(
                "LP setUserInheritance 成功 subject={} parent={} add={} ctx={}",
                subject, parentGroup, add, ctxs,
            )
            else -> logger.debug(
                "LP setUserInheritance 无变化（result={}） subject={} parent={} add={} ctx={}",
                resultName, subject, parentGroup, add, ctxs,
            )
        }
    }

    /**
     * 给 group 加入 / 解除继承父组。
     *
     * - 找不到子组：抛 [IllegalArgumentException]
     * - 子父同名（自继承）：抛 [IllegalArgumentException]
     */
    public suspend fun setGroupInheritance(
        childGroup: String,
        parentGroup: String,
        add: Boolean,
        ctx: ContextSet,
    ) {
        val rt = runtime
            ?: throw IllegalStateException("LuckPerms runtime 未 attach；setGroupInheritance 不可用")
        val ctxs: Map<String, String> = ctx.toMap()

        val resultName: String = runCatching {
            rt.runOnIsolatedClassLoader {
                if (add) {
                    setGroupInheritanceMethod!!.invoke(rt.pluginAny, childGroup, parentGroup, ctxs) as String
                } else {
                    unsetGroupInheritanceMethod!!.invoke(rt.pluginAny, childGroup, parentGroup, ctxs) as String
                }
            }
        }.getOrElse { e ->
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            throw IllegalStateException(
                "LP setGroupInheritance 失败 child=$childGroup parent=$parentGroup add=$add", cause,
            )
        }

        when (resultName) {
            "GROUP_NOT_FOUND" -> throw IllegalArgumentException("找不到 LuckPerms 组 \"$childGroup\"")
            "SELF_INHERIT" -> throw IllegalArgumentException("组不能继承自身：\"$childGroup\"")
            "SUCCESS" -> logger.debug(
                "LP setGroupInheritance 成功 child={} parent={} add={} ctx={}",
                childGroup, parentGroup, add, ctxs,
            )
            else -> logger.debug(
                "LP setGroupInheritance 无变化（result={}） child={} parent={} add={} ctx={}",
                resultName, childGroup, parentGroup, add, ctxs,
            )
        }
    }

    /**
     * M6b-3 完成后能确认支持的能力: 
     * - [PermissionCapability.GROUPS] / [PermissionCapability.INHERITANCE]: 
     *   LP `StandardGroupManager` 已 enable；setNode 路径支持继承组节点（`group.<name>`）。
     * - [PermissionCapability.META]: LP `MetaCache` 跟随 enable 流程就绪；
     *   `provider.meta` 仍走默认 null 实现，待业务有需求再桥（独立工作量）。
     * - [PermissionCapability.CONTEXTS]: framework `MessageCommandSource.defaultContext`
     *   自动派生 bot/channel/qq-group，调用方显式 ctx 也可合并；LP query 阶段按 ctx 匹配节点。
     * - [PermissionCapability.TEMPORARY_NODES]: LP 支持但本适配器尚未暴露 duration 入参；
     *   后续可加 `setNode(..., duration: Duration?)` 重载。
     * - [PermissionCapability.TRACKS]: LP `StandardTrackManager` 已 enable，但框架尚未提供
     *   track API 包装；M6b-4 后可考虑。
     * - [PermissionCapability.WEB_EDITOR]: LP `WebEditorStore` 已就绪但本适配器未挂入命令；M6b-4。
     */
    /**
     * 当 LP runtime 已成功 attach 时，构造 [LpCommandHandler] 用于注册 `/lp` 命令到 framework
     * Brigadier dispatcher。runtime=null（attach 失败 / 未启用）时返回 null，调用方需识别并跳过
     * `/lp` 命令注册。
     *
     * `service` 通常是 [top.zoyn.xkbot.api.permission.PermissionManager.service]，用于 LP
     * `Sender.hasPermission(node)` 反向桥到 framework 权限链路。
     */
    public fun createCommandHandler(service: top.zoyn.xkbot.api.permission.PermissionService): LpCommandHandler? {
        val rt = runtime ?: return null
        return LpCommandHandler(rt, mapper, service)
    }

    override fun supports(capability: PermissionCapability): Boolean = when (capability) {
        PermissionCapability.GROUPS,
        PermissionCapability.INHERITANCE,
        PermissionCapability.CONTEXTS -> runtime != null
        PermissionCapability.META,
        PermissionCapability.TEMPORARY_NODES,
        PermissionCapability.TRACKS,
        PermissionCapability.WEB_EDITOR -> false
    }
}

/**
 * 单条节点的只读快照，给 Web 控制台权限管理面板用。
 *
 * @property key 节点 key（如 `xkbot.admin`）
 * @property value 节点值；LP 节点同时表达"key + true/false"两个维度
 * @property contexts 上下文键值；空 map 表示全局节点
 * @property expiry 临时节点的到期时刻（epoch 毫秒）；null 表示永久节点
 */
public data class NodeRow(
    public val key: String,
    public val value: Boolean,
    public val contexts: Map<String, String>,
    public val expiry: Long? = null,
)

/**
 * 单条继承（父组）记录的只读快照。
 *
 * LP 内部用 `InheritanceNode`（一种特殊 `Node`，key 形如 `group.<name>`）表达"继承"，
 * 但本 row 把 `groupName` 单独抽出来给 UI / API 用，不再让前端自己 `startsWith("group.")`。
 *
 * @property groupName 父组名（不含 `group.` 前缀）
 * @property value 通常为 true；LP 也允许 false（表示"显式拒绝继承"，罕见）
 * @property contexts 上下文键值；空 map 表示全局继承
 */
public data class InheritanceRow(
    public val groupName: String,
    public val value: Boolean,
    public val contexts: Map<String, String>,
)

