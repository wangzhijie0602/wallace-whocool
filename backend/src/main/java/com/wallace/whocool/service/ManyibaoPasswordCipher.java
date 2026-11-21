package com.wallace.whocool.service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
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

    public ManyibaoPasswordCipher(@Value("${app.manyibao.encryption-key:}") String configuredKey,
            @Value("${app.manyibao.key-file:./manyibao-accounts.key}") String keyFile) {
        try {
            byte[] bytes = configuredKey.isBlank()
                    ? loadOrCreateKey(Path.of(keyFile).toAbsolutePath(), random)
                    : Base64.getDecoder().decode(configuredKey);
            if (bytes.length != KEY_BYTES) {
                throw new IllegalArgumentException("Invalid key length");
            }
            key = new SecretKeySpec(bytes, "AES");
        } catch (IOException | IllegalArgumentException error) {
            throw new IllegalStateException("满意堡账号加密密钥无法加载，请检查密钥配置", error);
        }
    }

    private static synchronized byte[] loadOrCreateKey(Path path, SecureRandom random) throws IOException {
        if (Files.exists(path)) {
            return readKey(path);
        }
        Path directory = path.getParent();
        Files.createDirectories(directory);
        Path lockPath = directory.resolve("." + path.getFileName() + ".lock.key");
        // 同一 JVM 和独立进程的首次启动同时到达时，只允许一个写入者发布密钥。
        try (var channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                var lock = channel.lock()) {
            if (!Files.exists(path)) {
                writeNewKey(path, random);
            }
            return readKey(path);
        }
    }

    private static byte[] readKey(Path path) throws IOException {
        return Base64.getDecoder().decode(Files.readString(path).strip());
    }

    private static void writeNewKey(Path path, SecureRandom random) throws IOException {
        byte[] bytes = new byte[KEY_BYTES];
        random.nextBytes(bytes);
        Path staged = Files.createTempFile(path.getParent(), ".manyibao-key-", ".key");
        try {
            Files.writeString(staged, Base64.getEncoder().encodeToString(bytes));
            // 先写完整文件再发布，进程中断时不会留下可见的半写入密钥。
            try {
                Files.move(staged, path, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(staged, path);
            }
        } catch (FileAlreadyExistsException ignored) {
            // 文件已由其他初始化者提供，调用方读取已发布的密钥。
        } finally {
            Files.deleteIfExists(staged);
        }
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
                throw new IllegalArgumentException("Unsupported ciphertext format");
            }
            byte[] encoded = Base64.getDecoder().decode(value.substring(FORMAT_PREFIX.length()));
            if (encoded.length < NONCE_BYTES + TAG_BITS / Byte.SIZE) {
                throw new IllegalArgumentException("Incomplete ciphertext");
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
