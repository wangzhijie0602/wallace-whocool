package com.wallace.whocool.vo;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;

/**
 * 一页查询结果。上游原始响应仅用于服务端缓存，不参与 JSON 序列化。
 *
 * @param <T> 结果项类型
 * @param items 当前页结果
 * @param total 匹配的总条数
 * @param page 从 1 开始的页码
 * @param size 页容量
 * @param rawResponseJson 上游原始响应。没有原始响应时为 null
 */
public record PageView<T>(List<T> items, long total, int page, int size, @JsonIgnore String rawResponseJson) {
    public PageView(List<T> items, long total, int page, int size) {
        this(items, total, page, size, null);
    }
}
