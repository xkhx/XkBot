package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.LuckPermsNodeMutateEvent
import top.zoyn.xkbot.api.permission.PermissionCapability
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

    /** D-2: LP → framework EventBus 桥接句柄；attach 成功且 env.eventBus 非空时设置。 */
    @Volatile
    private var eventBridgeHandle: AutoCloseable? = null

    override val id: String = "luckperms"
    override val logTag: String = "LuckPerms"
    override val displayName: String =
        "LuckPerms（M6b 完成: plugin.enable / check / setNode / 上下文派生 / Sender wrapper / /lp 命令路由 / EventBus 桥接 全部就绪）"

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

