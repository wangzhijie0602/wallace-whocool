package com.wallace.whocool.common;

import java.util.Locale;

public final class AccountIdentifier {
    private AccountIdentifier() { }

    public static String normalize(String email) {
        return email == null ? null : email.strip().toLowerCase(Locale.ROOT);
    }
}
