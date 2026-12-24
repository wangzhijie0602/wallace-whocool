package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;

/** 草稿写入共用的事务锁，防止上报和转正同时创建同一条资料。 */
public interface PendingCatalogLock {
    /**
     * 必须在业务事务内、读取草稿之前调用。MySQL 表锁会隐式提交，改为锁定 V5 初始化的单行。
     * @return 锁定成功时返回 1
     */
    @Select(affectData = true, value = """
            SELECT 1 FROM application_locks WHERE lock_name = 'catalog_pending_items.write' FOR UPDATE
            """)
    @Options(flushCache = Options.FlushCachePolicy.TRUE, useCache = false)
    int lockPending();
}
