package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BackgroundTaskMetricsMapper {
    record Sample(long queued, long running, long oldestSeconds) { }

    @Select("""
        SELECT COUNT(CASE WHEN status='QUEUED' THEN 1 END) AS queued,
               COUNT(CASE WHEN status='RUNNING' THEN 1 END) AS running,
               COALESCE(TIMESTAMPDIFF(SECOND, MIN(CASE WHEN status='QUEUED' THEN created_at END),
                   CURRENT_TIMESTAMP(6)), 0) AS oldest_seconds
        FROM background_tasks WHERE status IN ('QUEUED','RUNNING')
        """)
    Sample sample();
}
