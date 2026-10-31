package com.wallace.whocool.entity;

import java.net.InetSocketAddress;

/** 仅包含代理端点及代理自身的认证，不携带满意堡凭据。 */
public record ManyibaoProxyAddress(String host, int port, String username, String password) {
    public ManyibaoProxyAddress(String host,int port) { this(host,port,"",""); }
    public InetSocketAddress socketAddress() { return new InetSocketAddress(host, port); }
    public boolean authenticated() { return !username.isEmpty() && !password.isEmpty(); }
    @Override public String toString() { return "ManyibaoProxyAddress[host="+host+", port="+port+", credentials=redacted]"; }
}
