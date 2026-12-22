package com.wallace.whocool.mapper;

import com.wallace.whocool.vo.AiSettings;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 单行配置使用版本号防止多个管理窗口互相覆盖。 */
@Mapper
public interface AiSettingsMapper {
    /** 首次保存前返回 null。 */
    @Select("SELECT daily_limit,user_concurrency,instance_concurrency,max_tokens,reset_minute,version FROM ai_settings WHERE id=1")
    AiSettings find();

    /** 调用方须先锁定权限变更记录，串行首次保存，已有配置时返回 0。 */
    @Insert("""
            INSERT INTO ai_settings(id,daily_limit,user_concurrency,instance_concurrency,max_tokens,reset_minute,version)
            SELECT 1,#{dailyLimit},#{userConcurrency},#{instanceConcurrency},#{maxTokens},#{resetMinute},1
            WHERE NOT EXISTS (SELECT 1 FROM ai_settings WHERE id=1)
            """)
    int create(AiSettings settings);

    /** 仅更新读取时的版本，返回 0 表示已被其他请求修改。 */
    @Update("""
            UPDATE ai_settings SET daily_limit=#{dailyLimit}, user_concurrency=#{userConcurrency},
                instance_concurrency=#{instanceConcurrency}, max_tokens=#{maxTokens},
                reset_minute=#{resetMinute}, version=version+1
            WHERE id=1 AND version=#{version}
            """)
    int update(AiSettings settings);
}
