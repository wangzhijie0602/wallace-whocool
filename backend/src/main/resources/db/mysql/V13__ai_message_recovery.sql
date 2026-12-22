-- 巡检只扫描生成中且已超过宽限期的消息，避免锁定历史问答。
ALTER TABLE ai_messages ADD INDEX idx_ai_messages_recovery (status, created_at);
