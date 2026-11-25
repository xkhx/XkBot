package top.zoyn.xkbot.api.history

/**
 * 历史服务对外抛出的异常族。
 *
 * 语义要求（见规划 §5.2、§5.4）：**服务故障、参数错误、访问受限都不能用"返回 null / 空列表"冒充**，
 * `get()` 只有"确实没有这条记录"才返回 null。
 */
public sealed class HistoryException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause) {

    /** 全局记录功能关闭，或该实现未启用。 */
    public class Disabled(message: String = "聊天记录功能未启用") : HistoryException(message)

    /** 数据库不可用、队列积压到无法完成快照等临时故障。 */
    public class Unavailable(message: String, cause: Throwable? = null) : HistoryException(message, cause)

    /** 查询参数非法（缺作用域、limit 越界、游标与条件不匹配等）。 */
    public class InvalidQuery(message: String) : HistoryException(message)

    /** 游标或快照已失效（过期、被清理、服务重启）。 */
    public class SnapshotExpired(message: String = "查询快照已失效，请重新查询") : HistoryException(message)

    /** 调用方无权读取该会话。 */
    public class AccessDenied(message: String = "无权访问该会话的历史记录") : HistoryException(message)
}
