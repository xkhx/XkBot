package top.zoyn.xkbot.permission.xkperm

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.GroupRole
import top.zoyn.xkbot.api.permission.Holder
import top.zoyn.xkbot.api.permission.PermissionAdmin
import top.zoyn.xkbot.api.permission.PermissionCapability
import top.zoyn.xkbot.api.permission.PermissionChangedEvent
import top.zoyn.xkbot.api.permission.PermissionContextKeys
import top.zoyn.xkbot.api.permission.PermissionGroup
import top.zoyn.xkbot.api.permission.PermissionProvider
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.UserSubject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import javax.sql.DataSource

/**
 * 内置权限 Provider（`id = "xkperm"`）。
 *
 * 读路径：内存快照（[AtomicReference]）+ 判定缓存，无锁；写路径：[Mutex] 串行 → 写库 →
 * 全量重建快照 → 清缓存 → 发事件。
 *
 * 过期：每次 `check` 先看快照里的 `nextExpiryAt`，到点就重建；另有 janitor 每 10 分钟删过期行。
 */
public class XkPermProvider(
    private val dataSource: DataSource,
    private val clock: () -> Long = System::currentTimeMillis,
) : PermissionProvider {

    override val id: String = "xkperm"
    override val displayName: String = "XkPerm（内置权限）"
    override val logTag: String = "XkPerm"

    private val logger: Logger = LoggerFactory.getLogger(XkPermProvider::class.java)
    private val snapshotRef = AtomicReference(Snapshot())
    private val cache: ConcurrentHashMap<CacheKey, Tristate> = ConcurrentHashMap()
    private val writeMutex = Mutex()

    private var store: XkPermStore? = null
    private var adminInstance: XkPermAdmin? = null
    private var env: ProviderEnv? = null
    private var janitorJob: Job? = null
    private var superusers: Set<Long> = emptySet()

    private data class CacheKey(val qq: Long, val gid: Long?, val role: GroupRole, val node: String)

    override suspend fun start(env: ProviderEnv) {
        this.env = env
        val s = XkPermStore(dataSource)
        store = s
        s.init(clock())

        adminInstance = XkPermAdmin(
            store = s,
            clock = clock,
            snapshot = { snapshotRef.get() },
            onChanged = { kind, holder, scope, node, value, parent, operator ->
                writeMutex.withLock {
                    reload()
                    cache.clear()
                    publish(kind, holder, scope, node, value, parent, operator)
                }
            },
            // 用 lambda 读当前值：admin 在 superusers 解析之前构造
            superusers = { superusers },
        )

        superusers = parseSuperusers(env.configSnapshot)
        reload()

        val snap = snapshotRef.get()
        logger.info(
            "已加载 {} 个组 / {} 条节点 / {} 条继承，超级管理员 {} 个",
            snap.groups.size, snap.nodeCount, snap.parentCount, superusers.size,
        )

        janitorJob = CoroutineScope(env.coroutineContext + SupervisorJob()).launch {
            while (isActive) {
                delay(JANITOR_INTERVAL_MS)
                runCatching { purgeExpired() }
                    .onFailure { logger.warn("清理过期权限行失败：{}", it.message) }
            }
        }
    }

    override suspend fun stop() {
        janitorJob?.cancel()
        janitorJob = null
        cache.clear()
        snapshotRef.set(Snapshot())
        store = null
        adminInstance = null
    }

    override fun admin(): PermissionAdmin? = adminInstance

    override suspend fun userOf(qq: Long): PermissionSubject = UserSubject(qq)

    override suspend fun groupOf(name: String): PermissionGroup? =
        snapshotRef.get().groups[name.trim().lowercase()]

    override suspend fun groups(): List<PermissionGroup> =
        snapshotRef.get().groups.values.sortedWith(compareBy({ it.builtin.not() }, { -it.weight }, { it.name }))

    override fun supports(capability: PermissionCapability): Boolean = when (capability) {
        PermissionCapability.GROUPS,
        PermissionCapability.INHERITANCE,
        PermissionCapability.TEMPORARY_NODES,
        PermissionCapability.GROUP_SCOPE -> true
        else -> false
    }

    override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate {
        val now = clock()
        // 有临时授权到点后重建快照（Resolver 内部还会再判一次，双保险）
        val current = snapshotRef.get()
        val nextExpiry = current.nextExpiryAt
        val snap = if (nextExpiry != null && now >= nextExpiry) {
            writeMutex.withLock {
                val fresh = snapshotRef.get()
                val freshExpiry = fresh.nextExpiryAt
                if (freshExpiry != null && now >= freshExpiry) {
                    reload()
                    cache.clear()
                    snapshotRef.get()
                } else {
                    fresh
                }
            }
        } else {
            current
        }

        val normalized = NodeMatcher.normalize(node)
        if (!NodeMatcher.isValid(normalized)) {
            logger.debug("非法权限节点，按 UNDEFINED 处理：{}", node)
            return Tristate.UNDEFINED
        }

        val ctxMap = ctx.toMap()
        val gid = ctxMap[PermissionContextKeys.QQ_GROUP]?.toLongOrNull()
            ?: (subject as? GroupMemberSubject)?.groupId
        val role = (subject as? GroupMemberSubject)?.role?.takeIf { it != GroupRole.UNKNOWN }
            ?: GroupRole.fromRaw(ctxMap[PermissionContextKeys.QQ_ROLE])

        val key = CacheKey(subject.userId, gid, role, normalized)
        cache[key]?.let { return it }
        val result = Resolver.check(snap, superusers, subject.userId, gid, role, normalized, now)
        if (cache.size >= CACHE_LIMIT) cache.clear()
        cache[key] = result
        return result
    }

    override suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet) {
        val admin = adminInstance ?: return
        val holder = Holder.User(subject.userId)
        val scope = scopeOf(subject, ctx)
        when (value) {
            Tristate.UNDEFINED -> admin.unsetNode(holder, node, scope, null)
            else -> admin.setNode(holder, node, value == Tristate.TRUE, scope, null, null)
        }
    }

    private fun scopeOf(subject: PermissionSubject, ctx: ContextSet): top.zoyn.xkbot.api.permission.PermScope {
        val fromCtx = ctx.toMap()[PermissionContextKeys.QQ_GROUP]?.toLongOrNull()
        val gid = fromCtx ?: (subject as? GroupMemberSubject)?.groupId
        return top.zoyn.xkbot.api.permission.PermScope.ofGroup(gid ?: 0L)
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private suspend fun reload() {
        val s = store ?: return
        snapshotRef.set(s.load(clock()))
    }

    private suspend fun purgeExpired() {
        val s = store ?: return
        val removed = s.deleteExpired(clock())
        if (removed > 0) {
            writeMutex.withLock {
                reload()
                cache.clear()
                publish(
                    XkPermAdmin.Kind.EXPIRED,
                    Holder.Group(""),
                    0L,
                    null,
                    null,
                    null,
                    null,
                )
            }
            logger.info("已清理 {} 条过期权限行并重建快照", removed)
        }
    }

    private suspend fun publish(
        kind: XkPermAdmin.Kind,
        holder: Holder,
        scope: Long,
        node: String?,
        value: Boolean?,
        parent: String?,
        operator: Long?,
    ) {
        val bus = env?.eventBus ?: return
        val (holderType, holderId) = when (holder) {
            is Holder.User -> PermissionChangedEvent.HolderType.USER to holder.qq.toString()
            is Holder.Group -> PermissionChangedEvent.HolderType.GROUP to holder.name
        }
        val event = PermissionChangedEvent(
            kind = PermissionChangedEvent.Kind.valueOf(kind.name),
            holderType = holderType,
            holderId = holderId,
            scope = scope,
            node = node,
            value = value,
            parent = parent,
            operator = operator,
        )
        runCatching { bus.publish(event) }
            .onFailure { logger.warn("发布权限变更事件失败：{}", it.message) }
    }

    private fun parseSuperusers(config: Map<String, Any?>): Set<Long> {
        val raw = config["superusers"] ?: return emptySet()
        val list = when (raw) {
            is Iterable<*> -> raw.toList()
            is Array<*> -> raw.toList()
            else -> listOf(raw)
        }
        return list.mapNotNull {
            when (it) {
                is Number -> it.toLong()
                is String -> it.trim().toLongOrNull()
                else -> null
            }
        }.toSet()
    }

    private companion object {
        const val CACHE_LIMIT: Int = 10_000
        const val JANITOR_INTERVAL_MS: Long = 10 * 60 * 1000
    }
}
