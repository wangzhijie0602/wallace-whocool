package com.wallace.whocool.mapper;

/** 每次插入使用独立的 JDBC 主键回填对象，禁止按最大编号推测新记录。 */
public final class GeneratedKey {
    private Long id;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }
}
