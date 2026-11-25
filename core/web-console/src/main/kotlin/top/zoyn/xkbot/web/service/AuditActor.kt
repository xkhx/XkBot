package top.zoyn.xkbot.web.service

import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * 审计执行者上下文（API-CONTRACT §2）。
 *
 * Web 控制台在 routing 拦截器里按 Bearer / Cookie 预先解析出当前账号，用 [withActor] 把用户名
 * 放进协程上下文（`ThreadLocal.asContextElement`），随后整条请求处理链（包括 BootstrapMain 里
 * 那些拿不到 call 的 lambda）调用 [AuditLogService.record] 时，`actor` 参数为 null 就会读取这里。
 *
 * 取值约定：Web 写操作 = Web 账号用户名；控制台命令 = [CONSOLE]；系统事件 = null。
 *
 * 注意：ThreadLocal 只随协程上下文传播。在请求协程里 `launch` 到**别的** scope（如全局
 * scope）的子任务拿不到；这种情况需显式传 `actor`。
 */
public object AuditActor {
    /** 控制台（stdin / JLine）命令的执行者标识。 */
    public const val CONSOLE: String = "console"

    private val current = ThreadLocal<String?>()

    /** 当前线程 / 协程上下文中的执行者；未设置为 null。 */
    public fun current(): String? = current.get()

    /** 生成一个可放进协程上下文的执行者元素。 */
    public fun contextElement(actor: String?): CoroutineContext.Element = current.asContextElement(actor)

    /** 在 [actor] 上下文中执行 [block]（挂起版本）。 */
    public suspend fun <T> withActor(actor: String?, block: suspend () -> T): T =
        withContext(contextElement(actor)) { block() }

    /** 在 [actor] 上下文中执行 [block]（阻塞 / 非协程版本），结束后恢复原值。 */
    public fun <T> runAs(actor: String?, block: () -> T): T {
        val prev = current.get()
        current.set(actor)
        try {
            return block()
        } finally {
            current.set(prev)
        }
    }
}
