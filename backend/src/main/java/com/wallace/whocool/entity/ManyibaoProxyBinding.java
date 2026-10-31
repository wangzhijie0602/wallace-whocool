package com.wallace.whocool.entity;

/** 数据库中只保存加密后的代理认证，providerKey 为订单标识的 SHA-256。 */
public record ManyibaoProxyBinding(String host,int port,String authCiphertext,String providerKey) {
    @Override public String toString() { return "ManyibaoProxyBinding[redacted]"; }
}
