-- 上报、补齐和匹配确认按同一顺序获取该事务锁。与后台任务容量锁分开，互不阻塞。
INSERT INTO application_locks (lock_name) VALUES ('catalog_pending_items.write');
