package com.wallace.whocool.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import tools.jackson.databind.json.JsonMapper;

/** 只检测同一试算前后数据变化，不能替代账号归属或权限检查。调用方需固定集合顺序。 */
final class TrialFingerprint {
    private TrialFingerprint() { }

    static String of(JsonMapper json, Object data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(data)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("无法生成试算标识", error);
        }
    }
}
