-- 保留期清理与总量淘汰的条件是 `effective_at < cutoff`，
-- 而 V1 里的三个索引都以 platform 打头，用不上这个条件（只能全表扫）。
-- 单独给 effective_at 建索引，让清理变成范围扫描。
CREATE INDEX IF NOT EXISTS ix_history_effective
    ON xkbot_history_messages (effective_at);
