package com.wallace.whocool.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BackgroundTaskMetricsMapper {
    record Sample(long queued, long running, long oldestSeconds) { }

    @Select(databaseId = "mysql", value = """
        SELECT COUNT(CASE WHEN status='QUEUED' THEN 1 END) AS queued,
               COUNT(CASE WHEN status='RUNNING' THEN 1 END) AS running,
               COALESCE(TIMESTAMPDIFF(SECOND, MIN(CASE WHEN status='QUEUED' THEN created_at END),
                   CURRENT_TIMESTAMP(6)), 0) AS oldest_seconds
        FROM background_tasks WHERE status IN ('QUEUED','RUNNING')
        """)
    @Select("""
        SELECT count(*) FILTER (WHERE status='QUEUED') AS queued, count(*) FILTER (WHERE status='RUNNING') AS running,
               COALESCE(EXTRACT(EPOCH FROM (
                   CURRENT_TIMESTAMP - min(created_at) FILTER (WHERE status='QUEUED')
               )),0)::bigint AS oldest_seconds
        FROM background_tasks WHERE status IN ('QUEUED','RUNNING')
        """)
    Sample sample();
}
