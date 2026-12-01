package com.hereliesaz.ideaz.utils

/**
 * Minimal store for secrets (API keys, tokens, signing passwords). Android encrypts each value
 * with a non-exportable Android Keystore key (`AndroidKeystoreCredentialStore`); desktop with a
 * per-install AES key kept in a mode-600 file.
 */
interface CredentialStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}
