package com.wallace.whocool.service;

import java.nio.file.Path;
import java.security.KeyStore;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.TrustManagerFactory;

/** 使用运行时随附的 CA；不采纳额外配置的代理信任库，也不提供跳过证书校验的开关。 */
final class ManyibaoTls {
    private ManyibaoTls() { }

    static SSLContext publicRoots() {
        try {
            var file = Path.of(System.getProperty("java.home"), "lib", "security", "cacerts").toFile();
            var roots = KeyStore.getInstance(file, "changeit".toCharArray());
            var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trust.init(roots);
            var context = SSLContext.getInstance("TLS");
            context.init(null, trust.getTrustManagers(), null);
            return context;
        } catch (Exception error) {
            throw new IllegalStateException("无法加载满意堡 HTTPS 证书信任库");
        }
    }

    static SSLParameters parameters() {
        var parameters = new SSLParameters();
        parameters.setProtocols(new String[]{"TLSv1.3", "TLSv1.2"});
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        return parameters;
    }
}
