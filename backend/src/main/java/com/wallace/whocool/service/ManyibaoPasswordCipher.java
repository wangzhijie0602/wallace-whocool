package com.wallace.whocool.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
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
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String FORMAT_PREFIX = "v1:";

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    /**
     * 使用部署提供的密钥初始化加密组件，确保重启时可以继续解密已有账号。
     *
     * @param configuredKey Base64 编码的 32 字节密钥
     * @throws IllegalStateException 密钥缺失或格式不正确
     */
    public ManyibaoPasswordCipher(@Value("${MANYIBAO_ENCRYPTION_KEY:}") String configuredKey) {
        if (configuredKey == null || configuredKey.isBlank()) {
            throw new IllegalStateException("请配置环境变量 MANYIBAO_ENCRYPTION_KEY");
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(configuredKey);
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException("MANYIBAO_ENCRYPTION_KEY 必须是有效的 Base64 编码", error);
        }
        if (bytes.length != KEY_BYTES) {
            throw new IllegalStateException("MANYIBAO_ENCRYPTION_KEY 解码后必须为 32 字节");
        }
        key = new SecretKeySpec(bytes, "AES");
    }

    /** 写入 v1 格式。密文包含 nonce 和认证标签，不能移用于其他用户或账号名。 */
    public String encrypt(long owner, String username, String password) {
        try {
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, owner, username, nonce);
            byte[] encrypted = cipher.doFinal(password.getBytes(StandardCharsets.UTF_8));
            byte[] envelope = ByteBuffer.allocate(nonce.length + encrypted.length)
                    .put(nonce).put(encrypted).array();
            return FORMAT_PREFIX + Base64.getEncoder().encodeToString(envelope);
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("满意堡密码加密失败", error);
        }
    }

    /** 使用原所属用户与账号名解密；密文格式、认证标签或密钥不匹配时拒绝返回密码。 */
    public String decrypt(long owner, String username, String value) {
        try {
            if (value == null || !value.startsWith(FORMAT_PREFIX)) {
                throw new IllegalArgumentException("不支持该密文格式");
            }
            byte[] encoded = Base64.getDecoder().decode(value.substring(FORMAT_PREFIX.length()));
            if (encoded.length < NONCE_BYTES + TAG_BITS / Byte.SIZE) {
                throw new IllegalArgumentException("密文内容不完整");
            }
            ByteBuffer data = ByteBuffer.wrap(encoded);
            byte[] nonce = new byte[NONCE_BYTES];
            data.get(nonce);
            byte[] encrypted = new byte[data.remaining()];
            data.get(encrypted);
            byte[] plaintext = cipher(Cipher.DECRYPT_MODE, owner, username, nonce).doFinal(encrypted);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException error) {
            throw new IllegalStateException("满意堡密码无法解密，请检查原加密密钥是否正确");
        }
    }

    private Cipher cipher(int mode, long owner, String username, byte[] nonce) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD((owner + ":" + username).getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
