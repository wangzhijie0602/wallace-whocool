package com.wallace.whocool.common;

import java.util.Locale;

public final class AccountIdentifier {
    private AccountIdentifier() { }

    public static String normalize(String username) {
        return username == null ? null : username.strip().toLowerCase(Locale.ROOT);
    }
}
