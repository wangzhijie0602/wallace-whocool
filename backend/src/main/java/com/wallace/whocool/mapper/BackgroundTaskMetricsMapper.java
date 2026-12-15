package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BackgroundTaskMetricsMapper {
    record Sample(long queued, long running, long oldestSeconds) { }

    @Select("""
        SELECT count(*) FILTER (WHERE status='QUEUED') AS queued, count(*) FILTER (WHERE status='RUNNING') AS running,
               COALESCE(EXTRACT(EPOCH FROM (
                   CURRENT_TIMESTAMP - min(created_at) FILTER (WHERE status='QUEUED')
               )),0)::bigint AS oldest_seconds
        FROM background_tasks WHERE status IN ('QUEUED','RUNNING')
        """)
    Sample sample();
}
