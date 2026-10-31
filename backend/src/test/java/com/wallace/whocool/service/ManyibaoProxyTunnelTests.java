package com.wallace.whocool.service;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import com.wallace.whocool.common.ApiException;
import com.wallace.whocool.entity.ManyibaoProxyAddress;
import com.wallace.whocool.entity.ManyibaoProxyBinding;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

/** 真实 TCP CONNECT 和 TLS；只使用测试凭据及本地证书，绝不访问真实满意堡账号。 */
class ManyibaoProxyTunnelTests {
    @TempDir static Path certificates;
    static SSLContext trustedServer, trustedClient, wrongHostServer, wrongHostClient;
    static final String PASSWORD="synthetic-password-7921", TOKEN="synthetic-token-8317", COOKIE="session=synthetic-cookie-5719";

    @BeforeAll static void certificates() throws Exception {
        SSLContext[] valid=certificate("valid","dns:hkbi2.whocool.cn,dns:mobile.whocool.cn");
        trustedServer=valid[0];trustedClient=valid[1];
        SSLContext[] wrong=certificate("wrong","dns:evil.invalid");
        wrongHostServer=wrong[0];wrongHostClient=wrong[1];
    }

    @Test void tunnelCarriesOnlyCiphertextWhileTheVerifiedOriginReceivesCredentials() throws Exception {
        try(var origin=new Origin(trustedServer);var proxy=new ConnectProxy(origin.port())) {
            var db=new HashMap<Long,ManyibaoProxyBinding>();
            var pool=pool(db,proxy,trustedClient);
            try {
                var response=pool.send(11,request("hkbi2.whocool.cn"),HttpResponse.BodyHandlers.ofByteArray());
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(new String(response.body(),StandardCharsets.UTF_8)).isEqualTo("{\"ok\":true}");
                assertThat(origin.requests).hasValue(1);
                assertThat(origin.body).contains(PASSWORD);
                assertThat(origin.token).isEqualTo(TOKEN);
                assertThat(origin.cookie).isEqualTo(COOKIE);
                assertEncrypted(proxy);
                assertThat(db).containsEntry(11L,ManyibaoProxyPoolTests.binding(proxy.address()));
            } finally {pool.shutdown();}
        }
    }

    @Test void anUntrustedMitmCertificateIsRejectedBeforeAnyHttpCredentialsAreSent() throws Exception {
        try(var origin=new Origin(trustedServer);var proxy=new ConnectProxy(origin.port())) {
            var db=new HashMap<Long,ManyibaoProxyBinding>();
            var pool=pool(db,proxy,ManyibaoTls.publicRoots());
            try {
                assertThatThrownBy(()->pool.send(11,request("hkbi2.whocool.cn"),HttpResponse.BodyHandlers.ofByteArray()))
                        .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo(ManyibaoProxyPool.FAILED));
                assertThat(origin.requests).hasValue(0);
                assertThat(db).isEmpty();
                assertEncrypted(proxy);
            } finally {pool.shutdown();}
        }
    }

    @Test void evenATrustedCertificateForAnotherHostnameCannotReceiveCredentials() throws Exception {
        try(var origin=new Origin(wrongHostServer);var proxy=new ConnectProxy(origin.port())) {
            var db=new HashMap<Long,ManyibaoProxyBinding>();
            var pool=pool(db,proxy,wrongHostClient);
            try {
                assertThatThrownBy(()->pool.send(11,request("hkbi2.whocool.cn"),HttpResponse.BodyHandlers.ofByteArray()))
                        .isInstanceOf(ApiException.class);
                assertThat(origin.requests).hasValue(0);
                assertThat(db).isEmpty();
                assertEncrypted(proxy);
            } finally {pool.shutdown();}
        }
    }

    @Test void redirectsCannotDowngradeTlsAndMobileHttp2RemainsMandatory() throws Exception {
        try(var origin=new Origin(trustedServer);var proxy=new ConnectProxy(origin.port())) {
            var db=new HashMap<Long,ManyibaoProxyBinding>();
            var pool=pool(db,proxy,trustedClient);
            try {
                origin.status=302;
                var response=pool.send(11,request("hkbi2.whocool.cn"),HttpResponse.BodyHandlers.ofByteArray());
                assertThat(response.statusCode()).isEqualTo(302);
                assertThat(origin.requests).hasValue(1);
                origin.status=200;
                assertThatThrownBy(()->pool.send(11,request("mobile.whocool.cn"),HttpResponse.BodyHandlers.ofByteArray()))
                        .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo(ManyibaoProxyPool.FAILED));
                assertThat(db).isEmpty();
                assertEncrypted(proxy);
            } finally {pool.shutdown();}
        }
    }

    @Test void aProxyStallingTheResponseBodyIsCancelledAndReplacedWithinTheDeadline() throws Exception {
        try(var origin=new Origin(trustedServer);var proxy=new ConnectProxy(origin.port())) {
            origin.stall=true;
            var db=new HashMap<Long,ManyibaoProxyBinding>();
            var pool=pool(db,proxy,trustedClient);
            try {
                var request=HttpRequest.newBuilder(URI.create("https://hkbi2.whocool.cn/stalled"))
                        .timeout(Duration.ofSeconds(1)).build();
                long started=System.nanoTime();
                assertThatThrownBy(()->pool.send(11,request,HttpResponse.BodyHandlers.ofByteArray()))
                        .isInstanceOfSatisfying(ApiException.class,error->assertThat(error.code()).isEqualTo(ManyibaoProxyPool.FAILED));
                assertThat(Duration.ofNanos(System.nanoTime()-started)).isLessThan(Duration.ofSeconds(3));
                assertThat(origin.requests).hasValue(1);
                assertThat(db).isEmpty();
            } finally {pool.shutdown();}
        }
    }

    @Test void onlyTheProxyReceivesItsOwnBasicAuthenticationAndTheOriginCannotSolicitIt() throws Exception {
        try(var origin=new Origin(trustedServer);var proxy=new ConnectProxy(origin.port(),true)) {
            var db=new HashMap<Long,ManyibaoProxyBinding>();
            var pool=pool(db,proxy,trustedClient);
            try {
                assertThat(pool.send(11,request("hkbi2.whocool.cn"),HttpResponse.BodyHandlers.ofByteArray()).statusCode()).isEqualTo(200);
                assertThat(proxy.authenticated).hasValue(1);
                assertThat(proxy.visible().toLowerCase(java.util.Locale.ROOT)).contains("proxy-authorization: basic ");
                assertThat(origin.proxyAuthorization).isNull();
                assertThat(origin.authorization).isNull();
                origin.status=401;
                assertThat(pool.send(11,request("hkbi2.whocool.cn"),HttpResponse.BodyHandlers.ofByteArray()).statusCode()).isEqualTo(401);
                assertThat(origin.authorization).isNull();
                assertThat(origin.proxyAuthorization).isNull();
                assertEncrypted(proxy);
            } finally {pool.shutdown();}
        }
    }

    private ManyibaoProxyPool pool(HashMap<Long,ManyibaoProxyBinding> db,ConnectProxy proxy,SSLContext trust) {
        return new ManyibaoProxyPool(ManyibaoProxyPoolTests.store(db),proxy::address,
                address->ManyibaoProxyPool.client(address,trust),address->address.equals(proxy.address()),ManyibaoProxyPoolTests.CIPHER,ManyibaoProxyPoolTests.PROVIDER_KEY);
    }
    private HttpRequest request(String host) {
        return HttpRequest.newBuilder(URI.create("https://"+host+"/private-path?private-query=hidden"))
                .timeout(Duration.ofSeconds(5)).header("x-token",TOKEN).header("Cookie",COOKIE)
                .POST(HttpRequest.BodyPublishers.ofString("{\"passWord\":\""+PASSWORD+"\"}")).build();
    }
    private void assertEncrypted(ConnectProxy proxy) {
        String visible=proxy.visible();
        assertThat(visible).contains("CONNECT ",":443 HTTP/1.1");
        assertThat(visible).doesNotContain(PASSWORD,TOKEN,COOKIE,"private-path","private-query","passWord","x-token");
    }

    private static SSLContext[] certificate(String name,String san) throws Exception {
        Path file=certificates.resolve(name+".p12");
        String password="test-only-password";
        var process=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","keytool").toString(),
                "-genkeypair","-alias","server","-keyalg","EC","-groupname","secp256r1","-dname","CN=test-only",
                "-ext","SAN="+san,"-validity","2","-storetype","PKCS12","-keystore",file.toString(),
                "-storepass",password,"-keypass",password,"-noprompt").redirectErrorStream(true).start();
        assertThat(process.waitFor(15,TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(new String(process.getInputStream().readAllBytes(),StandardCharsets.UTF_8)).isZero();
        var store=KeyStore.getInstance(file.toFile(),password.toCharArray());
        var keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store,password.toCharArray());
        var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        var server=SSLContext.getInstance("TLS");server.init(keys.getKeyManagers(),trust.getTrustManagers(),null);
        var client=SSLContext.getInstance("TLS");client.init(null,trust.getTrustManagers(),null);
        return new SSLContext[]{server,client};
    }

    private static class Origin implements AutoCloseable {
        final HttpsServer server;
        final AtomicInteger requests=new AtomicInteger();
        volatile String body,token,cookie,authorization,proxyAuthorization;
        volatile int status=200;
        volatile boolean stall;
        final CountDownLatch release=new CountDownLatch(1);
        Origin(SSLContext context) throws IOException {
            server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.setHttpsConfigurator(new HttpsConfigurator(context));
            server.createContext("/",exchange->{
                requests.incrementAndGet();
                body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                token=exchange.getRequestHeaders().getFirst("x-token");
                cookie=exchange.getRequestHeaders().getFirst("Cookie");
                authorization=exchange.getRequestHeaders().getFirst("Authorization");
                proxyAuthorization=exchange.getRequestHeaders().getFirst("Proxy-Authorization");
                if(status==401) exchange.getResponseHeaders().set("WWW-Authenticate","Basic realm=\"origin-test\"");
                exchange.getResponseHeaders().set("Location","http://127.0.0.1:"+port()+"/must-not-follow");
                byte[] response="{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status,response.length);
                if(stall) {
                    exchange.getResponseBody().write(response,0,1);
                    exchange.getResponseBody().flush();
                    try {release.await(5,TimeUnit.SECONDS);}
                    catch(InterruptedException error) {Thread.currentThread().interrupt();}
                    exchange.close();
                    return;
                }
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
        }
        int port() {return server.getAddress().getPort();}
        public void close() {release.countDown();server.stop(0);}
    }

    /** 只转发字节的 HTTP 代理；记录代理可见内容，不参与 TLS 解密。 */
    private static class ConnectProxy implements AutoCloseable {
        final ServerSocket listener;
        final int originPort;
        final ExecutorService executor=Executors.newVirtualThreadPerTaskExecutor();
        final List<Socket> sockets=new CopyOnWriteArrayList<>();
        final ByteArrayOutputStream captured=new ByteArrayOutputStream();
        final boolean requireAuthentication;
        final AtomicInteger authenticated=new AtomicInteger();
        ConnectProxy(int originPort) throws IOException {this(originPort,false);}
        ConnectProxy(int originPort,boolean requireAuthentication) throws IOException {
            this.originPort=originPort;
            this.requireAuthentication=requireAuthentication;
            listener=new ServerSocket(0,50,InetAddress.getByName("127.0.0.1"));
            executor.submit(()->{
                while(!listener.isClosed()) {
                    try {var socket=listener.accept();sockets.add(socket);executor.submit(()->tunnel(socket));}
                    catch(IOException error) {if(!listener.isClosed()) throw new java.io.UncheckedIOException(error);}
                }
            });
        }
        ManyibaoProxyAddress address() {
            return requireAuthentication?new ManyibaoProxyAddress("127.0.0.1",listener.getLocalPort(),"fixture-proxy-user","fixture-proxy-password")
                    :new ManyibaoProxyAddress("127.0.0.1",listener.getLocalPort());
        }
        String visible() {return captured.toString(StandardCharsets.ISO_8859_1);}
        void tunnel(Socket client) {
            try(client;var origin=new Socket("127.0.0.1",originPort)) {
                sockets.add(origin);
                client.setSoTimeout(5000);origin.setSoTimeout(5000);
                var input=client.getInputStream();
                var header=new ByteArrayOutputStream();
                while(header.size()<16384) {
                    int value=input.read();if(value<0) return;header.write(value);
                    byte[] bytes=header.toByteArray();int n=bytes.length;
                    if(n>=4 && bytes[n-4]=='\r' && bytes[n-3]=='\n' && bytes[n-2]=='\r' && bytes[n-1]=='\n') break;
                }
                captured.writeBytes(header.toByteArray());
                if(requireAuthentication) {
                    String expected="Basic "+java.util.Base64.getEncoder()
                            .encodeToString("fixture-proxy-user:fixture-proxy-password".getBytes(StandardCharsets.US_ASCII));
                    var auth=java.util.regex.Pattern.compile("(?im)^Proxy-Authorization:\\s*([^\\r\\n]+)")
                            .matcher(header.toString(StandardCharsets.US_ASCII));
                    if(!auth.find() || !expected.equals(auth.group(1).strip())) {
                        client.getOutputStream().write(("HTTP/1.1 407 Proxy Authentication Required\r\n"
                                +"Proxy-Authenticate: Basic realm=\"proxy-test\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                        return;
                    }
                    authenticated.incrementAndGet();
                }
                client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                executor.submit(()->{
                    try {origin.getInputStream().transferTo(client.getOutputStream());}
                    catch(IOException ignored) { }
                });
                byte[] buffer=new byte[8192];int count;
                while((count=input.read(buffer))!=-1) {
                    captured.write(buffer,0,count);
                    origin.getOutputStream().write(buffer,0,count);
                }
            } catch(IOException ignored) { }
        }
        public void close() throws IOException {
            listener.close();
            for(var socket:sockets) socket.close();
            executor.close();
        }
    }
}
