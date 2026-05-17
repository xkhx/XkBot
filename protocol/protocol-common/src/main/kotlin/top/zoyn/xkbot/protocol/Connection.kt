package top.zoyn.xkbot.protocol

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement

/** 协议层动作。每种动作对应一个上游 API 调用，泛型参数 R 是反序列化后的结果类型。 */
public interface ProtocolAction<R>

/**
 * 单条上游连接。
 *
 * - [send] 发送动作并等待响应。
 * - [incoming] 持续输出来自上游的事件 JSON。
 */
public interface Connection {
    public suspend fun <R> send(action: ProtocolAction<R>): JsonElement
    public val incoming: Flow<JsonElement>
}

/**
 * 上游实现差异（go-cqhttp / Lagrange / NapCat 等）的兼容开关。
 *
 * 第一版仅记录 app_name，后续按需扩展字段。
 */
public data class ImplementationQuirks(
    public val appName: String = "",
    public val appVersion: String = "",
)
