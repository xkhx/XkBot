package top.zoyn.xkbot.cooldown.strategies

import kotlinx.serialization.Serializable

/**
 * [FixedWindowBucket] 持久化快照。
 *
 * `version` 留作格式升级路径；当前固定 1。
 */
@Serializable
internal data class FixedWindowSnapshot(
    val windowStartMs: Long,
    val remaining: Int,
    val version: Byte = CURRENT_VERSION,
) {
    companion object {
        const val CURRENT_VERSION: Byte = 1
    }
}
