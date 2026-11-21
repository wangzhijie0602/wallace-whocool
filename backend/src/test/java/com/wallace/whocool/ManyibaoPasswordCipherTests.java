package com.wallace.whocool;

import com.wallace.whocool.service.ManyibaoPasswordCipher;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManyibaoPasswordCipherTests {
    @TempDir Path directory;

    @Test
    void persistedKeySurvivesRestartAndCiphertextIsRandomAndBoundToItsOwner() {
        Path key = directory.resolve("accounts.key");
        var first = new ManyibaoPasswordCipher("", key.toString());
        String value = first.encrypt(12, "门店账号", " 密码-42! ");
        assertThat(value).doesNotContain("密码-42!");
        assertThat(first.encrypt(12, "门店账号", " 密码-42! ")).isNotEqualTo(value);
        var restarted = new ManyibaoPasswordCipher("", key.toString());
        assertThat(restarted.decrypt(12, "门店账号", value)).isEqualTo(" 密码-42! ");
        assertThatThrownBy(() -> restarted.decrypt(13, "门店账号", value)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> restarted.decrypt(12, "其他账号", value)).isInstanceOf(IllegalStateException.class);
        var otherKey = new ManyibaoPasswordCipher(Base64.getEncoder().encodeToString(new byte[32]), "unused");
        assertThatThrownBy(() -> otherKey.decrypt(12, "门店账号", value)).isInstanceOf(IllegalStateException.class);
        byte[] changed = Base64.getDecoder().decode(value.substring(3));
        changed[changed.length - 1] ^= 1;
        assertThatThrownBy(() -> first.decrypt(12, "门店账号", "v1:" + Base64.getEncoder().encodeToString(changed)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void concurrentFirstStartupReusesThePublishedKey() throws Exception {
        Path key = directory.resolve("parallel.key");
        var start = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = new ArrayList<Future<ManyibaoPasswordCipher>>();
            for (int index = 0; index < 12; index++) {
                pending.add(executor.submit(() -> {
                    start.await();
                    return new ManyibaoPasswordCipher("", key.toString());
                }));
            }
            start.countDown();
            var primary = pending.getFirst().get(10, TimeUnit.SECONDS);
            String encrypted = primary.encrypt(12, "门店账号", "sample-password");
            for (var task : pending) {
                assertThat(task.get(10, TimeUnit.SECONDS).decrypt(12, "门店账号", encrypted))
                        .isEqualTo("sample-password");
            }
        }
    }

    @Test
    void invalidConfiguredKeyFailsWithoutGeneratingAnotherKey() {
        Path key = directory.resolve("must-not-exist.key");
        assertThatThrownBy(() -> new ManyibaoPasswordCipher("bad-key", key.toString())).isInstanceOf(IllegalStateException.class);
        assertThat(key).doesNotExist();
    }
}
