package top.zoyn.xkbot.permission.luckperms

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionCapability
import top.zoyn.xkbot.api.permission.PermissionProvider
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate

/**
 * LuckPerms PermissionProvider 阶段 1（M6a）骨架实现。
 *
 * 当前阶段：
 * - [start] 实例化 [BotLuckPermsBootstrap]，验证 LP common 接口契约可被满足；
 * - 不调用 LP plugin 的 load/enable，因此 LP 自身存储 / 缓存 / 事件总线尚未启动；
 * - [check] / [setNode] 仍返回 UNDEFINED / 抛 UnsupportedOperationException。
 *
 * 阶段 6b（M6b）：在 [start] 中触发 LP plugin 的完整生命周期，并把
 * [check] / [setNode] / [meta] 桥接到 LP 内部 API。
 *
 * 生产环境若现在切到 luckperms 仅能确认骨架启动；权限判定仍需切回 noop 或
 * 第三方实现。
 */
public class LuckPermsPermissionProvider : PermissionProvider {

    private val logger = LoggerFactory.getLogger(LuckPermsPermissionProvider::class.java)
    private val mapper = LuckPermsSubjectMapper()

    private var bootstrap: BotLuckPermsBootstrap? = null

    override val id: String = "luckperms"
    override val displayName: String = "LuckPerms（阶段 1 骨架；完整功能待 M6b 启用）"

    override suspend fun start(env: ProviderEnv) {
        val dataDir = env.dataDirectory.resolve("luckperms")
        val bs = BotLuckPermsBootstrap(
            dataDirectory = dataDir,
            slf4jLogger = env.logger,
            version = "0.1.0-stage1",
        )
        bootstrap = bs
        env.logger.info(
            "LuckPerms bootstrap initialized (Stage 1 skeleton; full plugin enable comes in Stage 6b). " +
                "data-dir=$dataDir version=${bs.version} server-brand=${bs.serverBrand} type=${bs.type}"
        )
    }

    override suspend fun stop() {
        bootstrap?.shutdown()
        bootstrap = null
        logger.debug("LuckPerms provider stop（阶段 1：仅关闭 bootstrap 内部线程池）")
    }

    override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate = Tristate.UNDEFINED

    override suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet) {
        throw UnsupportedOperationException("LuckPerms 适配器尚未实现写入（阶段 6b）")
    }

    override fun supports(capability: PermissionCapability): Boolean = false
}
