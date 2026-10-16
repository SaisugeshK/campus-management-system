package com.college.identity.service;

import com.college.shared.error.ApiException;

public final class PasswordPolicy {

    private PasswordPolicy() {
    }

    public static void validate(String password, String email) {
        if (password == null || password.length() < 10 || password.length() > 128) {
            throw ApiException.badRequest("weak_password", "Password must be 10 to 128 characters long");
        }
        boolean letter = password.chars().anyMatch(Character::isLetter);
        boolean digit = password.chars().anyMatch(Character::isDigit);
        if (!letter || !digit) {
            throw ApiException.badRequest("weak_password", "Password must contain letters and digits");
        }
        if (email != null && password.toLowerCase().contains(email.toLowerCase().split("@")[0])) {
            throw ApiException.badRequest("weak_password", "Password must not contain your email name");
        }
    }
}
