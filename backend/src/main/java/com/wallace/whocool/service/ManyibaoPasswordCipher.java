package com.wallace.whocool.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.FileAlreadyExistsException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** AES-GCM 密钥独立于数据库保存；每次加密使用新的随机 nonce 并绑定所属用户及账号名。 */
@Component
public class ManyibaoPasswordCipher {
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public ManyibaoPasswordCipher(@Value("${app.manyibao.encryption-key:}") String configuredKey,
            @Value("${app.manyibao.key-file:./manyibao-accounts.key}") String keyFile) {
        try {
            byte[] bytes;
            if (!configuredKey.isBlank()) {
                bytes = Base64.getDecoder().decode(configuredKey);
            } else {
                Path path = Path.of(keyFile).toAbsolutePath();
                if (!Files.exists(path)) {
                    byte[] generated = new byte[32];
                    random.nextBytes(generated);
                    Files.createDirectories(path.getParent());
                    try {
                        // CREATE_NEW 避免并发启动覆盖已有密钥。
                        Files.writeString(path, Base64.getEncoder().encodeToString(generated), StandardOpenOption.CREATE_NEW);
                    } catch (FileAlreadyExistsException ignored) { }
                }
                bytes = Base64.getDecoder().decode(Files.readString(path).strip());
            }
            if (bytes.length != 32) throw new IllegalArgumentException("Invalid key length");
            key = new SecretKeySpec(bytes, "AES");
        } catch (Exception error) {
            throw new IllegalStateException("满意堡账号加密密钥无法加载，请检查密钥配置", error);
        }
    }

    public String encrypt(long owner, String username, String password) {
        try {
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, owner, username, nonce);
            byte[] encrypted = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
            return "v1:" + Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + encrypted.length)
                    .put(nonce).put(encrypted).array());
        } catch (Exception error) {
            throw new IllegalStateException("满意堡密码加密失败");
        }
    }

    public String decrypt(long owner, String username, String value) {
        try {
            if (!value.startsWith("v1:")) throw new IllegalArgumentException();
            ByteBuffer data = ByteBuffer.wrap(Base64.getDecoder().decode(value.substring(3)));
            byte[] nonce = new byte[12];
            data.get(nonce);
            byte[] encrypted = new byte[data.remaining()];
            data.get(encrypted);
            return new String(cipher(Cipher.DECRYPT_MODE, owner, username, nonce).doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (Exception error) {
            throw new IllegalStateException("满意堡密码无法解密，请检查原加密密钥是否正确");
        }
    }

    private Cipher cipher(int mode, long owner, String username, byte[] nonce) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD((owner + ":" + username).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
