package top.zoyn.xkbot.api.history

/**
 * 默认的"未启用"实现。
 *
 * 用于 `PluginContext.history` 的默认 getter：旧二进制插件、测试 stub、自定义上下文在没有
 * 显式覆盖时也能编译与运行，调用时得到明确的禁用错误，而不是 `NoSuchMethodError` 或 NPE。
 */
public object NoopChatHistoryService : ChatHistoryService {

    override suspend fun status(scope: ConversationKey): HistoryStatus =
        HistoryStatus(
            state = HistoryState.DISABLED,
            enabled = false,
            collecting = false,
            readable = false,
            message = "聊天记录功能未启用",
        )

    override suspend fun snapshot(scope: ConversationKey): HistorySnapshot =
        throw HistoryException.Disabled()

    override suspend fun query(query: HistoryQuery): HistoryPage =
        throw HistoryException.Disabled()

    override suspend fun get(key: MessageKey): HistoryMessage? =
        throw HistoryException.Disabled()

    override suspend fun context(key: MessageKey, before: Int, after: Int): HistoryPage =
        throw HistoryException.Disabled()

    override suspend fun statistics(query: HistoryQuery): HistoryStats =
        throw HistoryException.Disabled()
}
