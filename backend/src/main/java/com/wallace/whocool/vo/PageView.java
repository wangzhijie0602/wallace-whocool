package com.wallace.whocool.vo;

import java.util.List;

public record PageView<T>(List<T> items, long total, int page, int size, @com.fasterxml.jackson.annotation.JsonIgnore String rawResponseJson) {
    public PageView(List<T> items,long total,int page,int size) {this(items,total,page,size,null);}
}
