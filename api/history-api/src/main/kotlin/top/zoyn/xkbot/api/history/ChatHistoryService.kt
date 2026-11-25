package top.zoyn.xkbot.api.history

/**
 * 只读聊天历史查询服务。
 *
 * 由框架创建并通过 `PluginContext.history` 直接注入，**不**注册到 `ServiceRegistry`：
 * 它是框架内建能力，插件不需要"发现"它，也不允许替换或关闭它。
 *
 * 所有方法都可能抛 [HistoryException] 的子类：
 * - [HistoryException.Disabled] 功能未启用
 * - [HistoryException.Unavailable] 临时故障（不要当成"没有数据"）
 * - [HistoryException.InvalidQuery] 参数非法
 * - [HistoryException.SnapshotExpired] 游标/快照失效
 * - [HistoryException.AccessDenied] 无权限
 */
public interface ChatHistoryService {

    /** 单个会话的状态（是否采集、是否可读、是否有缺口）。 */
    public suspend fun status(scope: ConversationKey): HistoryStatus

    /**
     * 创建查询快照。
     *
     * 会等待"调用前已被记录器接收"的写入提交（有超时），返回的上界用于后续分页，
     * 保证翻页期间新消息涌入不会造成重复或遗漏。
     */
    public suspend fun snapshot(scope: ConversationKey): HistorySnapshot

    /** 分页查询。 */
    public suspend fun query(query: HistoryQuery): HistoryPage

    /** 按消息键取单条；不存在或已过期清理返回 null。已撤回的仍返回，`recalled=true` 且正文保留。 */
    public suspend fun get(key: MessageKey): HistoryMessage?

    /** 取目标消息前后的上下文，条数各自限制在 0..[MAX_CONTEXT] 内。 */
    public suspend fun context(
        key: MessageKey,
        before: Int = 10,
        after: Int = 10,
    ): HistoryPage

    /** 统计整个过滤结果（忽略 limit / order，拒绝带 cursor 的请求）。 */
    public suspend fun statistics(query: HistoryQuery): HistoryStats

    public companion object {
        /** 单页最大条数。 */
        public const val MAX_PAGE_SIZE: Int = 500

        /** 上下文查询单侧最大条数。 */
        public const val MAX_CONTEXT: Int = 50
    }
}
