-- 主动停止和断连均不参与后续上下文，也不当作模型故障。
ALTER TABLE ai_messages DROP CONSTRAINT ai_messages_status_check,
    ADD CONSTRAINT ai_messages_status_check CHECK (status IN ('RUNNING','SUCCEEDED','LOCAL','FAILED','CANCELLED'));
