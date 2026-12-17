package org.neurocore.live.auth

/**
 * Public contact destination for registration approval notifications.
 *
 * This address is not an authentication secret. It does NOT prove ownership by itself.
 * The backend must verify the owner identity and enforce all role changes server-side.
 * Mail delivery requires a configured trusted mail provider on the backend; the Android
 * application must never contain SMTP passwords or mail-provider API secrets.
 */
object OwnerBootstrapConfig {
    const val APPROVAL_EMAIL: String = "damir.sagdulin@yandex.ru"
}
