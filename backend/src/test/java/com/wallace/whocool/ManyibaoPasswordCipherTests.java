package com.wallace.whocool;

import com.wallace.whocool.service.ManyibaoPasswordCipher;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManyibaoPasswordCipherTests {
    @Test
    void configuredKeySurvivesRestartAndCiphertextIsRandomAndBoundToItsOwner() {
        String key = Base64.getEncoder().encodeToString(new byte[32]);
        var first = new ManyibaoPasswordCipher(key);
        String value = first.encrypt(12, "门店账号", " 密码-42! ");
        assertThat(value).doesNotContain("密码-42!");
        assertThat(first.encrypt(12, "门店账号", " 密码-42! ")).isNotEqualTo(value);
        var restarted = new ManyibaoPasswordCipher(key);
        assertThat(restarted.decrypt(12, "门店账号", value)).isEqualTo(" 密码-42! ");
        assertThatThrownBy(() -> restarted.decrypt(13, "门店账号", value)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> restarted.decrypt(12, "其他账号", value)).isInstanceOf(IllegalStateException.class);
        byte[] differentKey = new byte[32];
        differentKey[0] = 1;
        var otherKey = new ManyibaoPasswordCipher(Base64.getEncoder().encodeToString(differentKey));
        assertThatThrownBy(() -> otherKey.decrypt(12, "门店账号", value)).isInstanceOf(IllegalStateException.class);
        byte[] changed = Base64.getDecoder().decode(value.substring(3));
        changed[changed.length - 1] ^= 1;
        assertThatThrownBy(() -> first.decrypt(12, "门店账号", "v1:" + Base64.getEncoder().encodeToString(changed)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void missingConfiguredKeyPreventsContextStartup() {
        new ApplicationContextRunner()
                .withUserConfiguration(ManyibaoPasswordCipher.class)
                .withPropertyValues("MANYIBAO_ENCRYPTION_KEY=")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseMessage("请配置环境变量 MANYIBAO_ENCRYPTION_KEY"));
    }

    @Test
    void invalidConfiguredKeyIsRejected() {
        assertThatThrownBy(() -> new ManyibaoPasswordCipher("bad-key"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Base64");
        assertThatThrownBy(() -> new ManyibaoPasswordCipher("AAAA"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("32 字节");
    }
}
