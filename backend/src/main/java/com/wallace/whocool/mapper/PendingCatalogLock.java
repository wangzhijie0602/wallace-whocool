package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 草稿写入共用的事务锁，防止上报和转正同时创建同一条资料。 */
public interface PendingCatalogLock {
    /**
     * 必须在业务事务内、读取草稿之前调用。MySQL 表锁会隐式提交，改为锁定 V5 初始化的单行。
     * @return MySQL 成功时为 1，原 PostgreSQL 锁语句的更新数不参与业务判断
     */
    @Update("LOCK TABLE catalog_pending_items IN SHARE ROW EXCLUSIVE MODE")
    @Select(databaseId = "mysql", affectData = true, value = """
            SELECT 1 FROM application_locks WHERE lock_name = 'catalog_pending_items.write' FOR UPDATE
            """)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    int lockPending();
}
