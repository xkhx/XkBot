package top.zoyn.xkbot.history

/**
 * 聊天历史配置。
 *
 * 默认值按规划修订 R1：全局默认**开启**，但会话仍需手动启用，因此群消息不会默认被采集。
 *
 * @property enabled 全局是否启用采集与查询
 * @property retentionDays 正文保留天数
 * @property tombstoneRetentionDays 撤回墓碑保留天数（长于可能的迟到重放窗口）
 * @property maxRowsTotal 总行数兜底，超限从最旧记录分批淘汰；0 表示不限制
 * @property recordOutgoing 是否记录通过框架成功发出的消息
 */
public data class HistorySettings(
    public val enabled: Boolean = true,
    public val retentionDays: Int = 30,
    public val tombstoneRetentionDays: Int = 90,
    public val maxRowsTotal: Long = 2_000_000L,
    public val recordOutgoing: Boolean = true,
    public val queueCapacity: Int = 10_000,
    public val batchSize: Int = 200,
    public val flushIntervalMillis: Long = 250L,
    public val enqueueTimeoutMillis: Long = 200L,
    public val snapshotTimeoutMillis: Long = 5_000L,
    public val shutdownTimeoutMillis: Long = 10_000L,
    public val maxPageSize: Int = 500,
    public val cursorTtlMillis: Long = 600_000L,
    /** 关键词检索允许的最大回溯天数；超过即拒绝，避免 CLOB 无界扫表。 */
    public val keywordMaxLookbackDays: Int = 30,
) {
    /** 启动时校验，非法值直接抛出让部署方修正，而不是带着荒谬配置运行。 */
    public fun validate() {
        require(retentionDays in 1..3650) { "history.retentionDays 需在 1..3650，当前 $retentionDays" }
        require(tombstoneRetentionDays >= retentionDays) {
            "history.tombstoneRetentionDays($tombstoneRetentionDays) 不能小于 retentionDays($retentionDays)"
        }
        require(queueCapacity in 100..1_000_000) { "history.queueCapacity 需在 100..1000000，当前 $queueCapacity" }
        require(batchSize in 1..queueCapacity) {
            "history.batchSize($batchSize) 不能大于 queueCapacity($queueCapacity)"
        }
        require(flushIntervalMillis in 1..60_000) { "history.flushIntervalMillis 需在 1..60000" }
        require(enqueueTimeoutMillis >= 0) { "history.enqueueTimeoutMillis 不能为负" }
        require(snapshotTimeoutMillis in 100..60_000) { "history.snapshotTimeoutMillis 需在 100..60000" }
        require(shutdownTimeoutMillis in 100..120_000) { "history.shutdownTimeoutMillis 需在 100..120000" }
        require(maxPageSize in 1..ChatHistoryLimits.HARD_MAX_PAGE) { "history.maxPageSize 需在 1..500" }
        require(maxRowsTotal >= 0) { "history.maxRowsTotal 不能为负" }
        require(keywordMaxLookbackDays in 1..3650) {
            "history.keywordMaxLookbackDays 需在 1..3650，当前 $keywordMaxLookbackDays"
        }
    }
}

/** 与 API 层常量保持一致的内部限制，避免实现模块反向依赖 API 常量时出现偏差。 */
internal object ChatHistoryLimits {
    public const val HARD_MAX_PAGE: Int = 500
    public const val HARD_MAX_CONTEXT: Int = 50
}
